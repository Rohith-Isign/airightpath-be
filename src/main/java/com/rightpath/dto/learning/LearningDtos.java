package com.rightpath.dto.learning;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.rightpath.enums.LearningTier;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request and response shapes for the learning platform (/api/learning).
 *
 * <p>Kept in one file because they are one contract: the frontend mirrors this
 * file in {@code src/types/learning.types.ts}, and a change here is a change
 * there. Scores are 0-100 throughout; interview skill scores, which are 0-10,
 * are converted on the way in.</p>
 */
public final class LearningDtos {

    private LearningDtos() {
    }

    // ── Entitlement ───────────────────────────────────────────────────────

    /** Which of L1-L4 the candidate may see. */
    public record ResultVisibility(boolean l1, boolean l2, boolean l3, boolean l4) {
    }

    /**
     * What one candidate has been given.
     *
     * @param tier    a summary for older screens: FREE when no plan is on, otherwise
     *                the highest plan that is on. Access is decided by the three
     *                switches, never by this.
     * @param results the candidate's default result visibility (a job may override it)
     */
    public record EntitlementView(
            String candidateEmail,
            LearningTier tier,
            boolean learnEnabled,
            boolean growEnabled,
            boolean careerEnabled,
            LocalDateTime expiresAt,
            boolean expired,
            String adminNote,
            String updatedBy,
            LocalDateTime updatedAt,
            ResultVisibility results) {
    }

    /** A per-job override of result visibility. A null level follows the candidate's default. */
    public record JobResultVisibility(@NotBlank String jobPrefix, String jobTitle, Boolean l1, Boolean l2, Boolean l3,
            Boolean l4) {
    }

    public record JobOption(String jobPrefix, String jobTitle) {
    }

    /** The Manage Access drawer: everything set for the candidate, and the jobs they have results for. */
    public record CandidateAccessView(
            EntitlementView access,
            List<JobResultVisibility> jobOverrides,
            List<JobOption> jobs) {
    }

    /** Saves the whole drawer at once; {@code jobOverrides} replaces the candidate's existing overrides. */
    public record CandidateAccessUpdate(
            @NotNull Boolean learnEnabled,
            @NotNull Boolean growEnabled,
            @NotNull Boolean careerEnabled,
            LocalDateTime expiresAt,
            @Size(max = 2000) String adminNote,
            @NotNull ResultVisibility results,
            List<@jakarta.validation.Valid JobResultVisibility> jobOverrides) {
    }

    /** "Preview as candidate" with the drawer's unsaved settings. */
    public record AccessPreviewRequest(
            @NotNull ResultVisibility results,
            List<JobResultVisibility> jobOverrides,
            @NotBlank String jobPrefix) {
    }

    /** Bulk read request for a specific job and list of candidate emails. */
    public record JobAccessLookupRequest(
            @NotBlank String jobPrefix,
            List<@NotBlank String> candidateEmails) {
    }

    /** Effective per-job result visibility and plan flags for one candidate row. */
    public record CandidateJobAccessRow(
            String candidateEmail,
            boolean learnEnabled,
            boolean growEnabled,
            boolean careerEnabled,
            boolean showL1,
            boolean showL2,
            boolean showL3,
            boolean showL4,
            String updatedBy,
            LocalDateTime updatedAt) {
    }

    /**
     * Bulk update for a specific job and selected candidates.
     * Null fields are left unchanged so admins can update only selected levels or plans.
     */
    public record BulkAccessRequest(
            @NotBlank String jobPrefix,
            @jakarta.validation.constraints.NotEmpty List<@NotBlank String> candidateEmails,
            Boolean showL1,
            Boolean showL2,
            Boolean showL3,
            Boolean showL4,
            Boolean learnEnabled,
            Boolean growEnabled,
            Boolean careerEnabled) {
    }

    public record BulkAccessResponse(
            String jobPrefix,
            int updatedCount,
            int skippedCount,
            List<CandidateJobAccessRow> rows) {
    }

    public record AccessPreview(
            String jobPrefix,
            String jobTitle,
            List<String> visibleLevels,
            List<String> hiddenLevels,
            /** Only the results the candidate would see. */
            List<EvidenceSource> visibleResults,
            List<String> strengths,
            List<String> weaknesses,
            List<String> skillGaps) {
    }

