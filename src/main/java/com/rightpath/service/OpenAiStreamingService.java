package com.rightpath.service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.util.TranscriptionResult;
import com.rightpath.util.TranscriptionSanitizer;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;
import okhttp3.sse.EventSources;

@Service
public class OpenAiStreamingService {

    /** Smallest chunk worth sending to Whisper. */
    private static final int MIN_AUDIO_BYTES = 2000;


    private static final Logger log = LoggerFactory.getLogger(OpenAiStreamingService.class);

    private final OkHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String baseUrl;
    private final String model;
    private final String whisperModel;
    /**
     * Language pinned for transcription, rather than detected per chunk.
     *
     * Answers are streamed to Whisper as two-to-four second fragments and each
     * is transcribed on its own. Left to auto-detect, a fragment that long is
     * often assigned the wrong language, and the text comes back mangled — a
     * real answer about "stack or queue" was transcribed "stock star Q is a
     * star". The interviewer then replied to the mangled text, and the grader
     * scored it.
     */
    private final String whisperLanguage;
    private final String ttsModel;
    private final String ttsVoice;
    /**
     * How the voice should sound, for the models that take direction ({@code gpt-4o-mini-tts}).
     *
     * <p>The older speech models have a voice and nothing else: no accent, no pace. A direction in words is
     * the only way to ask for clear Indian English, and it is ignored by a model that does not support it.</p>
     */
    private final String ttsInstructions;

    /** What speech falls back to when the configured model is refused: plain, but always available. */
    private static final String FALLBACK_TTS_MODEL = "tts-1-hd";

    /** The default direction: clear, neutral Indian English, unhurried, every word and technical term distinct. */
    static final String DEFAULT_TTS_INSTRUCTIONS =
            "Speak in clear, neutral Indian English with a polished, British-influenced pronunciation, like a "
                    + "professional Indian interviewer. Sound warm, calm and natural, at a steady, unhurried pace. "
                    + "Enunciate every word and every technical term distinctly, and pause briefly between "
                    + "sentences. Say acronyms letter by letter.";

    /** Tries per request when the failure is one that a second try can fix. */
    private static final int MAX_ATTEMPTS = 3;

    public OpenAiStreamingService(
            @Value("${openai.api.key}") String apiKey,
            @Value("${openai.api.base-url}") String baseUrl,
            @Value("${openai.model}") String model,
            @Value("${openai.audio.model}") String whisperModel,
            @Value("${openai.audio.language:en}") String whisperLanguage,
            @Value("${openai.tts.model:tts-1-hd}") String ttsModel,
            @Value("${openai.tts.voice:nova}") String ttsVoice,
            @Value("${openai.tts.instructions:}") String ttsInstructions) {
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build();
        this.objectMapper = new ObjectMapper();
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
        this.model = model;
        this.whisperModel = whisperModel;
        this.whisperLanguage = whisperLanguage;
        this.ttsModel = ttsModel;
        this.ttsVoice = ttsVoice;
        this.ttsInstructions = ttsInstructions == null || ttsInstructions.isBlank()
                ? DEFAULT_TTS_INSTRUCTIONS
                : ttsInstructions.trim();
    }

