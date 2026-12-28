package com.rightpath.service.impl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class OtherSkillQuestionTest {

    private final List<String> required = List.of("Java", "SQL", "HTML");

    @Test
    void aQuestionNamingOnlyAnotherSkillIsOnThatSkill() {
        assertTrue(VoiceInterviewServiceImpl.mentionsOtherSkillOnly(
                "How would you structure a semantic HTML form?", "Java", required));
    }

    @Test
    void aQuestionNamingTheSkillInProgressIsFineEvenIfItMentionsAnother() {
        assertFalse(VoiceInterviewServiceImpl.mentionsOtherSkillOnly(
                "How does Java talk to SQL through JDBC?", "Java", required));
    }

    @Test
    void aQuestionNamingNoSkillIsLeftToTheTags() {
        assertFalse(VoiceInterviewServiceImpl.mentionsOtherSkillOnly(
                "Can you explain how garbage collection works?", "Java", required));
    }
}
