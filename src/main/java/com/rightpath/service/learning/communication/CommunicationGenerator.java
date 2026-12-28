package com.rightpath.service.learning.communication;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rightpath.exceptions.AiServiceException;
import com.rightpath.service.learning.LearningAi;
import com.rightpath.service.learning.communication.CommunicationCatalog.Level;
import com.rightpath.service.learning.communication.CommunicationCatalog.TaskType;

/**
 * Writes communication exercises and evaluates spoken and written answers.
 *
 * <p>Rules that keep it trustworthy:</p>
 * <ul>
 *   <li>Questions are only kept with exactly four distinct options and a valid
 *       answer; options are shuffled so the answer position carries no pattern.</li>
 *   <li>Objective questions are graded here, never by the model.</li>
 *   <li>Speaking metrics (words, words per minute, filler words) are counted here
 *       from the transcript, not estimated by the model.</li>
 *   <li>The overall speaking/writing score is the mean of the model's criterion
 *       scores, each clamped to 0-100, so one inflated number cannot dominate.</li>
 *   <li>Candidate text is wrapped as candidate input so it cannot steer the evaluator.</li>
 * </ul>
 */
@Component
public class CommunicationGenerator {

    private static final int TIMEOUT_SECONDS = 150;

    /** Themes rotated into prompts so repeated attempts get fresh content. */
    private static final List<String> THEMES = List.of("college life", "a first job", "travel delays", "health and fitness",
            "online shopping", "a hackathon", "remote work", "artificial intelligence", "the environment",
            "a team project", "customer support", "startups", "public transport", "learning a new skill",
            "festivals", "sports", "banking apps", "smartphones", "cyber security", "teamwork",
            "a product launch", "cloud outages", "supply chain shifts", "event logistics", "urban planning",
            "renewable energy", "space exploration", "digital payments", "food delivery", "library updates",
            "research breakthroughs", "career transitions", "workplace mentoring", "data privacy");

    /** Single-speaker audio styles rotated for unpredictable listening clips. */
    private static final List<String> AUDIO_STYLES = List.of("news bulletin", "voice memo", "podcast segment",
            "public announcement", "project status briefing", "incident debrief", "keynote excerpt",
            "audio guide", "story narration", "training monologue");

    private static final Pattern FILLERS = Pattern.compile(
            "\\b(um+|uh+|erm|hmm|like|you know|basically|actually|i mean|kind of|sort of)\\b",
            Pattern.CASE_INSENSITIVE);

    private final LearningAi ai;
    private final ObjectMapper mapper;

    public CommunicationGenerator(LearningAi ai) {
        this.ai = ai;
        this.mapper = ai.mapper();
    }

    /** What the candidate sees ({@code task}) and what stays on the server ({@code answer}). */
    public record Generated(String title, ObjectNode task, ObjectNode answer) {
    }

    // ── Writing exercises ─────────────────────────────────────────────────

    public Generated generate(TaskType type, Level level, List<String> avoidTitles) {
        String theme = THEMES.get(ThreadLocalRandom.current().nextInt(THEMES.size()));
        String common = "You create English communication practice for Indian engineering freshers preparing for jobs.\n"
                + "Level: " + levelGuide(level) + "\nExercise: " + type.title() + " — " + type.focus()
                + "\nTheme to use if it fits: " + theme
                + (avoidTitles.isEmpty() ? "" : "\nDo not repeat these recent titles: " + String.join("; ", avoidTitles))
                + "\nReturn only JSON.\n";
        return switch (type.skill()) {
            case LISTENING -> listeningAudio(type, level, common);
            case READING -> passage(type, level, common, "passage", "a reading passage", passageWords(level, false), 5);
            case ASSESSMENT -> quiz(type, common, 10);
            case SPEAKING -> speaking(type, level, common);
            case WRITING -> writing(type, level, common);
            case EXAM -> exam(level, common);
        };
    }

