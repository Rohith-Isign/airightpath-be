package com.rightpath.dto.learning;

import java.time.LocalDateTime;
import java.util.List;

/** The bell's learning alerts, and the admin's list of every learner. */
public final class LearningOverviewDtos {

    private LearningOverviewDtos() {
    }

    /**
     * One row of the candidate's bell.
     *
     * @param type  TEST (stays until it is taken), FEEDBACK, MENTOR or ACCESS (go away once seen)
     * @param at    when it happened
     * @param dueAt TEST only: the last date to start it, null when there is none
     */
    public record LearningAlert(String id, String type, String title, String detail, String jobPrefix,
            LocalDateTime at, LocalDateTime dueAt) {
    }

    /** {@code averageScore}: over the topic tests submitted for this skill, null when there are none. */
    public record LearnerSkill(String name, int topicsCompleted, int topicsTotal, Integer averageScore) {
    }

    /**
     * One candidate on one job. {@code jobPrefix} is empty for a candidate who has Learn but no roadmap yet.
     *
     * @param status       NOT_STARTED, ACTIVE, INACTIVE, STUCK or COMPLETED
     * @param stuckOn      STUCK only: the topic whose test keeps failing
     * @param waitingTests weekly and final coding tests assigned and still to be submitted
     * @param missedTests  weekly and final coding tests never opened before their last date
     */
    public record LearnerRow(String email, String name, String jobPrefix, String jobTitle, boolean learnOn,
            boolean hasPlan, int topicsTotal, int topicsCompleted, int percentComplete, Integer averageTestScore,
            Integer lastWeeklyScore, Integer bestFinalCodingScore, Integer bestFinalTestScore, int waitingTests,
            int missedTests, LocalDateTime lastActiveAt, String status, String stuckOn, List<LearnerSkill> skills) {
    }
}
