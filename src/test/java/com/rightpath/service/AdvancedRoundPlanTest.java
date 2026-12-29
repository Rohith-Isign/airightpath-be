package com.rightpath.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.rightpath.entity.VoiceConversationEntry;
import com.rightpath.enums.ConversationRole;

class AdvancedRoundPlanTest {

    private final InterviewLevelProgression plan = new InterviewLevelProgression();

    /** A coding task answered, so it no longer counts as owed. */
    private static void code(List<VoiceConversationEntry> history, String skill, String level) {
        history.add(VoiceConversationEntry.builder().role(ConversationRole.INTERVIEWER).skill(skill).level(level)
                .content("[CODING] Write a function.").build());
        history.add(VoiceConversationEntry.builder().role(ConversationRole.CANDIDATE).content("code").build());
    }

    private final List<String> required = List.of("Java", "SQL", "HTML");

    private static void ask(List<VoiceConversationEntry> history, String skill, String level) {
        history.add(VoiceConversationEntry.builder().role(ConversationRole.INTERVIEWER).skill(skill).level(level)
                .content("q").build());
        history.add(VoiceConversationEntry.builder().role(ConversationRole.CANDIDATE).content("a").build());
    }

    @Test
    void startsOnTheFirstSkillAtAdvanced() {
        var next = plan.expectedNextAdvanced(new ArrayList<>(), required, 30);
        assertEquals("Java", next.skill());
        assertEquals("ADVANCED", next.level());
    }

    @Test
    void staysOnOneSkillThenMovesAdvancedToExpertAndNeverGoesBack() {
        // 30 questions, reserve 6, 3 skills: 8 each, Advanced for the first 4, then Expert.
        List<VoiceConversationEntry> history = new ArrayList<>();
        code(history, "Java", "ADVANCED");
        for (int i = 0; i < 3; i++) ask(history, "Java", "ADVANCED");
        var next = plan.expectedNextAdvanced(history, required, 30);
        assertEquals("Java", next.skill());
        assertEquals("EXPERT", next.level());

        code(history, "Java", "EXPERT");
        for (int i = 0; i < 3; i++) ask(history, "Java", "EXPERT");
        next = plan.expectedNextAdvanced(history, required, 30);
        assertEquals("SQL", next.skill());
        assertEquals("ADVANCED", next.level());

        ask(history, "SQL", "ADVANCED");
        assertEquals("SQL", plan.expectedNextAdvanced(history, required, 30).skill());
    }

    @Test
    void finishedWhenEverySkillHasHadItsShare() {
        List<VoiceConversationEntry> history = new ArrayList<>();
        for (String skill : required) {
            code(history, skill, "ADVANCED");
            code(history, skill, "EXPERT");
            for (int i = 0; i < 3; i++) ask(history, skill, "ADVANCED");
            for (int i = 0; i < 3; i++) ask(history, skill, "EXPERT");
        }
        assertNull(plan.expectedNextAdvanced(history, required, 30));
    }

    @Test
    void aCodingSkillOwesAnAdvancedCodingTaskAtEachLevelButASoftSkillDoesNot() {
        List<VoiceConversationEntry> history = new ArrayList<>();
        ask(history, "Java", "ADVANCED");
        var next = plan.expectedNextAdvanced(history, required, 30);
        assertEquals("Java", next.skill());
        assertEquals("ADVANCED", next.level());
        assertEquals(true, next.coding());

        // Once the Advanced coding task is answered, the plan moves on until Expert has been asked.
        history.add(VoiceConversationEntry.builder().role(ConversationRole.INTERVIEWER).skill("Java")
                .level("ADVANCED").content("[CODING] Write a function that merges two sorted lists.").build());
        history.add(VoiceConversationEntry.builder().role(ConversationRole.CANDIDATE).content("code").build());
        assertEquals(false, plan.expectedNextAdvanced(history, required, 30).coding());

        var softOnly = new ArrayList<VoiceConversationEntry>();
        ask(softOnly, "Communication", "ADVANCED");
        assertEquals(false, plan.expectedNextAdvanced(softOnly, List.of("Communication"), 30).coding());
    }

    @Test
    void theRoundIsNotFinishedWhileASkillHasNotHadItsShare() {
        List<VoiceConversationEntry> history = new ArrayList<>();
        assertEquals(required, plan.unfinishedAdvanced(history, required, 30));
        for (String skill : required) {
            code(history, skill, "ADVANCED");
            code(history, skill, "EXPERT");
            for (int i = 0; i < 3; i++) ask(history, skill, "ADVANCED");
            for (int i = 0; i < 3; i++) ask(history, skill, "EXPERT");
        }
        assertEquals(List.of(), plan.unfinishedAdvanced(history, required, 30));
    }