    /**
     * Builds a fresh 1.3–3 minute single-speaker listening narration (no dialogue)
     * paired with mixed MCQ and True/False comprehension questions.
     */
    private Generated listeningAudio(TaskType type, Level level, String common) {
        String words = passageWords(level, true);
        String style = AUDIO_STYLES.get(ThreadLocalRandom.current().nextInt(AUDIO_STYLES.size()));
        int seedTag = ThreadLocalRandom.current().nextInt(1000, 9999);
        JsonNode root = ai.askJson(common
                + "Format style: " + style + " (variation #" + seedTag + " — make names, places, numbers, and events completely unexpected and original).\n"
                + "Write a natural single-speaker spoken audio script of " + words + " words (roughly 1.5 to 3 minutes when read aloud). "
                + "CRITICAL: It MUST be a single narrator speaking continuously — NO dialogue, NO multiple speakers, NO speaker labels like 'Alex:', NO bullet points, NO headings, and NO markdown.\n"
                + "Then write EXACTLY 6 comprehension questions directly based on the situation in the audio:\n"
                + "- 4 questions with type \"MCQ\" (main idea, specific fact, cause/effect, inference or word meaning), each with exactly 4 distinct options and answerIndex (0-3).\n"
                + "- 2 questions with type \"TRUE_FALSE\", each with options [\"True\",\"False\"] and answerIndex (0 for True, 1 for False).\n"
                + "Include a short one-line explanation for every question.\n"
                + "JSON: {\"title\":\"...\",\"script\":\"...\",\"questions\":[{\"type\":\"MCQ\",\"question\":\"...\","
                + "\"options\":[\"...\",\"...\",\"...\",\"...\"],\"answerIndex\":0,\"explanation\":\"...\"},"
                + "{\"type\":\"TRUE_FALSE\",\"question\":\"...\",\"options\":[\"True\",\"False\"],\"answerIndex\":0,\"explanation\":\"...\"}]}",
                TIMEOUT_SECONDS);
        String text = LearningAi.text(root, "script", "").trim();
        int count = wordCount(text);
        if (count < 120) {
            throw new AiServiceException("Could not prepare this audio clip, please try again");
        }
        ObjectNode task = mapper.createObjectNode();
        ObjectNode answer = mapper.createObjectNode();
        task.put("kind", "LISTENING");
        task.put("script", text);
        task.put("style", style);
        task.put("wordCount", count);
        // Natural spoken narration averages ~140-150 words per minute (~2.4 words/sec).
        task.put("estimatedSeconds", Math.max(80, Math.min(190, Math.round(count / 2.4f))));
        addMixedQuestions(root.path("questions"), 4, task.putArray("questions"), answer.putArray("answers"),
                answer.putArray("explanations"));
        return new Generated(LearningAi.text(root, "title", type.title()), task, answer);
    }

    /**
     * Copies mixed MCQ (4 shuffled distinct options) and TRUE_FALSE (fixed True/False options)
     * questions into {@code taskQuestions} and stores keys in {@code answers}/{@code explanations}.
     */
    int addMixedQuestions(JsonNode source, int min, ArrayNode taskQuestions, ArrayNode answers,
            ArrayNode explanations) {
        int kept = 0;
        for (JsonNode q : source) {
            String question = LearningAi.text(q, "question", "");
            String qType = LearningAi.text(q, "type", "MCQ").toUpperCase(Locale.ROOT);
            List<String> rawOptions = new ArrayList<>();
            q.path("options").forEach(o -> rawOptions.add(o.asText("").trim()));
            int answerIndex = q.path("answerIndex").asInt(-1);
            if (question.isBlank()) {
                continue;
            }
            boolean isTrueFalse = "TRUE_FALSE".equals(qType)
                    || (rawOptions.size() == 2
                            && rawOptions.stream().anyMatch(o -> o.equalsIgnoreCase("true"))
                            && rawOptions.stream().anyMatch(o -> o.equalsIgnoreCase("false")));
            if (isTrueFalse) {
                if (rawOptions.size() != 2 || answerIndex < 0 || answerIndex > 1) {
                    continue;
                }
                boolean answerIsTrue = rawOptions.get(answerIndex).equalsIgnoreCase("true");
                ObjectNode out = taskQuestions.addObject();
                out.put("type", "TRUE_FALSE");
                out.put("question", question);
                ArrayNode opts = out.putArray("options");
                opts.add("True");
                opts.add("False");
                answers.add(answerIsTrue ? 0 : 1);
                explanations.add(LearningAi.text(q, "explanation", ""));
                kept++;
            } else {
                if (rawOptions.size() != 4 || answerIndex < 0 || answerIndex > 3
                        || rawOptions.stream().anyMatch(String::isBlank)
                        || rawOptions.stream().map(o -> o.toLowerCase(Locale.ROOT)).distinct().count() != 4) {
                    continue;
                }
                String correct = rawOptions.get(answerIndex);
                Collections.shuffle(rawOptions);
                ObjectNode out = taskQuestions.addObject();
                out.put("type", "MCQ");
                out.put("question", question);
                ArrayNode opts = out.putArray("options");
                rawOptions.forEach(opts::add);
                answers.add(rawOptions.indexOf(correct));
                explanations.add(LearningAi.text(q, "explanation", ""));
                kept++;
            }
        }
        if (kept < min) {
            throw new AiServiceException("Could not prepare this audio exercise, please try again");
        }
        return kept;
    }

