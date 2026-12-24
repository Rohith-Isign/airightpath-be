package com.rightpath.dto.learning;

import java.time.LocalDateTime;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request and response shapes for Learn → Communication skills. */
public final class CommunicationDtos {

    private CommunicationDtos() {
    }

    /** One kind of exercise the candidate can start (e.g. Speaking · Introduce yourself · Beginner). */
    public record TaskTypeView(String key, String skill, List<String> levels, String title, String description) {
    }

    /** A skill's standing, from submitted attempts only. */
    public record SkillProgress(String skill, String title, int attempts, Integer averageScore, Integer bestScore,
            String cefr, List<Integer> trend) {
    }

    public record AttemptSummary(String id, String skill, String level, String taskType, String title, String status,
            Integer score, String cefr, LocalDateTime createdAt) {
    }

    /**
     * The Progress tab and the module's menus. {@code overall*} average the four
     * LSRW skills that have attempts; {@code focusSkill} is the weakest one.
     */
    public record CommunicationHome(Integer overallScore, String overallCefr, String focusSkill, String focusMessage,
            List<SkillProgress> skills, List<AttemptSummary> recent, List<TaskTypeView> catalog, int practiceDays,
            int todayCount, int dailyLimit) {
    }

    /**
     * An attempt as the candidate sees it. {@code task} never contains answers;
     * {@code result} is set once submitted (score, review, feedback, corrections).
     */
    public record AttemptView(String id, String skill, String level, String taskType, String title, String status,
            JsonNode task, JsonNode result, Integer score, String cefr, LocalDateTime createdAt,
            LocalDateTime submittedAt) {
    }

    public record StartRequest(@NotBlank @Size(max = 20) String skill, @NotBlank @Size(max = 20) String level,
            @NotBlank @Size(max = 40) String taskType) {
    }

    /**
     * Everything a submission can carry; each task reads only what it needs:
     * {@code answers} for questions (listening, reading, assessments, exam),
     * {@code text} for writing, {@code transcript} + {@code durationSeconds} for
     * speaking, {@code readingSeconds} for reading speed.
     */
    public record SubmitRequest(@Size(max = 60) List<@Min(-1) @Max(9) Integer> answers,
            @Size(max = 10_000) String text, @Size(max = 10_000) String transcript,
            @Min(0) @Max(3_600) Integer durationSeconds, @Min(0) @Max(7_200) Integer readingSeconds) {
    }
}
