package com.rightpath.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.rightpath.entity.VoiceConversationEntry;
import com.rightpath.enums.ConversationRole;

/** Untagged questions get a skill and level, and each answer is explained beside its own question. */
class QuestionTagAndNoteTest {

    private static final List<String> JOB = List.of("java", "java script", "css");

    private static VoiceConversationEntry entry(ConversationRole role, String content, Integer score) {
        return VoiceConversationEntry.builder().role(role).content(content).answerScore(score).build();
    }

    @Test
    void anUntaggedQuestionTakesTheSkillItAsksAbout() {
        assertArrayEquals(new String[] {"java script", "BASIC"}, InterviewLevelProgression.tagsFor(null, null, false,
                "Your CSS answer was thin. Let's move on. Could you explain what JavaScript is used for?", JOB,
                List.of()));
    }

    @Test
    void anUntaggedFollowUpKeepsTheSkillAndLevelBeforeIt() {
        VoiceConversationEntry css = VoiceConversationEntry.builder().role(ConversationRole.INTERVIEWER)
                .skill("css").level("INTERMEDIATE").build();

        assertArrayEquals(new String[] {"css", "INTERMEDIATE"}, InterviewLevelProgression.tagsFor(null, null, true,
                "Could you elaborate on how it is calculated?", JOB, List.of(css)));
    }

    @Test
    void eachAnswerIsPairedWithItsOwnQuestion() {
        var pairs = InterviewEvaluationService.answeredQuestions(List.of(
                entry(ConversationRole.INTERVIEWER, "What is specificity?", null),
                entry(ConversationRole.CANDIDATE, "I do not know.", 3),
                entry(ConversationRole.INTERVIEWER, "What is JavaScript for?", null),
                entry(ConversationRole.CANDIDATE, "Interactive pages.", 7)));

        assertEquals(2, pairs.size());
        assertEquals(1, pairs.get(0).number());
        assertEquals("I do not know.", pairs.get(0).answer());
        assertEquals(3, pairs.get(0).rating());
        assertEquals("What is JavaScript for?", pairs.get(1).question());
    }
}