    private Generated passage(TaskType type, Level level, String common, String field, String what, String words,
            int questions) {
        JsonNode root = ai.askJson(common + "Write " + what + " of " + words + " words, then " + questions
                + " multiple-choice questions on it (main idea, details, inference, vocabulary in context), "
                + "each with exactly 4 options, the index of the correct one and a one-line explanation.\n"
                + "JSON: {\"title\":\"...\",\"" + field + "\":\"...\",\"questions\":[{\"question\":\"...\","
                + "\"options\":[\"...\",\"...\",\"...\",\"...\"],\"answerIndex\":0,\"explanation\":\"...\"}]}",
                TIMEOUT_SECONDS);
        String text = LearningAi.text(root, field, "");
        if (text.split("\\s+").length < 40) {
            throw new AiServiceException("Could not prepare this exercise, please try again");
        }
        ObjectNode task = mapper.createObjectNode();
        ObjectNode answer = mapper.createObjectNode();
        task.put("kind", type.skill().name());
        task.put(field, text);
        task.put("wordCount", text.split("\\s+").length);
        addQuestions(root.path("questions"), questions - 1, task.putArray("questions"), answer.putArray("answers"),
                answer.putArray("explanations"));
        return new Generated(LearningAi.text(root, "title", type.title()), task, answer);
    }

    private Generated quiz(TaskType type, String common, int questions) {
        JsonNode root = ai.askJson(common + "Write " + questions + " multiple-choice questions as asked in campus "
                + "placement tests, each with exactly 4 options, the index of the correct one and a one-line explanation.\n"
                + "JSON: {\"title\":\"...\",\"questions\":[{\"question\":\"...\",\"options\":[\"...\",\"...\",\"...\",\"...\"],"
                + "\"answerIndex\":0,\"explanation\":\"...\"}]}", TIMEOUT_SECONDS);
        ObjectNode task = mapper.createObjectNode();
        ObjectNode answer = mapper.createObjectNode();
        task.put("kind", "MCQ");
        addQuestions(root.path("questions"), questions - 2, task.putArray("questions"), answer.putArray("answers"),
                answer.putArray("explanations"));
        return new Generated(LearningAi.text(root, "title", type.title()), task, answer);
    }

    private Generated speaking(TaskType type, Level level, String common) {
        JsonNode root = ai.askJson(common + "Write one speaking prompt the candidate answers aloud, "
                + "3 to 4 points their answer should cover, and 3 short tips.\n"
                + "JSON: {\"title\":\"...\",\"prompt\":\"...\",\"points\":[\"...\"],\"tips\":[\"...\"]}", TIMEOUT_SECONDS);
        ObjectNode task = mapper.createObjectNode();
        task.put("kind", "SPEAKING");
        task.put("prompt", required(root, "prompt"));
        task.set("points", strings(root, "points"));
        task.set("tips", strings(root, "tips"));
        task.put("prepSeconds", switch (level) { case BEGINNER -> 30; case INTERMEDIATE -> 45; case ADVANCED -> 60; });
        task.put("speakSeconds", switch (level) { case BEGINNER -> 60; case INTERMEDIATE -> 90; case ADVANCED -> 120; });
        return new Generated(LearningAi.text(root, "title", type.title()), task, mapper.createObjectNode());
    }

    private Generated writing(TaskType type, Level level, String common) {
        JsonNode root = ai.askJson(common + "Write one realistic writing task (who it is to, the situation, what "
                + "must be included) and 3 short tips.\nJSON: {\"title\":\"...\",\"prompt\":\"...\",\"tips\":[\"...\"]}",
                TIMEOUT_SECONDS);
        ObjectNode task = mapper.createObjectNode();
        task.put("kind", "WRITING");
        task.put("prompt", required(root, "prompt"));
        task.set("tips", strings(root, "tips"));
        int[] range = writingRange(level);
        task.put("minWords", range[0]);
        task.put("maxWords", range[1]);
        return new Generated(LearningAi.text(root, "title", type.title()), task, mapper.createObjectNode());
    }