    @Test
    void theHeavierSkillGetsProportionallyMoreQuestionsInBothRounds() {
        var weighted = new com.rightpath.util.WeightedSkills(List.of("Java", "SQL", "HTML"),
                java.util.Map.of("java", 60.0, "sql", 30.0, "html", 10.0));
        // 36 questions less the reserve of 6 leaves 30: 18, 9 and 3.
        assertEquals(18, plan.advancedQuestionsFor(weighted, 36, "Java"));
        assertEquals(9, plan.advancedQuestionsFor(weighted, 36, "SQL"));
        assertEquals(3, plan.advancedQuestionsFor(weighted, 36, "HTML"));
        // No weights: an even split, as before.
        assertEquals(10, plan.advancedQuestionsFor(List.of("Java", "SQL", "HTML"), 36, "Java"));

        // The plan keeps asking Java until it has had its larger share.
        List<VoiceConversationEntry> history = new ArrayList<>();
        code(history, "Java", "ADVANCED");
        code(history, "Java", "EXPERT");
        for (int i = 0; i < 12; i++) ask(history, "Java", i < 8 ? "ADVANCED" : "EXPERT");
        assertEquals("Java", plan.expectedNextAdvanced(history, weighted, 36).skill());
        for (int i = 0; i < 4; i++) ask(history, "Java", "EXPERT");
        assertEquals("SQL", plan.expectedNextAdvanced(history, weighted, 36).skill());
    }

    private static void rated(List<VoiceConversationEntry> history, String skill, String level, int score) {
        history.add(VoiceConversationEntry.builder().role(ConversationRole.INTERVIEWER).skill(skill).level(level)
                .content("q").build());
        history.add(VoiceConversationEntry.builder().role(ConversationRole.CANDIDATE).content("a")
                .answerScore(score).build());
    }

    @Test
    void aPassingSkillTheJobWeightsHeavilyIsAskedUpToItsShareNotJustItsTenLevelQuestions() {
        org.springframework.test.util.ReflectionTestUtils.setField(plan, "topLevel", "INTERMEDIATE");
        plan.setCodingSkills("cobol");
        var weighted = new com.rightpath.util.WeightedSkills(List.of("Java", "SQL", "HTML"),
                java.util.Map.of("java", 60.0, "sql", 30.0, "html", 10.0));

        List<VoiceConversationEntry> history = new ArrayList<>();
        for (int i = 0; i < 5; i++) rated(history, "Java", "BASIC", 8);
        for (int i = 0; i < 5; i++) rated(history, "Java", "INTERMEDIATE", 8);
        // Both levels passed after ten questions, but Java's share of 36 is 18: it is still owed questions.
        var next = plan.expectedNext(history, weighted, 36);
        assertEquals("Java", next.skill());
        assertEquals("INTERMEDIATE", next.level());
        assertEquals(List.of("Java", "SQL", "HTML"), plan.unfinished(history, weighted, 36));

        for (int i = 0; i < 8; i++) rated(history, "Java", "INTERMEDIATE", 8);
        assertEquals("SQL", plan.expectedNext(history, weighted, 36).skill());
        assertEquals("BASIC", plan.expectedNext(history, weighted, 36).level());

        // Without weights the same ten questions finish the skill, as before.
        List<VoiceConversationEntry> even = new ArrayList<>();
        for (int i = 0; i < 5; i++) rated(even, "Java", "BASIC", 8);
        for (int i = 0; i < 5; i++) rated(even, "Java", "INTERMEDIATE", 8);
        assertEquals("SQL", plan.expectedNext(even, List.of("Java", "SQL", "HTML"), 36).skill());
    }

    @Test
    void aFullInterviewSpendsItsQuestionsInProportionToTheWeights() {
        org.springframework.test.util.ReflectionTestUtils.setField(plan, "topLevel", "INTERMEDIATE");
        plan.setCodingSkills("cobol");
        var weighted = new com.rightpath.util.WeightedSkills(
                List.of("sql", "spring boot", "css", "html", "java script", "react", "java"),
                java.util.Map.of("sql", 50.0, "springboot", 12.0, "css", 10.0, "html", 10.0,
                        "javascript", 10.0, "react", 7.0, "java", 1.0));
        int max = 53;
        List<VoiceConversationEntry> history = new ArrayList<>();
        java.util.Map<String, Integer> asked = new java.util.LinkedHashMap<>();
        for (int i = 0; i < max; i++) {
            var next = plan.expectedNext(history, weighted, max);
            if (next == null || next.skill() == null) break;
            rated(history, next.skill(), next.level(), 7);
            asked.merge(next.skill(), 1, Integer::sum);
        }
        System.out.println("DISTRIBUTION " + asked);
        assertTrue(asked.get("sql") >= 20, "sql should take the largest share: " + asked);
        assertTrue(asked.get("sql") > asked.get("css"), asked.toString());
        assertTrue(asked.get("java") <= 4, asked.toString());
        assertTrue(asked.get("css") >= asked.get("react"), asked.toString());
    }

