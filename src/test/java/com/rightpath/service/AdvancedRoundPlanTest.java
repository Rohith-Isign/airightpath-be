package com.rightpath.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.rightpath.entity.VoiceConversationEntry;
import com.rightpath.enums.ConversationRole;

class AdvancedRoundPlanTest {

    private final InterviewLevelProgression plan = new InterviewLevelProgression();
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
        for (int i = 0; i < 4; i++) ask(history, "Java", "ADVANCED");
        var next = plan.expectedNextAdvanced(history, required, 30);
        assertEquals("Java", next.skill());
        assertEquals("EXPERT", next.level());

        for (int i = 0; i < 4; i++) ask(history, "Java", "EXPERT");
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
            for (int i = 0; i < 8; i++) ask(history, skill, i < 4 ? "ADVANCED" : "EXPERT");
        }
        assertNull(plan.expectedNextAdvanced(history, required, 30));
    }
}
