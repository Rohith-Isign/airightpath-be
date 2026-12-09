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
}