    /**
     * Sends a request, trying again when the failure is the kind that passes.
     *
     * <p>A dropped connection, a timeout, a rate limit and a 5xx from the provider all clear on their own
     * within a second or two, and every one of them used to end the turn: the interviewer "did not catch that",
     * the candidate repeated a whole answer, and a few seconds of network trouble cost them a question. Three
     * tries with a short pause cover it. An account out of quota is not retried, since waiting does not
     * refill it, and neither is a 4xx that says the request itself is wrong.</p>
     *
     * <p>The caller closes the response. After the last try a failed response is returned rather than
     * thrown, so the caller reports the status it got; only an exception on every try is thrown.</p>
     */
    private Response callWithRetry(Request request) throws IOException {
        IOException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                Response response = httpClient.newCall(request).execute();
                if (response.isSuccessful() || attempt == MAX_ATTEMPTS || !isRetryable(response)) {
                    return response;
                }
                log.warn("OpenAI answered {} for {} (try {} of {}); trying again",
                        response.code(), request.url().encodedPath(), attempt, MAX_ATTEMPTS);
                response.close();
            } catch (IOException e) {
                lastFailure = e;
                if (attempt == MAX_ATTEMPTS) {
                    throw e;
                }
                log.warn("Request to OpenAI failed for {} (try {} of {}): {}; trying again",
                        request.url().encodedPath(), attempt, MAX_ATTEMPTS, e.toString());
            }
            try {
                Thread.sleep(attempt * 700L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting to retry", interrupted);
            }
        }
        throw lastFailure != null ? lastFailure : new IOException("No response from OpenAI");
    }

    /** Whether a second try could succeed. */
    private boolean isRetryable(Response response) {
        int code = response.code();
        if (code == 429) {
            // A rate limit clears; an empty account does not.
            try {
                String peek = response.peekBody(2048).string();
                return !peek.contains("insufficient_quota") && !peek.contains("billing");
            } catch (IOException e) {
                return true;
            }
        }
        return code == 408 || code == 500 || code == 502 || code == 503 || code == 504;
    }

    /**
     * Stream GPT response token by token.
     */
    public void streamChatCompletion(List<Map<String, String>> messages, Consumer<String> onToken, Consumer<String> onComplete) {
        try {
            Map<String, Object> requestBody = new LinkedHashMap<>();
            requestBody.put("model", model);
            requestBody.put("messages", messages);
            requestBody.put("stream", true);
            requestBody.put("temperature", 0.7);
            requestBody.put("max_tokens", 500);

            String json = objectMapper.writeValueAsString(requestBody);
            Request request = new Request.Builder()
                    .url(baseUrl + "/chat/completions")
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .post(RequestBody.create(json, MediaType.parse("application/json")))
                    .build();

            StringBuilder fullText = new StringBuilder();
            CountDownLatch latch = new CountDownLatch(1);

            EventSource.Factory factory = EventSources.createFactory(httpClient);
            factory.newEventSource(request, new EventSourceListener() {
                @Override
                public void onEvent(EventSource eventSource, String id, String type, String data) {
                    if ("[DONE]".equals(data)) {
                        onComplete.accept(fullText.toString());
                        latch.countDown();
                        return;
                    }
                    try {
                        JsonNode node = objectMapper.readTree(data);
                        JsonNode delta = node.path("choices").path(0).path("delta").path("content");
                        if (!delta.isMissingNode() && !delta.isNull()) {
                            String token = delta.asText();
                            fullText.append(token);
                            onToken.accept(token);
                        }
                    } catch (Exception e) {
                        log.error("Error parsing SSE token", e);
                    }
                }

                @Override
                public void onFailure(EventSource eventSource, Throwable t, Response response) {
                    log.error("SSE stream failed: {}", t != null ? t.getMessage() : "unknown error");
                    onComplete.accept(fullText.toString());
                    latch.countDown();
                }

                @Override
                public void onClosed(EventSource eventSource) {
                    latch.countDown();
                }
            });

            latch.await(120, TimeUnit.SECONDS);

        } catch (Exception e) {
            log.error("Error streaming chat completion", e);
            onComplete.accept("");
        }
    }

    /**
     * Streams a chat completion on the calling thread, handing each piece of text to {@code onToken} as it
     * arrives, and returns the whole reply. {@code modelOverride} picks a faster model for chat (null: the
     * default model). Throws when the call fails before any text arrived; after that, returns what came.
     */
    public String streamChat(List<Map<String, String>> messages, String modelOverride, int maxTokens,
            double temperature, Consumer<String> onToken) {
        StringBuilder full = new StringBuilder();
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", modelOverride == null || modelOverride.isBlank() ? model : modelOverride);
            body.put("messages", messages);
            body.put("stream", true);
            body.put("temperature", temperature);
            body.put("max_tokens", maxTokens);
            Request request = new Request.Builder()
                    .url(baseUrl + "/chat/completions")
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .post(RequestBody.create(objectMapper.writeValueAsString(body), MediaType.parse("application/json")))
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    throw new IOException("OpenAI returned HTTP " + response.code());
                }
                okio.BufferedSource source = response.body().source();
                String line;
                while ((line = source.readUtf8Line()) != null) {
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String data = line.substring(5).trim();
                    if ("[DONE]".equals(data)) {
                        break;
                    }
                    JsonNode delta = objectMapper.readTree(data).path("choices").path(0).path("delta").path("content");
                    if (delta.isTextual() && !delta.asText().isEmpty()) {
                        full.append(delta.asText());
                        onToken.accept(delta.asText());
                    }
                }
            }
        } catch (IOException e) {
            if (full.isEmpty()) {
                throw new IllegalStateException("Streaming chat failed: " + e.getMessage(), e);
            }
            log.warn("Streaming chat ended early: {}", e.getMessage());
        }
        return full.toString();
    }

    /**
     * Non-streaming chat completion for evaluations and summaries.
     */
    /**
     * Why the most recent chat completion failed, in a line safe to show: the
     * status and OpenAI's own error code, never the key or the request. The
     * caller turns an empty reply into "could not be reached", which hid
     * whether that was a missing key, no quota or an unavailable model.
     */
    private volatile String lastChatFailure = null;

    public String lastChatFailure() {
        return lastChatFailure;
    }

    public String chatCompletion(List<Map<String, String>> messages) {
        return chatCompletion(messages, 2000, 0.7, false);
    }

    /**
     * A chat completion with its own output limit, temperature and, optionally, JSON mode.
     *
     * <p>The interview grading asks for a long JSON document (scores, notes on every answer, the expected concepts,
     * per-skill results, the improvement plan). Under the 2000-token limit every other call uses, it was cut off
     * mid-JSON, could not be read, and the interview was left with no result — on re-evaluation too. JSON mode makes
     * OpenAI return a complete JSON object; a reply still cut off at the limit is logged as such.</p>
     */
    public String chatCompletion(List<Map<String, String>> messages, int maxTokens, double temperature,
            boolean jsonMode) {
        return chatCompletion(messages, maxTokens, temperature, jsonMode, null);
    }

    /**
     * As above, with a fixed seed: the same request then gets the same reply as far as OpenAI can make it. Used for
     * grading, where the same interview re-evaluated must come back with the same result.
     */
    public String chatCompletion(List<Map<String, String>> messages, int maxTokens, double temperature,
            boolean jsonMode, Integer seed) {
        lastChatFailure = null;
        // Said plainly, once per call. An empty key sends a request OpenAI
        // refuses, the refusal is swallowed below, and the candidate is told only
        // that the interviewer "could not be reached" — with nothing in the log
        // to say the key was never set.
        if (apiKey == null || apiKey.isBlank()) {
            log.error("OPENAI_API_KEY is not set: the interviewer cannot be reached. "
                    + "Set the OPENAI_API_KEY environment variable and restart the backend.");
            lastChatFailure = "the OpenAI key is not set on the server";
            return "";
        }
        try {
            Map<String, Object> requestBody = new LinkedHashMap<>();
            requestBody.put("model", model);
            requestBody.put("messages", messages);
            requestBody.put("temperature", temperature);
            requestBody.put("max_tokens", maxTokens);
            if (jsonMode) {
                requestBody.put("response_format", Map.of("type", "json_object"));
            }
            if (seed != null) {
                requestBody.put("seed", seed);
            }

            String json = objectMapper.writeValueAsString(requestBody);
            Request request = new Request.Builder()
                    .url(baseUrl + "/chat/completions")
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .post(RequestBody.create(json, MediaType.parse("application/json")))
                    .build();

            try (Response response = callWithRetry(request)) {
                String responseBody = response.body().string();
                if (!response.isSuccessful()) {
                    log.error("Chat completion failed: {} {} — {}", response.code(), response.message(), responseBody);
                    String code = "";
                    try {
                        code = objectMapper.readTree(responseBody).path("error").path("code").asText("");
                    } catch (Exception ignored) {
                        // Not JSON; the status alone will do.
                    }
                    lastChatFailure = "OpenAI answered " + response.code() + (code.isBlank() ? "" : " (" + code + ")");
                    return "";
                }
                JsonNode node = objectMapper.readTree(responseBody);
                if ("length".equals(node.path("choices").path(0).path("finish_reason").asText())) {
                    log.error("Chat completion was cut off at the {}-token output limit; the reply is incomplete",
                            maxTokens);
                    lastChatFailure = "the reply was cut off at the output limit";
                }
                return node.path("choices").path(0).path("message").path("content").asText();
            }
        } catch (Exception e) {
            log.error("Error in chat completion", e);
            lastChatFailure = "the request to OpenAI failed (" + e.getClass().getSimpleName() + ")";
            return "";
        }
    }

    /**
     * Transcribe audio using Whisper API with word-level timestamps.
     */
    public TranscriptionResult transcribe(byte[] audioData, String filename) {
        return transcribe(audioData, filename, null);
    }

    /**
     * What language a chunk of speech is really in, and the text in that language's own script.
     *
     * <p>Transcription is pinned to English for accuracy, and pinned like that Whisper translates other languages into
     * English: an answer given in Telugu reached the interviewer as fluent English and was scored as one. This asks
     * again with no language set, only to find out what was spoken. Empty when it cannot tell.</p>
     */
    public java.util.Optional<String[]> detectLanguage(byte[] audioData, String filename) {
        if (audioData == null || audioData.length < MIN_AUDIO_BYTES) {
            return java.util.Optional.empty();
        }
        try {
            MultipartBody body = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("file", filename, RequestBody.create(audioData, MediaType.parse("audio/webm")))
                    .addFormDataPart("model", whisperModel)
                    .addFormDataPart("response_format", "verbose_json")
                    .addFormDataPart("temperature", "0")
                    .build();
            Request request = new Request.Builder()
                    .url(baseUrl + "/audio/transcriptions")
                    .header("Authorization", "Bearer " + apiKey)
                    .post(body)
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    return java.util.Optional.empty();
                }
                JsonNode node = objectMapper.readTree(response.body().string());
                String language = node.path("language").asText("");
                String text = node.path("text").asText("");
                // The model marks each stretch it thinks held no speech. When it says so of all of it, the language
                // and text it gives are invented, so there is no answer here to judge.
                JsonNode segments = node.path("segments");
                if (segments.isArray() && !segments.isEmpty()) {
                    boolean anySpeech = false;
                    for (JsonNode segment : segments) {
                        if (segment.path("no_speech_prob").asDouble(0) < 0.6) {
                            anySpeech = true;
                            break;
                        }
                    }
                    if (!anySpeech) {
                        return java.util.Optional.empty();
                    }
                }
                // "clear" when some stretch was surely speech, confidently written and not a loop.
                boolean clear = false;
                for (JsonNode segment : segments) {
                    if (segment.path("no_speech_prob").asDouble(1) < 0.4
                            && segment.path("avg_logprob").asDouble(-10) > -1.0
                            && segment.path("compression_ratio").asDouble(10) < 2.4) {
                        clear = true;
                        break;
                    }
                }
                return language.isBlank() ? java.util.Optional.empty()
                        : java.util.Optional.of(new String[] {language, text, clear ? "clear" : "unclear"});
            }
        } catch (Exception e) {
            log.debug("Language detection failed for {}", filename, e);
            return java.util.Optional.empty();
        }
    }

    /**
     * The model that writes speech down as it was spoken, each language in its own script, used to catch a word or
     * two of another language. Whisper cannot: it picks one language for a clip and renders everything in it. Blank
     * switches the check off.
     */
    @Value("${openai.audio.verbatim-model:gpt-4o-transcribe}")
    private String verbatimModel = "";

    /** The clip written down as spoken, or empty when it could not be. */
    public String transcribeVerbatim(byte[] audioData, String filename) {
        if (verbatimModel == null || verbatimModel.isBlank() || audioData == null
                || audioData.length < MIN_AUDIO_BYTES) {
            return "";
        }
        try {
            MultipartBody body = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("file", filename, RequestBody.create(audioData, MediaType.parse("audio/webm")))
                    .addFormDataPart("model", verbatimModel)
                    .addFormDataPart("response_format", "json")
                    .addFormDataPart("temperature", "0")
                    .addFormDataPart("prompt", "Write exactly what is said, without translating. English words, "
                            + "including Indian-accented English, names and technical terms, in English letters. "
                            + "Words of any other language in that language's own script.")
                    .build();
            Request request = new Request.Builder()
                    .url(baseUrl + "/audio/transcriptions")
                    .header("Authorization", "Bearer " + apiKey)
                    .post(body)
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    // Said aloud: with the model unavailable, single words go unnoticed and nothing else shows it.
                    log.warn("Verbatim transcription with {} failed: {}", verbatimModel, response.code());
                    return "";
                }
                return objectMapper.readTree(response.body().string()).path("text").asText("");
            }
        } catch (Exception e) {
            log.warn("Verbatim transcription failed for {}", filename, e);
            return "";
        }
    }

    /**
     * Whether speech the language check took for another language really was that language, or English spoken with
     * an accent that the speech model wrote out in that language's script.
     *
     * <p>Indian-accented English is regularly identified as Telugu or Hindi, and the unrestricted transcript then
     * spells the English words in that script. Read as text, the two are easy to tell apart: real Telugu has Telugu
     * grammar and words; transliterated English is English words, in English order, in Telugu letters. The English
     * transcript of the same audio is given too. True when it was the other language. When the question cannot be
     * asked or is inconclusive, no warning is issued.</p>
     */
    public boolean confirmNotEnglish(String language, String nativeText, String englishText) {
        String prompt = "A speech recognizer listened to part of a spoken job-interview answer.\n"
                + "Left to choose the language, it decided it was " + language + " and wrote:\n<<<" + nativeText + ">>>\n"
                + "Told the speech was English, it wrote:\n<<<" + (englishText == null ? "" : englishText) + ">>>\n\n"
                + "The second text may be a fluent translation the recognizer made itself, so its being good English "
                + "proves nothing; judge from the words of the first text.\n"
                + "Indian-accented English is often mistaken for an Indian language and written phonetically in that "
                + "language's script: English words, in English word order, spelled in " + language + " letters. "
                + "Was the speaker really speaking " + language + " (its own grammar and words, perhaps with a few "
                + "English technical terms), or speaking English (perhaps accented, perhaps with a word or two of "
                + language + ")? Substantive non-English phrases mixed into an otherwise English answer count as other. "
                + "Indian English, Indian pronunciation, regional accents, imperfect English grammar, a name, "
                + "or isolated technical terms are English, not violations. Require clear non-English phrases. "
                + "When uncertain, classify as english; never infer language solely from the script. "
                + "Reply with JSON only: {\"spoken\": \"english\"} or {\"spoken\": \"other\"}.";
        try {
            String reply = chatCompletion(List.of(
                    Map.of("role", "system", "content", "You identify the language a person was speaking. JSON only."),
                    Map.of("role", "user", "content", prompt)), 30, 0.0, true, 1);
            if (reply == null || reply.isBlank()) {
                return false;
            }
            String spoken = objectMapper.readTree(reply).path("spoken").asText("");
            return "other".equalsIgnoreCase(spoken.trim());
        } catch (Exception e) {
            log.debug("Could not confirm the language of a chunk; no language warning issued", e);
            return false;
        }
    }

    /**
     * As above, with a hint for the speech model: words it should expect, such as the candidate's own name, which
     * it otherwise tends to hear as a commoner one ("Sahil" for "Sai").
     */
    public TranscriptionResult transcribe(byte[] audioData, String filename, String hint) {
        // A webm/opus blob this small is a container header with no audio.
        // Whisper answers it with 400 "audio too short" (or "could not be
        // decoded"), which was logged as an error for every such chunk.
        if (audioData == null || audioData.length < MIN_AUDIO_BYTES) {
            log.debug("Skipping {}: {} bytes is too small to hold audio", filename,
                    audioData == null ? 0 : audioData.length);
            return new TranscriptionResult("", 0, Collections.emptyList());
        }
        try {
            RequestBody fileBody = RequestBody.create(audioData, MediaType.parse("audio/webm"));

            MultipartBody.Builder bodyBuilder = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("file", filename, fileBody)
                    .addFormDataPart("model", whisperModel)
                    .addFormDataPart("response_format", "verbose_json")
                    .addFormDataPart("timestamp_granularities[]", "word")
                    // Deterministic decoding. Whisper invents fluent filler on
                    // low-signal audio at its default temperature — "Thank you
                    // for joining us" appeared in a candidate's answer, having
                    // never been said by anyone.
                    .addFormDataPart("temperature", "0");

            if (whisperLanguage != null && !whisperLanguage.isBlank()) {
                bodyBuilder.addFormDataPart("language", whisperLanguage.trim());
            }
            if (hint != null && !hint.isBlank()) {
                bodyBuilder.addFormDataPart("prompt", hint.trim());
            }

            MultipartBody body = bodyBuilder.build();

            Request request = new Request.Builder()
                    .url(baseUrl + "/audio/transcriptions")
                    .header("Authorization", "Bearer " + apiKey)
                    .post(body)
                    .build();

            try (Response response = callWithRetry(request)) {
                if (!response.isSuccessful()) {
                    String errorBody = response.body() != null ? response.body().string() : "";
                    log.error("Whisper transcription failed: {} {} — {}", response.code(), response.message(), errorBody);
                    return new TranscriptionResult("", 0, Collections.emptyList());
                }

                String responseBody = response.body().string();
                JsonNode node = objectMapper.readTree(responseBody);

                // Whisper does not return an empty string for audio with no
                // speech in it — it returns a fluent sentence borrowed from the
                // subtitled video it was trained on, and that sentence lands in
                // the transcript as something the candidate said. The per-
                // segment statistics needed to catch it were already being
                // fetched here and discarded.
                TranscriptionSanitizer.Sanitized sanitized = TranscriptionSanitizer.sanitize(node);
                String text = sanitized.text();
                double duration = node.path("duration").asDouble(0);

                if (!sanitized.rejected().isEmpty()) {
                    // At info, not debug. When a candidate says their answer
                    // was cut short this log is the only record of what was
                    // taken out and on what grounds.
                    log.info("Dropped {} non-speech segment(s) from {}: {}",
                            sanitized.rejected().size(), filename, String.join("; ", sanitized.rejected()));
                }

                List<TranscriptionResult.Word> words = new ArrayList<>();
                JsonNode wordsNode = node.path("words");
                if (wordsNode.isArray()) {
                    for (JsonNode wordNode : wordsNode) {
                        double start = wordNode.path("start").asDouble();
                        double end = wordNode.path("end").asDouble();
                        // Words from a discarded segment go with it. Speaking
                        // rate and filler counts are computed from these and
                        // are part of what the candidate is scored on, so
                        // keeping them would put the invented sentence back
                        // into the evaluation after removing it from the text.
                        if (!TranscriptionSanitizer.isWithin(sanitized.keptSpans(), start, end)) {
                            continue;
                        }
                        words.add(new TranscriptionResult.Word(
                                wordNode.path("word").asText(),
                                start,
                                end
                        ));
                    }
                }

                return new TranscriptionResult(text, duration, words);
            }
        } catch (Exception e) {
            log.error("Error transcribing audio", e);
            return new TranscriptionResult("", 0, Collections.emptyList());
        }
    }

    /**
     * Generate speech audio using TTS API. Returns raw mp3 bytes.
     */
    public byte[] textToSpeech(String text) {
        if (text == null || text.isBlank()) {
            log.warn("TTS skipped: input text is empty");
            return new byte[0];
        }
        byte[] audio = speech(ttsModel, text);
        if (audio.length == 0 && !FALLBACK_TTS_MODEL.equals(ttsModel)) {
            // The directed model can be missing from an account or refused for a region. Plain speech in the
            // older model is better than the browser's own voice, which cannot be captured in a recording.
            log.warn("Speech model {} produced no audio; trying {}", ttsModel, FALLBACK_TTS_MODEL);
            audio = speech(FALLBACK_TTS_MODEL, text);
        }
        return audio;
    }

    private byte[] speech(String modelName, String text) {
        try {
            Map<String, Object> requestBody = new LinkedHashMap<>();
            requestBody.put("model", modelName);
            requestBody.put("input", text);
            requestBody.put("voice", ttsVoice);
            requestBody.put("response_format", "mp3");
            // Only the models that take direction get it; an older one rejects the field.
            if (modelName.startsWith("gpt-4o")) {
                requestBody.put("instructions", ttsInstructions);
            }

            String json = objectMapper.writeValueAsString(requestBody);
            Request request = new Request.Builder()
                    .url(baseUrl + "/audio/speech")
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .post(RequestBody.create(json, MediaType.parse("application/json")))
                    .build();

            try (Response response = callWithRetry(request)) {
                if (!response.isSuccessful()) {
                    String errorBody = response.body() != null ? response.body().string() : "";
                    log.error("TTS failed ({}): {} {} — {}", modelName, response.code(), response.message(), errorBody);
                    return new byte[0];
                }
                return response.body().bytes();
            }
        } catch (Exception e) {
            log.error("Error generating TTS ({})", modelName, e);
            return new byte[0];
        }
    }
}