    private static void followUp(List<VoiceConversationEntry> history, String level) {
        history.add(VoiceConversationEntry.builder().role(ConversationRole.INTERVIEWER).level(level)
                .turnKind(com.rightpath.enums.TurnKind.FOLLOW_UP).content("and why?").build());
        history.add(VoiceConversationEntry.builder().role(ConversationRole.CANDIDATE).content("a").answerScore(7).build());
    }

    private static com.rightpath.util.WeightedSkills jobWeights() {
        return new com.rightpath.util.WeightedSkills(
                List.of("sql", "spring boot", "css", "html", "java script", "react", "java"),
                java.util.Map.of("sql", 50.0, "springboot", 12.0, "css", 10.0, "html", 10.0,
                        "javascript", 10.0, "react", 7.0, "java", 1.0));
    }

    @Test
    void l2WithFollowUpsStillSpendsTheLimitInProportionToTheWeightsAndReachesEverySkill() {
        org.springframework.test.util.ReflectionTestUtils.setField(plan, "topLevel", "INTERMEDIATE");
        plan.setCodingSkills("cobol");
        var weighted = jobWeights();
        int max = 53;
        List<VoiceConversationEntry> history = new ArrayList<>();
        java.util.Map<String, Integer> asked = new java.util.LinkedHashMap<>();
        int turns = 0;
        while (turns < max) {
            var next = plan.expectedNext(history, weighted, max);
            if (next == null || next.skill() == null) break;
            rated(history, next.skill(), next.level(), 7);
            asked.merge(next.skill(), 1, Integer::sum);
            turns++;
            if (turns % 4 == 0 && turns < max) { // every fourth question draws a follow-up, which spends the limit too
                followUp(history, next.level());
                asked.merge(next.skill(), 1, Integer::sum);
                turns++;
            }
        }
        System.out.println("L2 WITH FOLLOW-UPS " + asked);
        assertEquals(7, asked.size(), "every skill must be reached: " + asked);
        assertTrue(asked.get("sql") >= 18, asked.toString());
        assertTrue(asked.get("sql") > asked.get("spring boot") && asked.get("spring boot") >= asked.get("react"), asked.toString());
        assertTrue(asked.get("java") <= 4, asked.toString());
    }

    @Test
    void l3SpendsItsQuestionsInProportionToTheWeightsEvenWithFollowUps() {
        plan.setCodingSkills("cobol");
        var weighted = jobWeights();
        int max = 53;
        List<VoiceConversationEntry> history = new ArrayList<>();
        java.util.Map<String, Integer> asked = new java.util.LinkedHashMap<>();
        int turns = 0;
        while (turns < max) {
            var next = plan.expectedNextAdvanced(history, weighted, max);
            if (next == null) break;
            rated(history, next.skill(), next.level(), 7);
            asked.merge(next.skill(), 1, Integer::sum);
            turns++;
            if (turns % 4 == 0 && turns < max) {
                followUp(history, next.level());
                asked.merge(next.skill(), 1, Integer::sum);
                turns++;
            }
        }
        System.out.println("L3 " + asked);
        assertEquals(7, asked.size(), "every skill must be reached: " + asked);
        assertTrue(asked.get("sql") >= 18, asked.toString());
        assertTrue(asked.get("sql") > asked.get("css"), asked.toString());
        assertTrue(asked.get("java") <= 4, asked.toString());
    }

    @Test
    void aSkillTheCandidateFailsIsNotPaddedToItsShare() {
        org.springframework.test.util.ReflectionTestUtils.setField(plan, "topLevel", "INTERMEDIATE");
        plan.setCodingSkills("cobol");
        var weighted = new com.rightpath.util.WeightedSkills(List.of("Java", "SQL"),
                java.util.Map.of("java", 70.0, "sql", 30.0));
        List<VoiceConversationEntry> history = new ArrayList<>();
        for (int i = 0; i < 3; i++) rated(history, "Java", "BASIC", 2); // three misses stop the skill
        assertEquals("SQL", plan.expectedNext(history, weighted, 36).skill());
    }
}