    // ── Skill gaps (evidence) ─────────────────────────────────────────────

    /**
     * One place the candidate fell short, with the evidence for it.
     *
     * @param status       WEAK (scored under 50), PARTIAL (50-69), or NOT_ASSESSED
     *                     (the job needs it but no answer was ever scored on it —
     *                     kept apart so a gap in coverage is never shown as a low mark)
     * @param currentScore 0-100, null when NOT_ASSESSED
     */
    public record SkillGap(
            String id,
            String skillName,
            Integer currentScore,
            int targetScore,
            String priority,
            String status,
            String sourceStage,
            List<String> evidence,
            List<Integer> questionNumbers,
            String recommendedAction) {
    }

    public record SkillStrength(String skillName, int score, String sourceStage, String evidence) {
    }

    /** A result the gap report was built from. */
    public record EvidenceSource(
            String stage,
            String label,
            LocalDateTime completedAt,
            Integer overallScore,
            int unansweredCount,
            List<String> unansweredTopics,
            boolean needsHumanReview,
            boolean humanReviewed) {
    }

    /**
     * One skill's score in one released round, so the roadmap can show how a skill
     * read in each round and whether it is rising or falling. Every assessed score
     * is listed, including rounds whose reading a newer result has since superseded
     * in {@link SkillGap}.
     */
    public record SkillRoundScore(String skillName, String stage, int score) {
    }

    public record SkillGapReport(
            String jobPrefix,
            String jobTitle,
            LocalDateTime evidenceAsOf,
            List<SkillGap> gaps,
            List<SkillStrength> strengths,
            List<EvidenceSource> sources,
            // Levels released to the candidate for this job (L1..L4), in order; the page shows only these.
            List<String> visibleLevels,
            // Every assessed (skill, round, score), newest round first; the roadmap pivots it per skill.
            List<SkillRoundScore> roundScores,
            String disclaimer,
            // Exact skills configured by admin on the Job Post (JobPost.keySkills), never parsed from job description.
            List<String> requiredSkills) {
    }

    /** A job the candidate has results for, so has something to learn from. */
    public record LearningJob(
            String jobPrefix,
            String jobTitle,
            LocalDateTime evidenceAsOf,
            boolean hasPlan,
            boolean planOutdated) {
    }

    /** Every active job created by an admin, with safe status flags for the candidate Job ID dropdown. */
    public record LearningJobCatalogItem(
            String jobPrefix,
            String jobTitle,
            List<String> keySkills,
            boolean attempted,
            boolean resultsReleased,
            boolean hasPlan) {
    }

    // ── Plan, topics, lessons ─────────────────────────────────────────────

    public record TopicView(
            String id,
            int position,
            String title,
            String skillName,
            String priority,
            int estimatedMinutes,
            List<String> objectives,
            String conceptSummary,
            String evidence,
            Integer baselineScore,
            String status,
            boolean lessonReady,
            /** Best score on this topic's test, 0-100; null until one is submitted. */
            Integer testScore,
            /** Latest re-test score on the completed topic; null until one is submitted. */
            Integer retestScore,
            /** FOUNDATION, INTERMEDIATE or ADVANCED; null on topics from older plans. */
            String programStage) {
    }

    public record ProgressView(
            int topicsTotal,
            int topicsCompleted,
            int topicsInProgress,
            int percentComplete) {
    }

    public record PlanView(
            Long id,
            String jobPrefix,
            String jobTitle,
            LocalDateTime generatedAt,
            LocalDateTime evidenceAsOf,
            boolean outdated,
            List<SkillGap> skillGaps,
            List<TopicView> topics,
            ProgressView progress) {
    }

    public record GeneratePlanRequest(@NotBlank String jobPrefix, Boolean regenerate) {
    }

    public record TopicStatusRequest(@NotBlank String status) {
    }

    public record CodeExample(String language, String snippet, String explanation) {
    }

    public record LessonSection(String heading, String body, CodeExample example, String tip) {
    }

    public record Exercise(String prompt, String hint, String solution) {
    }

