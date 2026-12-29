package com.rightpath.dto.learning;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response shapes of the practice hub ({@code /api/learning/practice-hub}). */
public final class PracticeDtos {

    private PracticeDtos() {
    }

    // ── Hub (dashboard) ───────────────────────────────────────────────────

    public record HubView(PracticeStats stats, StreakView streak, List<BadgeView> badges, BadgeView nextBadge,
            UpNext upNext, FocusView focus, List<SubjectCard> subjects) {
    }

    /**
     * "Where you are weakest and should improve first", with where it comes from:
     * RESULTS (the candidate's released interview/assessment results), PRACTICE
     * (low accuracy in practice) or START (nothing to go on yet: the first core
     * skill to begin with). score and target are null for START.
     */
    public record FocusView(String source, String headline, String message, String subjectKey, String subjectTitle,
            String topicKey, String topicTitle, Integer score, Integer target, List<String> otherWeakAreas) {
    }

    /** Totals over every question generated for the candidate. */
    public record PracticeStats(int questions, int solved, int attempted, int mcqSolved, int codingSolved,
            int percentSolved, int topicsMastered) {
    }

    public record StreakView(int current, int best, boolean solvedToday, List<DayView> week) {
    }

    /** One day of the week strip, oldest first; label is the weekday's first letter. */
    public record DayView(LocalDate date, String label, boolean active, boolean today) {
    }

    public record BadgeView(String key, String title, String description, String icon, boolean earned, int current,
            int target) {
    }

    /** What to do next: an open question, or a topic to start. */
    public record UpNext(String subjectKey, String subjectTitle, String topicKey, String topicTitle, String itemId,
            String itemTitle, String kind) {
    }

    /**
     * One skill on the fresher skill map. accuracy is solved / attempted, null
     * until something has been attempted; weak means low accuracy in practice or
     * a weak skill in the candidate's released results.
     */
    public record SubjectCard(String key, String title, String tagline, String why, boolean essential,
            boolean coding, List<String> languages, int topics, int questions, int solved, int percentSolved,
            Integer accuracy, boolean weak, boolean recommended, int topicsMastered, String track) {
    }

    // ── Subject (learning path) ───────────────────────────────────────────

    public record SubjectView(String key, String title, String tagline, String why, boolean coding,
            List<String> languages, boolean recommended, int mcqAnswered, int mcqTotal, int codingSolved,
            int codingTotal, Integer accuracy, List<TopicRow> topics) {
    }

    /**
     * One chapter on the path. {@code items} is empty until the candidate opens
     * the topic for the first time (that is when its questions are generated).
     */
    public record TopicRow(String key, String title, String level, String focus, int mcqCount, int codingCount,
            int solved, int pending, boolean mastered, Integer accuracy, boolean weak, boolean canGenerateMore,
            List<ItemSummary> items) {
    }

    public record ItemSummary(String id, String kind, String title, String difficulty, String status, int position) {
    }

    /** Admin → candidate profile: one practice question the candidate has answered. */
    public record PracticeRecordRow(String id, String subjectKey, String subjectTitle, String topicTitle, String kind,
            String title, String difficulty, String status, int attempts, LocalDateTime solvedAt) {
    }

    // ── One question ──────────────────────────────────────────────────────

    public record ItemView(String id, String subjectKey, String subjectTitle, String topicKey, String topicTitle,
            String level, String kind, String title, String difficulty, String status, int attempts, McqView mcq,
            CodingView coding, String previousId, String nextId) {
    }

    /** correctIndex and explanation are null until the question is answered. */
    public record McqView(String prompt, List<String> options, Integer selectedIndex, Integer correctIndex,
            String explanation) {
    }

    /**
     * A learning-practice coding problem. All test cases are included for practice;
     * formal coding assessments use separate DTOs and continue to keep their tests hidden.
     * The reference solution is sent once it is unlocked (solved, or tried
     * {@code solutionUnlockAttempts} times).
     */
    public record CodingView(
            String statement, String inputFormat, String outputFormat, String constraints,
            List<SampleView> samples, List<SampleView> testCases, List<String> hints, int hiddenTests,
            List<String> languages, Map<String, String> starterCode, String lastLanguage, String lastCode,
            boolean solutionUnlocked, int solutionUnlockAttempts, String solution, String solutionLanguage) {
    }

