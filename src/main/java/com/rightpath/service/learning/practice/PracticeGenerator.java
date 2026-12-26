package com.rightpath.service.learning.practice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.rightpath.dto.learning.PracticeDtos.InterviewQa;
import com.rightpath.dto.learning.PracticeDtos.LessonExample;
import com.rightpath.dto.learning.PracticeDtos.LessonSection;
import com.rightpath.entity.learning.PracticeItem;
import com.rightpath.exceptions.AiServiceException;
import com.rightpath.service.impl.CodeExecutionEngine;
import com.rightpath.service.impl.CodeExecutionEngine.CaseOutcome;
import com.rightpath.service.impl.CodeExecutionEngine.ExecutionReport;
import com.rightpath.service.impl.CodeExecutionEngine.RunCase;
import com.rightpath.service.learning.LearningAi;
import com.rightpath.service.learning.practice.PracticeCatalog.Subject;
import com.rightpath.service.learning.practice.PracticeCatalog.Topic;

/**
 * Writes one batch of practice questions for a topic: MCQs and coding problems.
 *
 * <p>Quality rules (the reason this is more than one prompt):</p>
 * <ul>
 *   <li><b>Coding tests are verified by running code.</b> The model writes a
 *       reference solution with each problem. It is compiled and run on every
 *       test input on the platform's own engine, and the expected outputs are
 *       taken from that run, not from the model's guess. A problem whose
 *       solution does not compile, crashes, times out, prints nothing, or
 *       disagrees with the model's own sample outputs is dropped.</li>
 *   <li><b>MCQs are checked for shape:</b> four distinct options, a valid
 *       answer index, an explanation. Options are shuffled on the server,
 *       because the model tends to put the right answer first.</li>
 *   <li><b>Fresh questions.</b> Titles already generated for the topic are sent
 *       as "do not repeat", and later batches are asked to be harder.</li>
 * </ul>
 * This class never touches the database; the service saves what it returns.
 */
@Component
public class PracticeGenerator {

    private static final Logger log = LoggerFactory.getLogger(PracticeGenerator.class);

    static final int MCQS_PER_BATCH = 6;
    static final int CODING_PER_BATCH = 3;
    /** Theory topics: MCQs only, since their programs would have no single right output. */
    static final Set<String> THEORY_ONLY = Set.of("dsa-complexity", "java-threads");
    static final int MIN_SAMPLES = 1;
    static final int MIN_HIDDEN_TESTS = 3;
    private static final int AI_TIMEOUT_SECONDS = 180;

    private final LearningAi ai;
    private final CodeExecutionEngine engine;
    private final Random random = new Random();

    public PracticeGenerator(LearningAi ai, CodeExecutionEngine engine) {
        this.ai = ai;
        this.engine = engine;
    }

    /** Stored shapes. Content is shown to the candidate; the answer stays on the server. */
    public record McqContent(String prompt, List<String> options) {
    }

    public record McqAnswer(int correctIndex, String explanation) {
    }

    public record Sample(String input, String output, String explanation) {
    }

    public record CodingContent(String statement, String inputFormat, String outputFormat, String constraints,
            List<Sample> samples, List<String> hints) {
    }

    public record HiddenTest(String input, String output) {
    }

    public record CodingAnswer(List<HiddenTest> tests, String solution, String solutionLanguage) {
    }

    /** One question ready to save. */
    public record Draft(String kind, String title, String difficulty, Object content, Object answer) {
    }