    /** A W3Schools-style lesson page: short sections, each with an example. */
    public record LessonView(
            String topicId,
            String title,
            String skillName,
            String introduction,
            List<LessonSection> sections,
            List<String> keyPoints,
            List<String> commonMistakes,
            /** Where this is used at work; empty on lessons written before this was asked for. */
            List<String> useCases,
            List<Exercise> exercises,
            String previousTopicId,
            String nextTopicId) {
    }

    // ── Tutor chat, notes, practice ───────────────────────────────────────

    public record ChatMessageView(String id, String topicId, String role, String content, LocalDateTime createdAt) {
    }

    public record ChatRequest(@NotBlank String topicId, @NotBlank @Size(max = 2000) String message) {
    }

    public record NoteView(String topicId, String topicTitle, String content, LocalDateTime updatedAt) {
    }

    public record NoteRequest(@Size(max = 20000) String content) {
    }

    /** Before it is answered, {@code correctOptionIndex} and {@code explanation} are null. */
    public record PracticeQuestionView(
            String id,
            String topicId,
            String prompt,
            List<String> options,
            String difficulty,
            Integer selectedIndex,
            Boolean correct,
            Integer correctOptionIndex,
            String explanation) {
    }

    public record PracticeSubmitRequest(@NotBlank String questionId, @NotNull @Min(0) @Max(9) Integer selectedOptionIndex) {
    }

    public record PracticeResult(String questionId, boolean correct, int correctOptionIndex, String explanation) {
    }

    /** The corner learning assistant: grounded in one job's results and plan, not a single topic. */
    public record AssistantChatRequest(@NotBlank String jobPrefix, @NotBlank @Size(max = 2000) String message) {
    }

    // ── Topic tests, re-tests and the final plan test ─────────────────────

    /**
     * One test question. Before the test is submitted, {@code correctOptionIndex},
     * {@code explanation} and {@code correct} are null: the answers never reach
     * the browser while the test is open.
     */
    public record TestQuestionView(
            String id,
            String topicId,
            String topicTitle,
            String prompt,
            List<String> options,
            String difficulty,
            Integer selectedOptionIndex,
            Integer correctOptionIndex,
            Boolean correct,
            String explanation) {
    }

    /** How a test went on one topic; a final test has one of these per topic. */
    public record TopicTestScore(String topicId, String topicTitle, int correct, int total, int score, boolean passed) {
    }

    public record TopicTestView(
            String id,
            /** TOPIC, RETEST or FINAL. */
            String kind,
            String jobPrefix,
            /** Null on a FINAL test. */
            String topicId,
            String title,
            /** GENERATED (open) or SUBMITTED. */
            String status,
            int passMark,
            List<TestQuestionView> questions,
            Integer score,
            Integer correctCount,
            int totalQuestions,
            Boolean passed,
            /** For a re-test: the topic test score it is compared with. Null otherwise. */
            Integer previousScore,
            List<TopicTestScore> topicScores,
            LocalDateTime createdAt,
            LocalDateTime submittedAt,
            /** FINAL only: the coding part, solved in the practice editor against hidden tests. */
            List<FinalCodingView> coding,
            /** FINAL only: coding problems that must be solved to pass. */
            int codingToPass) {
    }

    /** One coding problem of a final test; {@code status} is NOT_STARTED, ATTEMPTED or SOLVED. */
    public record FinalCodingView(String itemId, String title, String skill, String subjectTitle, String difficulty,
            String status) {
    }

    /** {@code kind} is TOPIC or RETEST. */
    public record TopicTestStartRequest(@NotBlank String kind) {
    }

    public record FinalTestStartRequest(@NotBlank String jobPrefix) {
    }

    /** Unanswered questions may be left out of {@code answers}; they are marked wrong. */
    /** {@code warnings} and {@code endReason}: from the proctored final test; null on other tests. */
    public record TestSubmitRequest(@NotBlank String testId, @NotNull Map<String, Integer> answers,
            @Min(0) Integer warnings, @Size(max = 300) String endReason) {
    }

    // ── Dashboard ─────────────────────────────────────────────────────────

