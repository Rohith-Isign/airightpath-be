package com.rightpath.service;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import com.rightpath.service.state.SharedStateStore;
import com.rightpath.util.TranscriptionResult;
import com.rightpath.util.TranscriptionSanitizer;

@Service
public class AudioTranscriptionService {

    private static final Logger log = LoggerFactory.getLogger(AudioTranscriptionService.class);

    private final OpenAiStreamingService openAiStreamingService;
    private final SimpMessagingTemplate messagingTemplate;

    private static final Duration LAST_PUBLISHED_TTL = Duration.ofHours(2);

    /**
     * Holds the last text published for each interview, to catch the same words arriving again. Shared
     * across pods because consecutive chunks of one interview need not reach the same replica.
     *
     * <p>Fed a fan, a held breath or room tone chunk after chunk, Whisper tends to answer with the same
     * invented line each time ("I love you" a hundred times in one transcript). Real speech does not repeat
     * a whole four-second chunk word for word, so an identical text straight after itself is dropped.</p>
     */
    private final SharedStateStore sharedState;

    /** Whether to check what language each chunk was really spoken in (see {@link #looksForeign}). */
    @org.springframework.beans.factory.annotation.Value("${openai.audio.detect-language:true}")
    private boolean detectLanguage = true;

    /** Counters for the answer being recorded: chunks checked, and chunks found not to be English. */
    public static String languageTotalKey(Long scheduleId) {
        return "lang-total:" + scheduleId;
    }

    public static String languageForeignKey(Long scheduleId) {
        return "lang-foreign:" + scheduleId;
    }

    /** Chunks holding even a word of another language. Sends the answer back; does not by itself score it zero. */
    public static String languageMixedKey(Long scheduleId) {
        return "lang-mixed:" + scheduleId;
    }

    public static String languageNameKey(Long scheduleId) {
        return "lang-name:" + scheduleId;
    }

    /**
     * Which answer a language check belongs to. Moved on each time an answer is processed, so a check that finishes
     * after its answer was sent is not counted against the next one.
     */
    public static String languageGenerationKey(Long scheduleId) {
        return "lang-gen:" + scheduleId;
    }

    /**
     * Language checks run here, never on the transcription threads and never on the JVM's shared pool. They used to
     * hold each chunk's transcript back until they finished, on a pool that can be a single thread on a small server;
     * under load transcripts arrived late, the page stopped waiting and submitted an answer with words missing or
     * none at all, and the interviewer said it had not caught anything.
     */
    private static final java.util.concurrent.ExecutorService LANGUAGE_CHECKS =
            java.util.concurrent.Executors.newFixedThreadPool(4, runnable -> {
                Thread thread = new Thread(runnable, "language-check");
                thread.setDaemon(true);
                return thread;
            });

    /**
     * Forgets what the language checks heard for the recording before. An answer that was discarded and recorded
     * again, or never sent, left its counts behind, and the English answer after a Telugu one was flagged for it.
     * Moving the generation on also stops a check still running for the old recording from counting.
     */
    public static void resetLanguageCheck(SharedStateStore state, Long scheduleId) {
        state.delete(languageTotalKey(scheduleId));
        state.delete(languageForeignKey(scheduleId));
        state.delete(languageMixedKey(scheduleId));
        state.delete(languageNameKey(scheduleId));
        state.delete(languageWarnedKey(scheduleId));
        state.increment(languageGenerationKey(scheduleId), Duration.ofHours(3));
    }

    /** Language checks begun and ended for one answer, so the answer is not judged while one is still running. */
    static String languageStartedKey(Long scheduleId, String generation) {
        return "lang-started:" + scheduleId + ":" + generation;
    }

    static String languageFinishedKey(Long scheduleId, String generation) {
        return "lang-finished:" + scheduleId + ":" + generation;
    }