    /**
     * @param batch           1 for the first batch on the topic; later batches are harder
     * @param existingTitles  titles already generated on the topic, not to be repeated
     */
    public List<Draft> generate(Subject subject, Topic topic, int batch, List<String> existingTitles) {
        // Concept subjects (aptitude, SQL theory, CS fundamentals) and theory topics are MCQ-only.
        int codingWanted = !subject.hasCoding() || THEORY_ONLY.contains(topic.key()) ? 0 : CODING_PER_BATCH;
        int mcqWanted = codingWanted == 0 ? MCQS_PER_BATCH + 2 : MCQS_PER_BATCH;
        JsonNode root = ai.askJson(prompt(subject, topic, batch, existingTitles, mcqWanted, codingWanted),
                AI_TIMEOUT_SECONDS);

        List<Draft> drafts = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        existingTitles.forEach(t -> seen.add(normaliseTitle(t)));

        for (JsonNode node : root.path("mcqs")) {
            Draft d = mcq(node);
            if (d != null && seen.add(normaliseTitle(d.title())) && drafts.size() < mcqWanted) {
                drafts.add(d);
            }
        }
        int coding = 0;
        for (JsonNode node : root.path("coding")) {
            if (coding >= codingWanted) {
                break;
            }
            Draft d = coding(node, subject);
            if (d != null && seen.add(normaliseTitle(d.title()))) {
                drafts.add(d);
                coding++;
            }
        }
        if (drafts.isEmpty()) {
            throw new AiServiceException("Could not prepare practice questions for this topic, please try again");
        }
        if (coding < codingWanted) {
            log.info("Practice batch for {}/{}: {} of {} coding problems passed verification", subject.key(),
                    topic.key(), coding, codingWanted);
        }
        return drafts;
    }

    // ── Prompt ────────────────────────────────────────────────────────────

    private String prompt(Subject subject, Topic topic, int batch, List<String> existingTitles, int mcqs,
            int coding) {
        String level = switch (topic.level()) {
            case BASIC -> "a beginner who is weak in programming; start very simple and build up";
            case INTERMEDIATE -> "a learner who knows the basics";
            case ADVANCED -> "a learner preparing for technical interviews";
        };
        String harder = batch > 1
                ? "This is practice set " + batch + " on this topic: make it noticeably harder than earlier sets."
                : "Mix difficulties: mostly EASY, some MEDIUM, at most one HARD.";
        StringBuilder p = new StringBuilder();
        p.append("You write practice questions for a learning platform for job candidates.\n")
                .append("Subject: ").append(subject.title()).append("\n")
                .append("Topic: ").append(topic.title()).append("\n")
                .append("Cover: ").append(topic.focus()).append("\n")
                .append("Audience: ").append(level).append(".\n")
                .append(harder).append("\n");
        if (!existingTitles.isEmpty()) {
            p.append("Do NOT repeat or rephrase these existing questions:\n");
            existingTitles.stream().limit(40).forEach(t -> p.append("- ").append(t).append("\n"));
        }
        p.append("\nWrite exactly ").append(mcqs).append(" multiple-choice questions");
        if (coding > 0) {
            p.append(" and exactly ").append(coding).append(" coding problems");
        }
        p.append(".\n\nMCQ rules: 4 distinct options, exactly one correct; test understanding, not trivia; ")
                .append("code snippets allowed inside the question using plain text; the explanation says why the ")
                .append("answer is right and why the most tempting wrong option is wrong.\n");
        if (coding > 0) {
            p.append("\nCoding problem rules:\n")
                    .append("- The program reads ALL input from standard input and prints the answer to standard ")
                    .append("output. No prompts like \"Enter a number\". Output must be exact and deterministic.\n")
                    .append("- Describe the input and output format precisely. Keep inputs small.\n")
                    .append("- Give 2 samples with input, output and a one-line explanation.\n")
                    .append("- Give 5 more test inputs (inputs only) including edge cases.\n")
                    .append("- Give a complete, correct reference solution in ")
                    .append(languageName(subject.referenceLanguage()))
                    .append(subject.referenceLanguage().equals("java")
                            ? " with a public class named Main"
                            : "")
                    .append(" that reads stdin exactly as described. It will be run to compute expected outputs.\n")
                    .append("- Give 2 short hints that guide without giving the answer.\n")
                    .append("- Practise this topic specifically (").append(topic.focus()).append(").\n");
        }
        p.append("\nJSON shape:\n{\"mcqs\":[{\"title\":\"short title\",\"prompt\":\"...\",\"options\":[\"a\",\"b\",\"c\",\"d\"],")
                .append("\"correctIndex\":0,\"explanation\":\"...\",\"difficulty\":\"EASY|MEDIUM|HARD\"}]");
        if (coding > 0) {
            p.append(",\n\"coding\":[{\"title\":\"...\",\"difficulty\":\"EASY|MEDIUM|HARD\",\"statement\":\"...\",")
                    .append("\"inputFormat\":\"...\",\"outputFormat\":\"...\",\"constraints\":\"...\",")
                    .append("\"samples\":[{\"input\":\"...\",\"output\":\"...\",\"explanation\":\"...\"}],")
                    .append("\"tests\":[\"input 1\",\"input 2\"],\"hints\":[\"...\"],\"solution\":\"full source code\"}]");
        }
        p.append("}");
        return p.toString();
    }