    public record DashboardView(
            EntitlementView access,
            List<LearningJob> jobs,
            // Jobs the candidate has scored results for that are not released to them yet.
            // A count only: which levels, and what they scored, stays withheld.
            int jobsAwaitingRelease,
            int topicsTotal,
            int topicsCompleted,
            int topicsInProgress,
            int practiceAnswered,
            int practiceCorrect,
            int notesCount,
            int professorSessions,
            Integer averageMastery,
            ReassessmentAttemptView latestReassessment,
            List<NoteView> recentNotes) {
    }

    // ── Grow: AI Professor ────────────────────────────────────────────────

    public record ProfessorTurn(
            String id,
            String role,
            String content,
            LocalDateTime createdAt,
            String understandingLevel,
            String coachingTip) {
    }

    public record ProfessorSessionView(
            String sessionId,
            String topicId,
            String topicTitle,
            String skillName,
            String status,
            List<ProfessorTurn> turns,
            Integer masteryScore,
            String summary,
            LocalDateTime startedAt,
            LocalDateTime endedAt) {
    }

    public record GrowStartRequest(
            @NotBlank String topicId,
            @Size(max = 40) String language,
            @Size(max = 20) String difficulty) {
    }

    public record GrowRespondRequest(
            @NotBlank String sessionId,
            @NotBlank @Size(max = 4000) String answerText,
            @Size(max = 40) String language,
            @Size(max = 20) String difficulty) {
    }

    public record GrowEndRequest(@NotBlank String sessionId) {
    }

    public record SpeakTurn(String role, String content) {
    }

    public record SpeakTranscribeChunkResponse(boolean empty, String transcript) {
    }

    public record SpeakProfessorRequest(
            @NotBlank @Size(max = 4000) String question,
            List<SpeakTurn> history,
            @Size(max = 40) String language) {
    }

    public record SpeakProfessorResponse(
            boolean empty,
            String transcript,
            String replyText,
            String audioBase64) {
    }

    public record GrowTtsRequest(@NotBlank @Size(max = 4000) String text) {
    }

    public record GrowTtsResponse(String audioBase64) {
    }

    public record GrowTaskItem(
            @NotBlank @Size(max = 80) String id,
            @NotBlank @Size(max = 500) String text,
            boolean done) {
    }

    public record GrowTrackerView(
            String topicId,
            Long planId,
            List<Integer> checkedObjectives,
            List<Integer> completedSteps,
            List<GrowTaskItem> personalTasks,
            boolean allTasksDone,
            boolean sessionPaused,
            LocalDateTime updatedAt) {
    }

    public record GrowTrackerUpdateRequest(
            List<Integer> checkedObjectives,
            List<Integer> completedSteps,
            List<@Valid GrowTaskItem> personalTasks,
            Boolean allTasksDone,
            Boolean sessionPaused) {
    }

    public record GrammarProgressView(
            int points,
            int streak,
            List<String> readTopicIds,
            List<String> masteredTopicIds,
            Map<String, Integer> bestScoreByTopic,
            LocalDateTime updatedAt) {
    }

    public record GrammarProgressUpdateRequest(
            @Min(0) Integer points,
            @Min(0) Integer streak,
            List<String> readTopicIds,
            List<String> masteredTopicIds,
            Map<String, Integer> bestScoreByTopic) {
    }

    public record GrowVoiceLogEntry(
            @NotBlank @Size(max = 80) String id,
            @NotBlank @Size(max = 20) String role,
            @NotBlank @Size(max = 8000) String content,
            @Size(max = 40) String createdAt) {
    }

    public record GrowVoiceLogView(
            String scopeKey,
            List<GrowVoiceLogEntry> messages,
            LocalDateTime updatedAt) {
    }

    public record GrowVoiceLogUpdateRequest(
            @NotNull List<@Valid GrowVoiceLogEntry> messages) {
    }

    // ── Career: readiness, reassessment, support ──────────────────────────

    public record SkillProgress(String skillName, Integer baselineScore, Integer currentScore, Integer delta) {
    }

    public record CareerRolePath(
            String id,
            String roleTitle,
            int readinessPercentage,
            List<String> matchingSkills,
            List<String> missingSkills,
            String recommendedAction,
            boolean internalMatch) {
    }

    public record ReassessmentAttemptView(
            String id,
            String jobPrefix,
            LocalDateTime submittedAt,
            Integer baselineScore,
            Integer score,
            Integer delta,
            List<SkillProgress> skills,
            String summary) {
    }

