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
}