    // ── MCQ ───────────────────────────────────────────────────────────────

    Draft mcq(JsonNode node) {
        String prompt = LearningAi.text(node, "prompt", "");
        List<String> options = LearningAi.strings(node, "options");
        int correct = node.path("correctIndex").asInt(-1);
        if (prompt.isBlank() || options.size() != 4 || correct < 0 || correct >= options.size()
                || new HashSet<>(options.stream().map(o -> o.trim().toLowerCase(Locale.ROOT)).toList()).size() != 4) {
            return null;
        }
        String answer = options.get(correct);
        List<String> shuffled = new ArrayList<>(options);
        Collections.shuffle(shuffled, random);
        String title = LearningAi.text(node, "title", "");
        if (title.isBlank()) {
            title = prompt.length() > 80 ? prompt.substring(0, 77) + "..." : prompt;
        }
        return new Draft(PracticeItem.MCQ, clip(title, 290), difficulty(node),
                new McqContent(prompt, shuffled),
                new McqAnswer(shuffled.indexOf(answer), LearningAi.text(node, "explanation", "")));
    }

    // ── Coding ────────────────────────────────────────────────────────────

    Draft coding(JsonNode node, Subject subject) {
        String title = LearningAi.text(node, "title", "");
        String statement = LearningAi.text(node, "statement", "");
        String solution = LearningAi.text(node, "solution", "");
        if (title.isBlank() || statement.isBlank() || solution.isBlank()) {
            return null;
        }

        List<Sample> modelSamples = new ArrayList<>();
        for (JsonNode s : node.path("samples")) {
            String input = s.path("input").asText("");
            String output = s.path("output").asText("");
            if (!output.isBlank()) {
                modelSamples.add(new Sample(input, output, s.path("explanation").asText("")));
            }
        }
        LinkedHashSet<String> hiddenInputs = new LinkedHashSet<>();
        for (JsonNode t : node.path("tests")) {
            String input = t.isTextual() ? t.asText() : t.path("input").asText("");
            hiddenInputs.add(input);
        }
        modelSamples.forEach(s -> hiddenInputs.remove(s.input()));
        if (modelSamples.size() < MIN_SAMPLES || hiddenInputs.size() < MIN_HIDDEN_TESTS) {
            return null;
        }

        // Run the reference solution on every input; its output is the truth.
        List<RunCase> cases = new ArrayList<>();
        modelSamples.forEach(s -> cases.add(RunCase.freeRun(s.input())));
        hiddenInputs.forEach(in -> cases.add(RunCase.freeRun(in)));
        String language = subject.referenceLanguage();
        ExecutionReport report;
        try {
            report = engine.execute(solution, language, cases);
        } catch (RuntimeException e) {
            log.warn("Practice reference solution could not run for '{}': {}", title, e.getMessage());
            return null;
        }
        if (report.compileError() != null || report.outcomes().size() != cases.size()
                || report.outcomes().stream().anyMatch(o -> !o.passed() || o.output() == null
                        || o.output().isBlank())) {
            log.info("Dropped practice problem '{}': reference solution failed ({})", title, report.status());
            return null;
        }

        List<Sample> samples = new ArrayList<>();
        for (int i = 0; i < modelSamples.size(); i++) {
            Sample s = modelSamples.get(i);
            String actual = report.outcomes().get(i).output();
            // The statement's samples and the solution must agree, or the problem is ambiguous.
            if (!sameOutput(s.output(), actual)) {
                log.info("Dropped practice problem '{}': sample {} disagrees with the reference solution", title,
                        i + 1);
                return null;
            }
            samples.add(new Sample(s.input(), actual, s.explanation()));
        }
        List<HiddenTest> tests = new ArrayList<>();
        List<CaseOutcome> hiddenOutcomes = report.outcomes().subList(modelSamples.size(), cases.size());
        int i = 0;
        for (String input : hiddenInputs) {
            tests.add(new HiddenTest(input, hiddenOutcomes.get(i++).output()));
        }

        CodingContent content = new CodingContent(statement, LearningAi.text(node, "inputFormat", ""),
                LearningAi.text(node, "outputFormat", ""), LearningAi.text(node, "constraints", ""), samples,
                LearningAi.strings(node, "hints").stream().limit(3).toList());
        return new Draft(PracticeItem.CODING, clip(title, 290), difficulty(node), content,
                new CodingAnswer(tests, solution, language));
    }