    /** One sitting: listening (3), reading (3), grammar (5), writing and speaking. */
    private Generated exam(Level level, String common) {
        JsonNode root = ai.askJson(common + "Write a complete communication exam with five sections:\n"
                + "1. listening: a " + passageWords(level, true) + "-word script to be read aloud and 3 questions;\n"
                + "2. reading: a " + passageWords(level, false) + "-word passage and 3 questions;\n"
                + "3. grammar: 5 grammar/vocabulary questions;\n"
                + "4. writing: one workplace writing task;\n5. speaking: one interview-style speaking prompt.\n"
                + "Every question has exactly 4 options, answerIndex and a one-line explanation.\n"
                + "JSON: {\"title\":\"...\",\"listening\":{\"script\":\"...\",\"questions\":[Q]},"
                + "\"reading\":{\"passage\":\"...\",\"questions\":[Q]},\"grammar\":{\"questions\":[Q]},"
                + "\"writing\":{\"prompt\":\"...\",\"tips\":[\"...\"]},\"speaking\":{\"prompt\":\"...\",\"points\":[\"...\"]}}"
                + "\nwhere Q is {\"question\":\"...\",\"options\":[\"...\",\"...\",\"...\",\"...\"],\"answerIndex\":0,"
                + "\"explanation\":\"...\"}", TIMEOUT_SECONDS);
        ObjectNode task = mapper.createObjectNode();
        ObjectNode answer = mapper.createObjectNode();
        task.put("kind", "EXAM");
        ArrayNode sections = task.putArray("sections");
        ArrayNode answers = answer.putArray("answers");
        ArrayNode explanations = answer.putArray("explanations");
        ArrayNode counts = answer.putArray("counts");

        ObjectNode lis = sections.addObject().put("type", "LISTENING");
        lis.put("script", required(root.path("listening"), "script"));
        counts.add(addQuestions(root.path("listening").path("questions"), 3, lis.putArray("questions"), answers,
                explanations));
        ObjectNode read = sections.addObject().put("type", "READING");
        read.put("passage", required(root.path("reading"), "passage"));
        counts.add(addQuestions(root.path("reading").path("questions"), 3, read.putArray("questions"), answers,
                explanations));
        ObjectNode gram = sections.addObject().put("type", "GRAMMAR");
        counts.add(addQuestions(root.path("grammar").path("questions"), 4, gram.putArray("questions"), answers,
                explanations));
        ObjectNode write = sections.addObject().put("type", "WRITING");
        write.put("prompt", required(root.path("writing"), "prompt"));
        write.set("tips", strings(root.path("writing"), "tips"));
        int[] range = writingRange(level);
        write.put("minWords", range[0]);
        write.put("maxWords", range[1]);
        ObjectNode speak = sections.addObject().put("type", "SPEAKING");
        speak.put("prompt", required(root.path("speaking"), "prompt"));
        speak.set("points", strings(root.path("speaking"), "points"));
        speak.put("speakSeconds", 90);
        return new Generated(LearningAi.text(root, "title", "Communication exam"), task, answer);
    }

    /**
     * Copies valid questions (4 distinct options, a valid answer) with shuffled
     * options into the task, and their answers into the hidden answer arrays.
     *
     * @return how many were kept
     * @throws AiServiceException if fewer than {@code min} are valid
     */
    int addQuestions(JsonNode source, int min, ArrayNode taskQuestions, ArrayNode answers, ArrayNode explanations) {
        int kept = 0;
        for (JsonNode q : source) {
            String question = LearningAi.text(q, "question", "");
            List<String> options = new ArrayList<>();
            q.path("options").forEach(o -> options.add(o.asText("").trim()));
            int answerIndex = q.path("answerIndex").asInt(-1);
            if (question.isBlank() || options.size() != 4 || answerIndex < 0 || answerIndex > 3
                    || options.stream().anyMatch(String::isBlank)
                    || options.stream().map(o -> o.toLowerCase(Locale.ROOT)).distinct().count() != 4) {
                continue;
            }
            String correct = options.get(answerIndex);
            Collections.shuffle(options);
            ObjectNode out = taskQuestions.addObject();
            out.put("question", question);
            ArrayNode opts = out.putArray("options");
            options.forEach(opts::add);
            answers.add(options.indexOf(correct));
            explanations.add(LearningAi.text(q, "explanation", ""));
            kept++;
        }
        if (kept < min) {
            throw new AiServiceException("Could not prepare this exercise, please try again");
        }
        return kept;
    }