    public record ReadinessView(
            String jobPrefix,
            String jobTitle,
            Integer baselineScore,
            Integer currentReadinessScore,
            Integer deltaScore,
            LearningTier tier,
            List<SkillProgress> skills,
            List<CareerRolePath> recommendedRoles,
            List<ReassessmentAttemptView> reassessmentHistory,
            String disclaimer) {
    }

    public record ReassessmentQuestion(
            String id,
            String skillName,
            String prompt,
            List<String> options,
            String difficulty) {
    }

    public record ReassessmentGenerated(String attemptId, String jobPrefix, List<ReassessmentQuestion> questions) {
    }

    public record ReassessmentGenerateRequest(@NotBlank String jobPrefix) {
    }

    public record ReassessmentSubmitRequest(@NotBlank String attemptId, @NotNull Map<String, Integer> answers) {
    }

    public record SupportRequestView(
            Long id,
            String candidateEmail,
            String jobPrefix,
            String category,
            String message,
            String status,
            String assignedTo,
            String followUp,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            LocalDateTime resolvedAt) {
    }

    public record SupportRequestCreate(
            @NotBlank String category,
            @NotBlank @Size(max = 4000) String message,
            String jobPrefix) {
    }

    public record SupportRequestUpdate(String status, String assignedTo, @Size(max = 4000) String followUp) {
    }

    // ── Admin: candidate learning progress & daily assessment tracking ────

    public record AdminSkillProgress(
            String skillName,
            Integer baselineScore,
            int topicsTotal,
            int topicsCompleted,
            int topicsInProgress,
            int percentComplete,
            Integer avgTestScore,
            Integer latestRetestScore,
            String status) {
    }

    public record AdminDailyActivity(
            LocalDate date,
            int topicsStarted,
            int topicsCompleted,
            int testsTaken,
            int testsPassed,
            Integer avgTestScore,
            int practiceAttempted,
            int practiceSolved) {
    }

    public record AdminTestAttempt(
            String testId,
            String kind,
            String topicTitle,
            String skillName,
            Integer score,
            Integer correctCount,
            int totalQuestions,
            Boolean passed,
            LocalDateTime submittedAt) {
    }

    public record AdminTopicProgress(
            String topicId,
            String skillName,
            String stage,
            String title,
            String status,
            Integer baselineScore,
            Integer bestTestScore,
            Integer latestRetestScore,
            int attemptsCount,
            LocalDateTime startedAt,
            LocalDateTime completedAt) {
    }

    public record AdminCandidateLearningSummary(
            String candidateEmail,
            String jobPrefix,
            String jobTitle,
            boolean hasPlan,
            LocalDateTime generatedAt,
            int topicsTotal,
            int topicsCompleted,
            int topicsInProgress,
            int percentComplete,
            int testsTaken,
            int testsPassed,
            Integer avgTestScore,
            int practiceAnswered,
            int practiceCorrect,
            int currentStreakDays,
            List<String> requiredSkills,
            List<AdminSkillProgress> skills,
            List<AdminTopicProgress> topics,
            List<AdminDailyActivity> dailyActivity,
            List<AdminTestAttempt> recentTests) {
    }

    // ── Daily and Weekly Learning Updates ──────────────────────────────────

    public record LearningUpdateRequest(
            @NotBlank @Size(max = 16) String cadence,
            @Size(max = 64) String jobPrefix,
            LocalDate periodDate,
            @NotBlank @Size(max = 4000) String topicsCovered,
            @Size(max = 4000) String challenges,
            @NotBlank @Size(max = 4000) String nextSteps,
            Double hoursSpent,
            Integer confidenceLevel) {
    }

    public record LearningUpdateReviewRequest(
            @NotBlank @Size(max = 2000) String reviewerNote) {
    }

    public record LearningUpdateView(
            String id,
            String candidateEmail,
            String jobPrefix,
            String cadence,
            LocalDate periodDate,
            String topicsCovered,
            String challenges,
            String nextSteps,
            Double hoursSpent,
            Integer confidenceLevel,
            String reviewerNote,
            String reviewedBy,
            LocalDateTime reviewedAt,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }
}