    // ── Tutorial chapter ──────────────────────────────────────────────────

    /** Bumped whenever the chapter prompt is meaningfully upgraded; opened legacy chapters auto-upgrade once. */
    public static final int CURRENT_LESSON_VERSION = 2;

    /** A chapter as stored (navigation is added when it is served). */
    public record StoredLesson(String intro, List<LessonSection> sections, List<String> keyPoints,
            List<String> commonMistakes, List<InterviewQa> interviewQuestions, Integer version) {
    }

    private static final int LESSON_TIMEOUT_SECONDS = 180;

    /**
     * Writes one W3Schools-style chapter: short sections, each explaining one
     * idea with a small example and "example explained". For coding subjects every
     * example is a complete program; it is run on the platform's engine and the
     * real output is stored beside it, so the page never shows an invented output.
     * An example that does not run keeps its code but shows no output.
     */
    public StoredLesson lesson(Subject subject, Topic topic) {
        boolean runnable = subject.hasCoding();
        String lang = runnable ? subject.referenceLanguage() : exampleLanguage(subject);
        String prompt = "You write a deep, beginner-friendly tutorial chapter for job seekers preparing for "
                + "technical interviews. Do NOT give brief 1-2 line summaries.\n"
                + "Subject: " + subject.title() + "\nChapter: " + topic.title() + "\nCover: " + topic.focus()
                + "\nLevel: " + topic.level().name().toLowerCase(Locale.ROOT) + "\n\n"
                + "Rules:\n- Clear, thorough progression from basic to deeper: 5 to 7 sections.\n"
                + "- Each section's \"body\": write a rich, deep explanation (2 to 4 clear paragraphs plus bullet "
                + "lists using **bold** and `code`) covering: plain-English definition & real-world analogy, "
                + "how it works under the hood, key rules/syntax, and practical trade-offs (when to use vs avoid).\n"
                + "- Each section's \"example\": put clear inline comments RIGHT INSIDE the code explaining each "
                + "important line in plain English (`#` comments for python/yaml/bash/text, `--` for sql, `//` for "
                + "java/javascript/typescript/c/cpp), numbered where helpful (e.g. `// 1. ...` or `# 1. ...`), AND "
                + "provide a guided line-by-line \"explanation\" that explains what the code does overall, walks "
                + "through why each key line is written in execution order (referencing line numbers or exact statements "
                + "with `backticks`), and notes what would break or change if a key line were omitted.\n"
                + (runnable
                        ? "- Every example is a COMPLETE " + languageName(lang) + " program"
                                + ("java".equals(lang) ? " with a public class named Main" : "")
                                + " that reads no input and prints its result, so it can be run as is.\n"
                        : conceptExampleRule(subject, lang))
                + "- Then 5 to 7 key points, 3 to 4 common mistakes beginners make (with why it happens and the fix), "
                + "and 4 interview questions freshers are asked on this chapter. For each interview question, write a "
                + "clear, thorough, interview-ready answer (4 to 6 sentences): start with a direct definition, explain "
                + "how and why it works under the hood, include a concise real-world use case or inline code snippet "
                + "when relevant (use `backticks`), and end with a common pitfall or follow-up tip interviewers look for.\n\n"
                + "JSON shape:\n{\"intro\":\"3-5 clear sentences\",\"sections\":[{\"heading\":\"...\",\"body\":\"...\","
                + "\"example\":{\"code\":\"...\",\"explanation\":\"...\"}}],\"keyPoints\":[\"...\"],"
                + "\"commonMistakes\":[\"...\"],\"interviewQuestions\":[{\"question\":\"...\",\"answer\":\"...\"}]}";
        JsonNode root = ai.askJson(prompt, LESSON_TIMEOUT_SECONDS);

        List<LessonSection> sections = new ArrayList<>();
        for (JsonNode s : root.path("sections")) {
            String heading = LearningAi.text(s, "heading", "");
            String body = LearningAi.text(s, "body", "");
            if (heading.isBlank() || body.isBlank()) {
                continue;
            }
            LessonExample example = null;
            JsonNode ex = s.path("example");
            String code = ex.path("code").asText("");
            if (!code.isBlank()) {
                example = new LessonExample(code, lang, ex.path("explanation").asText(""),
                        runnable ? runExample(code, lang) : null);
            }
            sections.add(new LessonSection(heading, body, example));
        }
        if (sections.isEmpty()) {
            throw new AiServiceException("Could not write this chapter, please try again");
        }
        List<InterviewQa> qa = new ArrayList<>();
        for (JsonNode q : root.path("interviewQuestions")) {
            String question = LearningAi.text(q, "question", "");
            if (!question.isBlank()) {
                qa.add(new InterviewQa(question, LearningAi.text(q, "answer", "")));
            }
        }
        return new StoredLesson(LearningAi.text(root, "intro", ""), sections, LearningAi.strings(root, "keyPoints"),
                LearningAi.strings(root, "commonMistakes"), qa, CURRENT_LESSON_VERSION);
    }