    /**
     * Waits, up to {@code limit}, for the language checks of the answer in hand to finish. They run apart from
     * transcription, so an answer could be processed before its check had: the late result was then discarded, and
     * an answer given in Telugu was scored as English with no alert.
     */
    public static void awaitLanguageChecks(SharedStateStore state, Long scheduleId, Duration limit) {
        String generation = state.get(languageGenerationKey(scheduleId)).orElse("0");
        long deadline = System.nanoTime() + limit.toNanos();
        while (count(state, languageFinishedKey(scheduleId, generation))
                < count(state, languageStartedKey(scheduleId, generation))) {
            if (System.nanoTime() >= deadline) {
                log.warn("Interview {}: the language check had not finished after {}; judging the answer without it",
                        scheduleId, limit);
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static long count(SharedStateStore state, String key) {
        return state.get(key).map(Long::parseLong).orElse(0L);
    }

    /** Set once the candidate has been warned during the answer being recorded, so the warning is not repeated. */
    public static String languageWarnedKey(Long scheduleId) {
        return "lang-warned:" + scheduleId;
    }

    /**
     * Whether a detection result is really another language. Two conditions, because detection on a few seconds of
     * accented English sometimes names another language (that is why transcription is pinned to English): the
     * language must not be English, and the text it heard must be mostly in a non-Latin script, which an English
     * answer misheard as another language rarely is.
     */
    static boolean looksForeign(String language, String text) {
        if (language == null || language.isBlank() || language.toLowerCase().startsWith("en")) {
            return false;
        }
        if (text == null) {
            return false;
        }
        long letters = text.codePoints().filter(Character::isLetter).count();
        if (letters < 8) {
            return false;
        }
        long nonLatin = text.codePoints()
                .filter(Character::isLetter)
                .filter(cp -> Character.UnicodeScript.of(cp) != Character.UnicodeScript.LATIN)
                .count();
        return nonLatin * 2 >= letters;
    }

    /** The candidate's name, given to the speech model so it spells it the way it is on their account. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CandidateNameResolver nameResolver;

    /** The technical vocabulary hinted to the speech model. Optional, so tests without it still run. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private TranscriptionVocabulary vocabulary;

    public AudioTranscriptionService(OpenAiStreamingService openAiStreamingService,
                                     SimpMessagingTemplate messagingTemplate,
                                     SharedStateStore sharedState) {
        this.sharedState = sharedState;
        this.openAiStreamingService = openAiStreamingService;
        this.messagingTemplate = messagingTemplate;
    }

    private static String lastPublishedKey(Long scheduleId) {
        return "last-transcript:" + scheduleId;
    }

    /**
     * Counts one chunk's language towards the answer it belongs to, and warns the candidate the first time another
     * language is heard. Ignored when the answer has already been sent (the generation has moved on).
     */
    private void countLanguage(Long scheduleId, int chunkIndex, String generation,
            java.util.Optional<String[]> language, String englishText) {
        if (language.isEmpty()
                || !generation.equals(sharedState.get(languageGenerationKey(scheduleId)).orElse("0"))) {
            return;
        }
        sharedState.increment(languageTotalKey(scheduleId), LAST_PUBLISHED_TTL);
        // One line per chunk: without it, "no alert" cannot be told apart from "heard as English".
        log.info("Language check for chunk {} of schedule {}: heard as {}", chunkIndex, scheduleId, language.get()[0]);
        if (!looksForeign(language.get()[0], language.get()[1])) {
            return;
        }
        // The speech model takes Indian-accented English for an Indian language and writes the English words out in
        // that language's script ("spoke" for "scope", in Telugu letters), so a candidate answering in English was
        // told they had not. Before it counts, the model is asked whether that text is really the language or English
        // spelled in its script; only a confirmed one counts.
        if (!openAiStreamingService.confirmNotEnglish(language.get()[0], language.get()[1], englishText)) {
            log.info("Chunk {} for schedule {}: detected as {}, but it was English spoken with an accent; not counted",
                    chunkIndex, scheduleId, language.get()[0]);
            return;
        }
        sharedState.increment(languageForeignKey(scheduleId), LAST_PUBLISHED_TTL);
        sharedState.set(languageNameKey(scheduleId), language.get()[0], LAST_PUBLISHED_TTL);
        log.info("Chunk {} for schedule {} was spoken in {}, not English", chunkIndex, scheduleId, language.get()[0]);
        // Told while they are still speaking, once per answer, so they can switch to English before they finish.
        if (sharedState.setIfAbsent(languageWarnedKey(scheduleId), "1", LAST_PUBLISHED_TTL)) {
            messagingTemplate.convertAndSend("/topic/interview/" + scheduleId + "/language-warning",
                    Map.of("language", language.get()[0], "live", true));
        }
    }

    private static final java.util.Set<Character.UnicodeScript> INDIAN_SCRIPTS = java.util.Set.of(
            Character.UnicodeScript.TELUGU, Character.UnicodeScript.DEVANAGARI, Character.UnicodeScript.ARABIC,
            Character.UnicodeScript.TAMIL, Character.UnicodeScript.KANNADA, Character.UnicodeScript.MALAYALAM,
            Character.UnicodeScript.BENGALI, Character.UnicodeScript.GUJARATI, Character.UnicodeScript.GURMUKHI,
            Character.UnicodeScript.ORIYA);

    /** Telugu and Hindi words in English letters that are not also English words. */
    private static final java.util.regex.Pattern ROMANISED = java.util.regex.Pattern.compile(
            "(?i)\\b(nenu|meeru|chesanu|chestanu|cheppandi|enduku|ippudu|nahin?|kyunki|mujhe)\\b");

    /** Whether a verbatim transcript holds even one word of another language. */
    public static boolean containsOtherLanguage(String verbatim) {
        if (verbatim == null || verbatim.isBlank()) {
            return false;
        }
        return verbatim.codePoints().anyMatch(cp -> Character.isLetter(cp)
                && INDIAN_SCRIPTS.contains(Character.UnicodeScript.of(cp)))
                || ROMANISED.matcher(verbatim).find();
    }

    /**
     * Listens to a few seconds of an answer still being spoken, only to find out whether it is in English. The
     * answer's own audio arrives minutes later or at the end, too late to stop someone who has switched language
     * partway. It warns and nothing else: the clip is not transcribed into the answer or counted towards its score.
     */
    public void probeLanguageAsync(Long scheduleId, byte[] audioData) {
        if (!detectLanguage) {
            return;
        }
        String generation = sharedState.get(languageGenerationKey(scheduleId)).orElse("0");
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            String[] found = openAiStreamingService.detectLanguage(audioData, "probe.webm").orElse(null);
            boolean wholeClip = found != null && clearlyForeign(found)
                    && openAiStreamingService.confirmNotEnglish(found[0], found[1], "");
            if (!wholeClip) {
                String verbatim = openAiStreamingService.transcribeVerbatim(audioData, "probe.webm");
                if (!confirmedOtherLanguage(verbatim, "")) return;
            }
            if (!generation.equals(sharedState.get(languageGenerationKey(scheduleId)).orElse("0"))) return;
            log.info("Interview {}: another language heard while answering", scheduleId);
            messagingTemplate.convertAndSend("/topic/interview/" + scheduleId + "/language-warning",
                    Map.of("live", true));
        }, LANGUAGE_CHECKS).exceptionally(e -> {
            log.debug("Language probe failed for interview {}", scheduleId, e);
            return null;
        });
    }

    /** A different script is only a clue: Indian English is often transcribed into an Indian script. */
    boolean confirmedOtherLanguage(String verbatim, String englishText) {
        return containsOtherLanguage(verbatim)
                && openAiStreamingService.confirmNotEnglish("a non-English language or mixed-language speech",
                        verbatim, englishText);
    }

    /** Notes a chunk that holds even a word of another language, and warns the candidate. */
    private void countMixed(Long scheduleId, int chunkIndex, String generation, byte[] audioData, String filename) {
        String verbatim = openAiStreamingService.transcribeVerbatim(audioData, filename);
        if (!confirmedOtherLanguage(verbatim, "")
                || !generation.equals(sharedState.get(languageGenerationKey(scheduleId)).orElse("0"))) {
            return;
        }
        sharedState.increment(languageMixedKey(scheduleId), LAST_PUBLISHED_TTL);
        log.info("Chunk {} for schedule {} holds words of another language", chunkIndex, scheduleId);
        messagingTemplate.convertAndSend("/topic/interview/" + scheduleId + "/language-warning",
                Map.of("live", true));
    }

    @Async("transcriptionExecutor")
    public void transcribeAsync(Long scheduleId, byte[] audioData, int chunkIndex) {
        log.info("Transcribing chunk {} for schedule {} ({} bytes)", chunkIndex, scheduleId, audioData.length);

        // What this chunk's English transcript held; the language check waits for it (see below). Left empty for a
        // chunk that was dropped or failed, so its language is never counted.
        java.util.concurrent.CompletableFuture<String> heard = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<java.util.Optional<String[]>> detection = null;
        try {
            // Each recording numbers its chunks from 0, so this is the start of a new attempt at an answer.
            if (chunkIndex == 0) {
                resetLanguageCheck(sharedState, scheduleId);
                // The same short answer to a new question is legitimate, not a duplicate audio chunk.
                sharedState.delete(lastPublishedKey(scheduleId));
            }
            String filename = String.format("chunk_%d.webm", chunkIndex);
            // The candidate's name and the technical terms they are likely to say (job, resume, question in hand), so
            // the speech model spells them as written. Falls back to the name alone.
            String hint = vocabulary != null ? vocabulary.hint(scheduleId)
                    : nameResolver == null ? null : nameResolver.forInterview(scheduleId)
                            .map(name -> "The speaker's name is " + name + ".")
                            .orElse(null);
            // What was really spoken: checked alongside, on its own threads, and never waited for. The transcript
            // is published as soon as it is ready; the check counts towards the answer when it finishes.
            if (detectLanguage) {
                String generation = sharedState.get(languageGenerationKey(scheduleId)).orElse("0");
                // Counted only once this chunk's own transcript is known, and only when it held real words. On
                // silence or a muted microphone the unpinned check invents a sentence, often in Telugu or Hindi
                // script, and a candidate in a silent room was told they had not answered in English.
                sharedState.increment(languageStartedKey(scheduleId, generation), LAST_PUBLISHED_TTL);
                detection = java.util.concurrent.CompletableFuture
                        .supplyAsync(() -> openAiStreamingService.detectLanguage(audioData, filename), LANGUAGE_CHECKS);
                detection
                        // On the language-check threads, never the transcription one: the count below may ask the
                        // model whether the speech was really another language, and that must not hold transcripts up.
                        .thenCombineAsync(heard, (language, words) -> {
                            if (hasSpeech(words)) {
                                countLanguage(scheduleId, chunkIndex, generation, language, words);
                                countMixed(scheduleId, chunkIndex, generation, audioData, filename);
                            } else if (language.isPresent()) {
                                log.info("Ignored the language check for chunk {} of schedule {}: no words in it "
                                        + "(it guessed {})", chunkIndex, scheduleId, language.get()[0]);
                            }
                            return null;
                        }, LANGUAGE_CHECKS)
                        .exceptionally(e -> {
                            log.debug("No language check for chunk {} of schedule {}", chunkIndex, scheduleId, e);
                            return null;
                        })
                        .whenComplete((done, e) -> sharedState.increment(
                                languageFinishedKey(scheduleId, generation), LAST_PUBLISHED_TTL));
            }
            TranscriptionResult result = openAiStreamingService.transcribe(audioData, filename, hint);
            if (hint != null && TranscriptionVocabulary.echoesHint(result.getText(), hint)) {
                log.info("Re-transcribing chunk {} for schedule {} without vocabulary: suspected hint leakage",
                        chunkIndex, scheduleId);
                // Re-decode the same audio. Never simply drop a valid short answer or guess replacement words.
                result = openAiStreamingService.transcribe(audioData, filename, null);
            }
            // Technical terms the model still spells its own way ("my sequel", "Java script", "J D B C").
            if (result.getText() != null && !result.getText().isBlank()) {
                result = new TranscriptionResult(com.rightpath.util.TechVocabulary.correct(result.getText()),
                        result.getDuration(), result.getWords());
            }

            String comparable = result.getText() == null ? "" : TranscriptionSanitizer.comparable(result.getText());
            if (comparable.contains(" ") && comparable.equals(sharedState.get(lastPublishedKey(scheduleId)).orElse(null))) {
                log.info("Dropped chunk {} for schedule {}: the same words as the chunk before (\"{}\")",
                        chunkIndex, scheduleId, result.getText());
                publishDone(scheduleId, chunkIndex);
                return;
            }

            if (result.getText() != null && !result.getText().isBlank()) {
                heard.complete(result.getText());
                sharedState.set(lastPublishedKey(scheduleId), comparable, LAST_PUBLISHED_TTL);
                Map<String, Object> message = new HashMap<>();
                message.put("text", result.getText());
                message.put("words", result.getWords());
                message.put("duration", result.getDuration());
                message.put("chunkIndex", chunkIndex);
                message.put("done", true);

                messagingTemplate.convertAndSend(
                        "/topic/interview/" + scheduleId + "/transcription",
                        message
                );

                log.info("Transcribed chunk {} for schedule {}: \"{}\"", chunkIndex, scheduleId, result.getText());
            } else {
                log.warn("Chunk {} for schedule {} produced empty transcription (audio may be silence or corrupt)",
                        chunkIndex, scheduleId);
                // Another language often leaves no English transcript at all. The candidate was then told "nothing
                // was recorded, check your microphone", so the language is named instead when it is clearly heard.
                publishDone(scheduleId, chunkIndex, unheardLanguage(scheduleId, chunkIndex, detection));
            }
        } catch (Exception e) {
            log.error("Error transcribing audio chunk {} for schedule {}", chunkIndex, scheduleId, e);

            Map<String, Object> errorMsg = new HashMap<>();
            errorMsg.put("error", "Transcription failed for chunk " + chunkIndex);
            errorMsg.put("chunkIndex", chunkIndex);

            messagingTemplate.convertAndSend(
                    "/topic/interview/" + scheduleId + "/transcription-error",
                    errorMsg
            );
            publishDone(scheduleId, chunkIndex);
        } finally {
            heard.complete(""); // no effect when the transcript was already given
        }
    }

    /**
     * Whether a chunk's English transcript holds something actually said: at least two words with letters in them.
     * Silence comes back empty, or as one of the speech model's stock fillers, which are a word or two at most.
     */
    static boolean hasSpeech(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String cleaned = text.replaceAll("(?i)\\b(thank you|thanks for watching)\\b[.!]?", " ").trim();
        long words = java.util.Arrays.stream(cleaned.split("\\s+"))
                .filter(word -> word.codePoints().anyMatch(Character::isLetter))
                .count();
        return words >= 2;
    }

    /**
     * Tell the page this chunk has been dealt with, though it produced no text.
     *
     * <p>With chunks that can hold a whole answer, the page waits for the last one before it submits. A chunk
     * of silence used to publish nothing, which left it waiting out its full timeout for words that were never
     * coming.</p>
     */
    private void publishDone(Long scheduleId, int chunkIndex) {
        publishDone(scheduleId, chunkIndex, null);
    }

    /**
     * The other language a chunk with no transcript was spoken in, or null. Stricter than the check on a chunk with
     * words, because on silence the speech model invents text in other scripts: it must be sure it heard speech and
     * give at least a short sentence.
     */
    private String unheardLanguage(Long scheduleId, int chunkIndex,
            java.util.concurrent.CompletableFuture<java.util.Optional<String[]>> detection) {
        if (detection == null) {
            return null;
        }
        try {
            String[] found = detection.get(8, java.util.concurrent.TimeUnit.SECONDS).orElse(null);
            if (found == null || !clearlyForeign(found)
                    || !openAiStreamingService.confirmNotEnglish(found[0], found[1], "")) {
                return null;
            }
            log.info("Chunk {} for schedule {}: no English transcript, spoken in {}", chunkIndex, scheduleId, found[0]);
            return found[0];
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.debug("No language for the unheard chunk {} of schedule {}", chunkIndex, scheduleId, e);
            return null;
        }
    }

    /** A detection of {language, text, confidence} that is another language, clearly spoken, and a few words long. */
    static boolean clearlyForeign(String[] found) {
        return found.length > 2 && "clear".equals(found[2]) && looksForeign(found[0], found[1])
                && found[1].trim().split("\\s+").length >= 4;
    }

    private void publishDone(Long scheduleId, int chunkIndex, String foreignLanguage) {
        Map<String, Object> message = new HashMap<>();
        if (foreignLanguage != null) {
            message.put("foreignLanguage", foreignLanguage);
        }
        message.put("text", "");
        message.put("words", java.util.List.of());
        message.put("duration", 0);
        message.put("chunkIndex", chunkIndex);
        message.put("done", true);
        messagingTemplate.convertAndSend("/topic/interview/" + scheduleId + "/transcription", message);
    }
}
