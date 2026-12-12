package com.rightpath.service;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.entity.CandidateInterviewSchedule;
import com.rightpath.enums.AttemptStatus;
import com.rightpath.enums.InterviewRound;
import com.rightpath.repository.CandidateInterviewScheduleRepository;

/**
 * What the round before this one found out about the candidate, written as a briefing for the interviewer.
 *
 * <p>L3 is the continuation of L2, not a fresh start: the candidate has already been through the basics, so L3 must
 * not repeat them and must go straight to the depth L2 did not reach. The L2 evaluation already holds everything
 * needed (verdict, strengths, gaps, skill levels); this reads it back and states it, so the L3 interviewer opens
 * knowing who it is talking to.</p>
 */
@Service
public class PriorRoundProfileService {

    private static final Logger log = LoggerFactory.getLogger(PriorRoundProfileService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_ITEMS = 6;

    private final CandidateInterviewScheduleRepository scheduleRepository;
    private final com.rightpath.repository.VoiceConversationEntryRepository entryRepository;

    public PriorRoundProfileService(CandidateInterviewScheduleRepository scheduleRepository,
            com.rightpath.repository.VoiceConversationEntryRepository entryRepository) {
        this.scheduleRepository = scheduleRepository;
        this.entryRepository = entryRepository;
    }

    /** Every completed L2 attempt for this candidate/job, even when evaluation is missing. */
    public List<com.rightpath.entity.VoiceConversationEntry> earlierQuestions(CandidateInterviewSchedule schedule) {
        if (schedule.getEffectiveRound() != InterviewRound.L3_ADVANCED_TECHNICAL || schedule.getEmail() == null) {
            return List.of();
        }
        List<com.rightpath.entity.VoiceConversationEntry> questions = new ArrayList<>();
        for (CandidateInterviewSchedule prior : scheduleRepository
                .findByJobPrefixAndEmailIgnoreCaseOrderByAssignedAtDesc(schedule.getJobPrefix(), schedule.getEmail())) {
            if (!java.util.Objects.equals(prior.getId(), schedule.getId()) && !prior.isDeleted()
                    && prior.getEffectiveRound() == InterviewRound.L2_TECHNICAL
                    && prior.getAttemptStatus() == AttemptStatus.COMPLETED) {
                entryRepository.findByInterviewScheduleIdOrderByTimestampAsc(prior.getId()).stream()
                        .filter(e -> e.getRole() == com.rightpath.enums.ConversationRole.INTERVIEWER)
                        .filter(e -> e.getContent() != null && !e.getContent().isBlank())
                        .forEach(questions::add);
            }
        }
        return questions;
    }

    /**
     * The briefing for a schedule, or null when its round has no earlier round or the candidate has no finished,
     * evaluated one (an admin may book L3 directly; the interview then runs on the job description alone).
     */
    public String briefingFor(CandidateInterviewSchedule schedule) {
        InterviewRound previous = schedule.getEffectiveRound().previous();
        if (previous == null || schedule.getEmail() == null) {
            return null;
        }
        try {
            CandidateInterviewSchedule prior = scheduleRepository
                    .findByJobPrefixAndEmailIgnoreCaseOrderByAssignedAtDesc(schedule.getJobPrefix(), schedule.getEmail())
                    .stream()
                    .filter(s -> !s.getId().equals(schedule.getId()))
                    .filter(s -> s.getEffectiveRound() == previous)
                    .filter(s -> s.getAttemptStatus() == AttemptStatus.COMPLETED)
                    .filter(s -> s.getEvaluationJson() != null && !s.getEvaluationJson().isBlank())
                    .findFirst()
                    .orElse(null);
            return prior == null ? null : describe(previous, prior.getEvaluationJson());
        } catch (Exception e) {
            // A missing briefing must never stop an interview starting.
            log.warn("Could not build the {} profile for schedule {}", previous, schedule.getId(), e);
            return null;
        }
    }

    /** Visible for tests. */
    static String describe(InterviewRound previous, String evaluationJson) throws java.io.IOException {
        JsonNode root = MAPPER.readTree(evaluationJson);
        StringBuilder sb = new StringBuilder();
        sb.append("EARLIER ROUND PROFILE (this candidate has already completed ").append(previous.getDisplayName())
                .append("; this is what it found. It is background for you only: never read it out, quote scores, or ")
                .append("tell the candidate what it said.)\n");
        if (root.hasNonNull("overallScore")) {
            sb.append("- Overall score: ").append(Math.round(root.get("overallScore").asDouble() * 10.0) / 10.0)
                    .append(" out of 10\n");
        }
        text(sb, "Verdict", root.get("verdict"));
        text(sb, "Seniority shown", root.get("observedSeniority"));
        text(sb, "Summary", root.get("summary"));
        list(sb, "Strengths", root.get("strengths"));
        list(sb, "Depth gaps (answered, but too shallow)", root.get("depthGaps"));
        list(sb, "Areas to improve", root.get("areasForImprovement"));
        list(sb, "Never reached", root.get("notCovered"));
        JsonNode skills = root.get("skillScores");
        if (skills != null && skills.isArray() && !skills.isEmpty()) {
            List<String> rows = new ArrayList<>();
            for (JsonNode skill : skills) {
                String name = skill.path("skill").asText("");
                if (name.isBlank()) {
                    continue;
                }
                String level = skill.path("highestLevel").asText("");
                rows.add(name + (level.isBlank() || "NONE".equals(level) ? "" : " (up to " + level + ")"));
            }
            if (!rows.isEmpty()) {
                sb.append("- Skills covered and level reached: ").append(String.join("; ", rows)).append('\n');
            }
        }
        return sb.toString().strip();
    }

    private static void text(StringBuilder sb, String label, JsonNode node) {
        if (node != null && node.isTextual() && !node.asText().isBlank()) {
            sb.append("- ").append(label).append(": ").append(node.asText().strip()).append('\n');
        }
    }

    private static void list(StringBuilder sb, String label, JsonNode node) {
        if (node == null || !node.isArray() || node.isEmpty()) {
            return;
        }
        List<String> items = new ArrayList<>();
        for (JsonNode item : node) {
            if (item.isTextual() && !item.asText().isBlank() && items.size() < MAX_ITEMS) {
                items.add(item.asText().strip());
            }
        }
        if (!items.isEmpty()) {
            sb.append("- ").append(label).append(": ").append(String.join("; ", items)).append('\n');
        }
    }
}