    /** The real output of an example, or null when it does not compile, crashes or prints nothing. */
    private String runExample(String code, String language) {
        try {
            ExecutionReport r = engine.execute(code, language, List.of(RunCase.freeRun("")));
            if (r.compileError() == null && !r.outcomes().isEmpty() && r.outcomes().get(0).passed()) {
                String out = r.outcomes().get(0).output();
                return out == null || out.isBlank() ? null : out;
            }
        } catch (RuntimeException e) {
            log.debug("Lesson example did not run: {}", e.getMessage());
        }
        return null;
    }

    /**
     * The language concept-subject examples are written in. "html" and "jsx" examples
     * get a live preview ("Try it Yourself") in the browser; the rest are shown as code.
     */
    static String exampleLanguage(Subject subject) {
        return switch (subject.key()) {
            case "sql" -> "sql";
            case "web" -> "html";
            case "react" -> "jsx";
            case "typescript" -> "typescript";
            case "node", "mongodb" -> "javascript";
            case "spring" -> "java";
            case "git", "devops" -> "bash";
            default -> "text";
        };
    }

    /** How examples must look for a subject whose code is not run on the server. */
    private static String conceptExampleRule(Subject subject, String lang) {
        return switch (lang) {
            case "html" -> "- Every example is a COMPLETE small HTML page (<!DOCTYPE html>, any CSS inside a <style> tag, "
                    + "any JavaScript inside a <script> tag, no external files) that shows the idea visually, "
                    + "because it is rendered live in the browser.\n";
            case "jsx" -> "- Every example is ONE self-contained React function component named App written in JSX, "
                    + "with NO import or export statements: use React.useState, React.useEffect and so on, and no "
                    + "other libraries, because it is rendered live as <App />. Only if the chapter is about a library "
                    + "(React Router, Redux, testing) write a short illustrative snippet instead.\n";
            case "text" -> "- Examples are short worked examples or model answers, written as plain text.\n";
            default -> "- Examples are short, realistic " + lang + " snippets as used at work for " + subject.title() + ".\n";
        };
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    /** Same comparison the engine grades with: trailing spaces and blank trailing lines are ignored. */
    public static boolean sameOutput(String expected, String actual) {
        return normaliseOutput(expected).equals(normaliseOutput(actual));
    }

    static String normaliseOutput(String value) {
        if (value == null) {
            return "";
        }
        String[] lines = value.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder b = new StringBuilder();
        for (String line : lines) {
            b.append(line.stripTrailing()).append('\n');
        }
        return b.toString().strip();
    }

    private static String difficulty(JsonNode node) {
        String d = LearningAi.text(node, "difficulty", "EASY").toUpperCase(Locale.ROOT);
        return Set.of("EASY", "MEDIUM", "HARD").contains(d) ? d : "EASY";
    }

    private static String normaliseTitle(String title) {
        return title == null ? "" : title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    public static String languageName(String key) {
        return switch (key) {
            case "java" -> "Java";
            case "python" -> "Python 3";
            case "javascript" -> "JavaScript (Node.js)";
            case "cpp" -> "C++";
            case "c" -> "C";
            default -> key;
        };
    }
}
