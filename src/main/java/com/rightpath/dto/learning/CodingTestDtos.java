package com.rightpath.dto.learning;

import java.time.LocalDateTime;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Proctored learning coding tests: practice, weekly and final. */
public final class CodingTestDtos {

    private CodingTestDtos() {
    }

    public record StartRequest(@NotBlank String jobPrefix, @NotBlank String kind, @Size(max = 30) String topic) {
    }

    /** {@code topic}: a practice topic's title, null for the overall mix. {@code complete}: every test case passed.
     * An attempt without its questions: those are sent only once the clock starts. */
    public record AttemptView(String id, String kind, String jobPrefix, String status, int questionCount,
            int durationMinutes, Integer score, Integer testsPassed, Integer testsTotal, Boolean passed,
            LocalDateTime createdAt, LocalDateTime startedAt, LocalDateTime submittedAt, LocalDateTime opensAt,
            LocalDateTime dueAt, String topic, int tryNo, boolean complete) {
    }

    /** The paper, as the exam screen reads it, the time left on the server's clock, and the code saved so far. */
    public record PaperView(AttemptView attempt, String questionsJson, long secondsLeft, List<Answer> answers) {
    }

    /**
     * Runs one question's code. {@code mode}: RUN (test cases, or the candidate's own input when
     * {@code customInput} is set), SAVE (stores the code, runs nothing) or SUBMIT (stores it and runs the test cases).
     */
    public record RunRequest(int questionId, @NotBlank String language, @NotBlank @Size(max = 100_000) String code,
            String customInput, String mode) {
    }

    public record Answer(int questionId, String language, @Size(max = 100_000) String code) {
    }

    public record SubmitRequest(List<Answer> answers, String endReason, Integer warnings) {
    }

    /** What the roadmap cards show for one job. {@code open...}: assigned and still to be taken, or in progress.
     * {@code practiceLeft} and {@code practiceDone} count questions. {@code practice}: the overall mix first, then each
     * topic. {@code toRetry}: the latest try of each practice set with test cases still failing. */
    public record Summary(String jobPrefix, int passMark, AttemptView lastPractice, AttemptView lastWeekly,
            AttemptView bestFinal, AttemptView openPractice, AttemptView openWeekly, AttemptView openFinal,
            int practiceLeft, int practiceDone, List<PracticeProgress> practice, List<AttemptView> toRetry) {
    }

    /** {@code key} is null for the overall mix. Scores are averages over the sets: first try, and best try. */
    public record PracticeProgress(String key, String title, int left, int sets, int completed, Integer firstScore,
            Integer bestScore) {
    }

    /** One question of a finished test, with the code the candidate wrote. {@code code} is null when left unanswered. */
    public record QuestionReview(int questionId, String title, String description, String difficulty, String language,
            String code, int testsPassed, int testsTotal) {
    }

    /** {@code tries}: every finished try on these questions, oldest first. */
    public record ResultView(AttemptView test, Integer warnings, String endReason, List<QuestionReview> questions,
            List<AttemptView> tries, boolean canRetry) {
    }

    // ── Admin: Manage Access ──────────────────────────────────────────────

    /** {@code questions}: the paper, in the shape L1 papers use. */
    public record AssignRequest(@NotBlank String jobPrefix, @NotBlank String kind, @NotNull JsonNode questions,
            @Min(5) @Max(120) int minutesPerQuestion, LocalDateTime opensAt, LocalDateTime dueAt) {
    }

    /** {@code state}: SCHEDULED, OPEN, IN_PROGRESS, MISSED or SUBMITTED. */
    public record AssignedTest(AttemptView test, String state, String assignedBy, List<String> questionTitles,
            Integer warnings, String endReason) {
    }

    /** {@code emailed}: false when the test was assigned but the email could not be sent. */
    public record AssignResult(AssignedTest assigned, boolean emailed) {
    }
}
