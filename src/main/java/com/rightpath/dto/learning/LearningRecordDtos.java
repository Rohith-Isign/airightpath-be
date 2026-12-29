package com.rightpath.dto.learning;

import java.time.LocalDateTime;
import java.util.List;

/** Admin → candidate profile: the questions a candidate was asked and what they answered, their notes and chats. */
public final class LearningRecordDtos {

    private LearningRecordDtos() {
    }

    /**
     * One finished test, or the quick questions answered inside one topic.
     *
     * @param kind TOPIC, RETEST, FINAL, REASSESSMENT or QUICK
     */
    public record AnswerSheet(String id, String kind, String title, String jobPrefix, Integer score, int correct,
            int total, Boolean passed, LocalDateTime answeredAt) {
    }

    /**
     * @param answersKept false when only the score was saved, so {@code selectedIndex} is unknown rather than blank
     * @param coding      the coding part of a final test
     */
    public record AnswerSheetView(AnswerSheet sheet, boolean answersKept, List<AnsweredQuestion> questions,
            List<CodingPart> coding) {
    }

    /** {@code selectedIndex} is null when the question was left blank. */
    public record AnsweredQuestion(String topic, String prompt, List<String> options, Integer selectedIndex,
            int correctIndex, String explanation) {
    }

    /** {@code itemId}: opens as a practice question, with the candidate's code. */
    public record CodingPart(String itemId, String title) {
    }

    /** One conversation with the AI tutor or assistant. {@code topic} and {@code ref} together identify it. */
    public record ConversationRow(String topic, String ref, String title, int questions, LocalDateTime lastAt) {
    }

    /** {@code role}: candidate or assistant. */
    public record ConversationMessage(String role, String content, LocalDateTime at) {
    }
}