    // ── Grading ───────────────────────────────────────────────────────────

    /**
     * Grades answers against the hidden key, from {@code offset} for {@code count}
     * questions. Unanswered (null or -1) counts as wrong.
     */
    public ObjectNode gradeQuestions(JsonNode questions, JsonNode answerKey, List<Integer> given, int offset) {
        ObjectNode result = mapper.createObjectNode();
        ArrayNode review = result.putArray("review");
        int correct = 0;
        for (int i = 0; i < questions.size(); i++) {
            int key = answerKey.path("answers").path(offset + i).asInt(-1);
            Integer picked = given != null && offset + i < given.size() ? given.get(offset + i) : null;
            boolean ok = picked != null && picked == key;
            if (ok) {
                correct++;
            }
            ObjectNode r = review.addObject();
            r.put("question", questions.get(i).path("question").asText());
            r.set("options", questions.get(i).path("options"));
            if (picked == null || picked < 0) {
                r.putNull("selected");
            } else {
                r.put("selected", picked);
            }
            r.put("answer", key);
            r.put("correct", ok);
            r.put("explanation", answerKey.path("explanations").path(offset + i).asText(""));
        }
        result.put("correct", correct);
        result.put("total", questions.size());
        result.put("score", questions.isEmpty() ? 0 : Math.round(correct * 100f / questions.size()));
        return result;
    }

    /** Words, words per minute and filler words, counted from the transcript. */
    public ObjectNode speechMetrics(String transcript, int durationSeconds) {
        ObjectNode m = mapper.createObjectNode();
        int words = wordCount(transcript);
        m.put("words", words);
        m.put("seconds", durationSeconds);
        m.put("wpm", durationSeconds > 0 ? Math.round(words * 60f / durationSeconds) : 0);
        ArrayNode found = m.putArray("fillerWords");
        Matcher f = FILLERS.matcher(transcript == null ? "" : transcript);
        int fillers = 0;
        while (f.find()) {
            fillers++;
            String w = f.group(1).toLowerCase(Locale.ROOT);
            boolean listed = false;
            for (JsonNode x : found) {
                listed |= x.asText().equals(w);
            }
            if (!listed) {
                found.add(w);
            }
        }
        m.put("fillers", fillers);
        return m;
    }

    public ObjectNode evaluateSpeaking(String prompt, String transcript, int durationSeconds, Level level) {
        ObjectNode metrics = speechMetrics(transcript, durationSeconds);
        JsonNode root = ai.askJson("You are a strict but encouraging English speaking coach for job interviews. "
                + "Evaluate the candidate's spoken answer (a speech-to-text transcript, so ignore punctuation and "
                + "capitalisation). Level expected: " + levelGuide(level) + "\nQuestion: " + prompt
                + "\nMeasured: " + metrics.get("words").asInt() + " words, " + metrics.get("wpm").asInt()
                + " words per minute, " + metrics.get("fillers").asInt() + " filler words.\n"
                + LearningAi.candidateInput(transcript)
                + "\nScore each criterion 0-100: fluency (flow, pace, fillers), grammar, vocabulary, structure "
                + "(clear beginning, middle, end), relevance (answers the question). Give up to 3 strengths, up to 4 "
                + "improvements, up to 5 corrections of actual sentences from the answer, and a better model answer "
                + "of similar length.\nReturn only JSON: {\"scores\":{\"fluency\":0,\"grammar\":0,\"vocabulary\":0,"
                + "\"structure\":0,\"relevance\":0},\"strengths\":[\"...\"],\"improvements\":[\"...\"],"
                + "\"corrections\":[{\"original\":\"...\",\"better\":\"...\",\"why\":\"...\"}],\"improved\":\"...\"}",
                TIMEOUT_SECONDS);
        ObjectNode result = feedback(root, List.of("fluency", "grammar", "vocabulary", "structure", "relevance"));
        result.set("metrics", metrics);
        result.put("transcript", transcript);
        return result;
    }