    public record SampleView(String input, String output, String explanation) {
    }

    // ── Tutorial chapter (W3Schools style) ────────────────────────────────

    /**
     * One topic's chapter. runnable says whether its examples can be run in the
     * browser ("Try it yourself"); concept subjects such as SQL theory or aptitude
     * show examples without a Run button. previous/next walk the subject's path.
     */
    public record LessonView(String subjectKey, String subjectTitle, String topicKey, String title, String level,
            boolean runnable, String language, String intro, List<LessonSection> sections, List<String> keyPoints,
            List<String> commonMistakes, List<InterviewQa> interviewQuestions, String previousTopicKey,
            String previousTitle, String nextTopicKey, String nextTitle) {
    }

    /** A heading, its explanation (light markdown) and an optional example. */
    public record LessonSection(String heading, String body, LessonExample example) {
    }

    /**
     * output is what the platform printed when it ran the code, so it is real;
     * null when the example is not runnable or did not run cleanly.
     */
    public record LessonExample(String code, String language, String explanation, String output) {
    }

    public record InterviewQa(String question, String answer) {
    }

    /** "Try it yourself": run any snippet with optional stdin. Not graded, nothing stored. */
    public record PlaygroundRequest(@NotBlank @Size(max = 20) String language,
            @NotBlank @Size(max = 20_000) String code,
            @Size(max = 5_000) String input) {
    }

    public record PlaygroundResult(String status, String output, String error, long durationMs) {
    }

    // ── Answering ─────────────────────────────────────────────────────────

    public record McqAnswerRequest(@NotNull @Min(0) @Max(9) Integer selectedIndex) {
    }

    /** One MCQ answered wrong, for the revision list. */
    public record MistakeView(String itemId, String title, String subjectKey, String subjectTitle, String topicKey,
            String topicTitle) {
    }

    public record McqAnswerResult(boolean correct, int correctIndex, String explanation, ItemSummary item,
            List<BadgeView> newBadges) {
    }

    public record CodeRunRequest(@NotBlank @Size(max = 20) String language,
            @NotBlank @Size(max = 50_000) String code,
            @Size(max = 10_000) String customInput) {
    }

    public record CodeSubmitRequest(@NotBlank @Size(max = 20) String language,
            @NotBlank @Size(max = 50_000) String code) {
    }

    /** One case. For a hidden case, input, expected and actual output are withheld. */
    public record CaseResult(int index, boolean hidden, String input, String expectedOutput, String actualOutput,
            String status, boolean passed, String errorMessage, String hint, long durationMs) {
    }

    /**
     * A run (samples or custom input; not graded) or a submission (samples and
     * hidden tests; graded). {@code item} and {@code newBadges} are set on a
     * submission only.
     */
    public record CodeRunResult(boolean submission, String status, String compileError, int passed, int total,
            List<CaseResult> cases, boolean solved, ItemSummary item, List<BadgeView> newBadges, String solution) {
    }

    // ── Roadmap → tutorial links ─────────────────────────────────────────

    /** The roadmap's weak skills with their topic titles, as the candidate sees them. */
    public record SkillLinksRequest(@NotNull @Size(max = 30) List<@Valid SkillTopics> skills) {
    }

    public record SkillTopics(@NotBlank @Size(max = 120) String skillName,
            @Size(max = 40) List<@Size(max = 200) String> topics) {
    }

    /**
     * Where a roadmap skill is taught in Job-ready skills, and which chapters to
     * cover most. Skills with no tutorial (e.g. communication) are left out.
     */
    public record SkillLink(String skillName, String subjectKey, String subjectTitle, int chaptersMastered,
            int chaptersTotal, List<ChapterTip> chapters, List<ChapterRef> path) {
    }

    /**
     * One chapter of the skill's full Basic → Advanced path, in study order.
     * {@code suggested}: it is one of the chapters to cover most.
     */
    public record ChapterRef(String topicKey, String title, String level, boolean started, boolean mastered,
            Integer accuracy, boolean suggested) {
    }

    /**
     * One chapter to cover. {@code source}: INTERVIEW (matches a gap from the
     * results), PRACTICE (low accuracy in practice) or NEXT (the next chapter not
     * yet mastered); {@code reason} says it in words.
     */
    public record ChapterTip(String topicKey, String title, String level, String source, String reason,
            Integer accuracy, boolean mastered) {
    }
}
