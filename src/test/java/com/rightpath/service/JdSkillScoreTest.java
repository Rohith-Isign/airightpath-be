package com.rightpath.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.rightpath.dto.voice.VoiceEvaluationResult;

/** A technical interview is scored against the job's skills: one never asked about counts nothing. */
class JdSkillScoreTest {

    private static final List<String> JOB = List.of("java", "sql", "react", "html");

    private static VoiceEvaluationResult graded(Map<String, Double> averages) {
        VoiceEvaluationResult result = VoiceEvaluationResult.builder().overallScore(8.2).recommendation("HIRE").build();
        assertTrue(InterviewEvaluationService.applyJdSkillScores(result, JOB, averages, Map.of(), 60));
        return result;
    }

    @Test
    void aSkillNeverAskedCountsNothingAndIsNamed() {
        VoiceEvaluationResult result = graded(Map.of("java", 8.0, "sql", 6.0, "html", 6.0));

        assertEquals(50.0, result.getScopeScore());
        assertEquals(5.0, result.getOverallScore());
        assertFalse(result.getMeetsPassMark());
        assertEquals(List.of("react"), result.getMissingCoreSkills());
        assertEquals("LEAN_NO_HIRE", result.getRecommendation());
        assertTrue(result.getResultReason().contains("Not covered: react"));
    }

    @Test
    void everySkillShownAboveThePassMarkIsSuitable() {
        VoiceEvaluationResult result = graded(Map.of("java", 8.0, "sql", 8.0, "react", 7.0, "html", 9.0));

        assertEquals(80.0, result.getScopeScore());
        assertTrue(result.getMeetsPassMark());
        assertEquals("HIRE", result.getRecommendation());
    }

    @Test
    void anInterviewWithNoSkillRecordedIsLeftAsItWas() {
        VoiceEvaluationResult result = VoiceEvaluationResult.builder().overallScore(7).build();

        assertFalse(InterviewEvaluationService.applyJdSkillScores(result, JOB, Map.of(), Map.of(), 60));
        assertEquals(7.0, result.getOverallScore());
    }

    @Test
    void aStoredResultReadsBackWithEverythingWorkedOutForIt() throws Exception {
        VoiceEvaluationResult result = graded(Map.of("java", 8.0));
        result.setSpeechAnalysis(VoiceEvaluationResult.SpeechAnalysis.builder().build());
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();

        VoiceEvaluationResult read = mapper.readValue(mapper.writeValueAsString(result), VoiceEvaluationResult.class);

        assertEquals("JD_SKILLS", read.getScoreBasis());
        assertEquals(result.getScopeScore(), read.getScopeScore());
        assertEquals(result.getCoverage(), read.getCoverage());
        assertEquals(result.getResultReason(), read.getResultReason());
        assertEquals(result.getMeetsPassMark(), read.getMeetsPassMark());
    }
    @Test
    void higherPrioritySkillChangesSuitability() {
        var result = VoiceEvaluationResult.builder().recommendation("HIRE").build();
        InterviewEvaluationService.applyJdSkillScores(result, List.of("java", "sql"),
                Map.of("java", 8.0, "sql", 2.0), Map.of(), 60, Map.of("java", 80.0, "sql", 20.0));
        assertEquals(68.0, result.getScopeScore());
        assertTrue(result.getMeetsPassMark());
        InterviewEvaluationService.applyJdSkillScores(result, List.of("java", "sql"),
                Map.of("java", 8.0, "sql", 2.0), Map.of(), 60, Map.of("java", 20.0, "sql", 80.0));
        assertEquals(32.0, result.getScopeScore());
        assertFalse(result.getMeetsPassMark());
    }

    @Test
    void untestedHighPrioritySkillRetainsItsWeight() {
        var result = VoiceEvaluationResult.builder().recommendation("HIRE").build();
        InterviewEvaluationService.applyJdSkillScores(result, List.of("java", "sql"),
                Map.of("sql", 10.0), Map.of(), 60, Map.of("java", 80.0, "sql", 20.0));
        assertEquals(20.0, result.getScopeScore());
        assertEquals(0.2, result.getCoverage());
        assertFalse(result.getMeetsPassMark());
    }

    @Test
    void managerialWeightsOverrideScopeAndKeepMissingAreas() {
        var result = VoiceEvaluationResult.builder().scopeScore(95.0).categoryScores(List.of(
                VoiceEvaluationResult.CategoryScore.builder().category("Leadership").score(8)
                        .questionNumbers(List.of(1)).build())).build();
        InterviewEvaluationService.applyWeightedCategoryFit(result, List.of(
                com.rightpath.entity.EvaluationCategory.builder().categoryName("Leadership").weight(80).build(),
                com.rightpath.entity.EvaluationCategory.builder().categoryName("Communication").weight(20).build()));
        assertEquals(64.0, result.getScopeScore());
        assertEquals(0.8, result.getCoverage());
        assertEquals(2, result.getCategoryScores().size());
    }
    @Test
    void zeroWeightSkillDoesNotChangeFitOrFailTheCandidate() {
        var result = VoiceEvaluationResult.builder().recommendation("HIRE").build();
        InterviewEvaluationService.applyJdSkillScores(result, List.of("java", "sql"),
                Map.of("java", 8.0), Map.of(), 60, Map.of("java", 100.0, "sql", 0.0));
        assertEquals(80.0, result.getScopeScore());
        assertEquals(1.0, result.getCoverage());
        assertTrue(result.getMeetsPassMark());
        assertTrue(result.getMissingCoreSkills().isEmpty());
    }
}