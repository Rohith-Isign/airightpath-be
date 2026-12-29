package com.rightpath.dto.learning;

import java.time.LocalDateTime;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Proctored learning coding tests: practice, weekly and final. */
public final class CodingTestDtos {

    private CodingTestDtos() {
    }

    public record StartRequest(@NotBlank String jobPrefix, @NotBlank String kind) {
    }

    /** An attempt without its questions: those are sent only once the clock starts. */
    public record AttemptView(String id, String kind, String jobPrefix, String status, int questionCount,
            int durationMinutes, Integer score, Integer testsPassed, Integer testsTotal, Boolean passed,
            LocalDateTime createdAt, LocalDateTime submittedAt) {
    }

    /** The paper, as the exam screen reads it, and the time left on the server's clock. */
    public record PaperView(AttemptView attempt, String questionsJson, long secondsLeft) {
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

    /** What the roadmap cards show for one job. */
    public record Summary(String jobPrefix, int passMark, boolean weeklyDone,
            AttemptView lastPractice, AttemptView lastWeekly, AttemptView bestFinal, int practiceCount) {
    }
}
