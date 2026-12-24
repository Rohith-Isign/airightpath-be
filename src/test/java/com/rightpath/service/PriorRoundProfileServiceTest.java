package com.rightpath.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.rightpath.enums.InterviewRound;

class PriorRoundProfileServiceTest {

    @Test
    void theL2EvaluationIsWrittenAsABriefingForL3() throws Exception {
        String json = """
                {"overallScore": 7.46, "verdict": "Solid junior Java developer.",
                 "strengths": ["Collections", "SQL joins"], "depthGaps": ["Concurrency"],
                 "notCovered": ["Docker"],
                 "skillScores": [{"skill": "Java", "highestLevel": "INTERMEDIATE"}, {"skill": "SQL", "highestLevel": "NONE"}]}
                """;

        String briefing = PriorRoundProfileService.describe(InterviewRound.L2_TECHNICAL, json);

        assertTrue(briefing.contains("L2 — Technical"));
        assertTrue(briefing.contains("Solid junior Java developer."));
        assertTrue(briefing.contains("Concurrency"));
        assertTrue(briefing.contains("Java (up to INTERMEDIATE)"));
        assertFalse(briefing.contains("SQL (up to"), "a level of NONE is not a level reached");
        assertTrue(briefing.contains("never read it out"));
    }

    @Test
    void l3GetsActualL2QuestionsEvenWithoutAnEvaluation() {
        var schedules = org.mockito.Mockito.mock(com.rightpath.repository.CandidateInterviewScheduleRepository.class);
        var entries = org.mockito.Mockito.mock(com.rightpath.repository.VoiceConversationEntryRepository.class);
        var service = new PriorRoundProfileService(schedules, entries);
        var l3 = new com.rightpath.entity.CandidateInterviewSchedule();
        l3.setId(3L);
        l3.setJobPrefix("JAVA");
        l3.setEmail("candidate@example.com");
        l3.setRound(InterviewRound.L3_ADVANCED_TECHNICAL);
        var l2 = new com.rightpath.entity.CandidateInterviewSchedule();
        l2.setId(2L);
        l2.setRound(InterviewRound.L2_TECHNICAL);
        l2.setAttemptStatus(com.rightpath.enums.AttemptStatus.COMPLETED);
        var question = new com.rightpath.entity.VoiceConversationEntry();
        question.setRole(com.rightpath.enums.ConversationRole.INTERVIEWER);
        question.setContent("Explain how a database index speeds up a query?");
        org.mockito.Mockito.when(schedules.findByJobPrefixAndEmailIgnoreCaseOrderByAssignedAtDesc(
                "JAVA", "candidate@example.com")).thenReturn(java.util.List.of(l2, l3));
        org.mockito.Mockito.when(entries.findByInterviewScheduleIdOrderByTimestampAsc(2L))
                .thenReturn(java.util.List.of(question));
        assertTrue(service.earlierQuestions(l3).contains(question));
        assertTrue(InterviewContextService.repeatedQuestion(service.earlierQuestions(l3),
                question.getContent()) != null);
        l3.setRound(InterviewRound.L4_MANAGERIAL);
        assertTrue(service.earlierQuestions(l3).isEmpty());
    }
}