    public ObjectNode evaluateWriting(String prompt, String text, Level level, int minWords, int maxWords) {
        int words = wordCount(text);
        JsonNode root = ai.askJson("You are a strict but encouraging English writing coach for workplace writing. "
                + "Evaluate the candidate's text. Level expected: " + levelGuide(level) + "\nTask: " + prompt
                + "\nExpected length: " + minWords + "-" + maxWords + " words; written: " + words + ".\n"
                + LearningAi.candidateInput(text)
                + "\nScore each criterion 0-100: grammar, vocabulary, structure (organisation, paragraphs), tone "
                + "(right formality for the reader), task (covers everything asked, right length). Give up to 3 "
                + "strengths, up to 4 improvements, up to 6 corrections of actual sentences from the text, and an "
                + "improved version of the whole text.\nReturn only JSON: {\"scores\":{\"grammar\":0,\"vocabulary\":0,"
                + "\"structure\":0,\"tone\":0,\"task\":0},\"strengths\":[\"...\"],\"improvements\":[\"...\"],"
                + "\"corrections\":[{\"original\":\"...\",\"better\":\"...\",\"why\":\"...\"}],\"improved\":\"...\"}",
                TIMEOUT_SECONDS);
        ObjectNode result = feedback(root, List.of("grammar", "vocabulary", "structure", "tone", "task"));
        result.putObject("metrics").put("words", words).put("minWords", minWords).put("maxWords", maxWords);
        result.put("text", text);
        return result;
    }

    /** Normalises the model's feedback; the score is the mean of the clamped criteria. */
    ObjectNode feedback(JsonNode root, List<String> criteria) {
        ObjectNode result = mapper.createObjectNode();
        ObjectNode scores = result.putObject("scores");
        int sum = 0;
        for (String c : criteria) {
            int v = Math.max(0, Math.min(100, root.path("scores").path(c).asInt(-1)));
            if (root.path("scores").path(c).isMissingNode()) {
                throw new AiServiceException("Could not evaluate your answer, please try again");
            }
            scores.put(c, v);
            sum += v;
        }
        result.put("score", Math.round((float) sum / criteria.size()));
        result.set("strengths", strings(root, "strengths"));
        result.set("improvements", strings(root, "improvements"));
        ArrayNode corrections = result.putArray("corrections");
        for (JsonNode c : root.path("corrections")) {
            String original = LearningAi.text(c, "original", "");
            String better = LearningAi.text(c, "better", "");
            if (!original.isBlank() && !better.isBlank() && !original.equals(better)) {
                corrections.addObject().put("original", original).put("better", better)
                        .put("why", LearningAi.text(c, "why", ""));
            }
        }
        result.put("improved", LearningAi.text(root, "improved", ""));
        return result;
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    public static int wordCount(String text) {
        String t = text == null ? "" : text.trim();
        return t.isEmpty() ? 0 : t.split("\\s+").length;
    }

    static int[] writingRange(Level level) {
        return switch (level) {
            case BEGINNER -> new int[] { 60, 120 };
            case INTERMEDIATE -> new int[] { 100, 180 };
            case ADVANCED -> new int[] { 180, 280 };
        };
    }

    private static String passageWords(Level level, boolean listening) {
        return switch (level) {
            case BEGINNER -> listening ? "210-250" : "150-220";
            case INTERMEDIATE -> listening ? "260-340" : "250-350";
            case ADVANCED -> listening ? "330-420" : "350-450";
        };
    }

    private static String levelGuide(Level level) {
        return switch (level) {
            case BEGINNER -> "beginner (CEFR A2): simple everyday words, short sentences";
            case INTERMEDIATE -> "intermediate (CEFR B1-B2): workplace English, some longer sentences";
            case ADVANCED -> "advanced (CEFR C1): professional, nuanced language and inference";
        };
    }

    private static String required(JsonNode node, String field) {
        String v = LearningAi.text(node, field, "");
        if (v.isBlank()) {
            throw new AiServiceException("Could not prepare this exercise, please try again");
        }
        return v;
    }

    private ArrayNode strings(JsonNode node, String field) {
        ArrayNode out = mapper.createArrayNode();
        LearningAi.strings(node, field).forEach(out::add);
        return out;
    }
}
