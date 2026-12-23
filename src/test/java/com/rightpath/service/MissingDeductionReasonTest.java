package com.rightpath.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.rightpath.dto.voice.VoiceEvaluationResult;
import com.rightpath.service.InterviewEvaluationService.AnsweredQuestion;

class MissingDeductionReasonTest {

    @Test
    void anAnswerThatLostMarksAlwaysGetsAReason() {
        var result = new VoiceEvaluationResult();
        result.setAnswerNotes(List.of(new VoiceEvaluationResult.AnswerNote(1, "ok", "Left out the edge case."),
                new VoiceEvaluationResult.AnswerNote(2, "", "None.")));
        InterviewEvaluationService.fillMissingReasons(result, List.of(
                new AnsweredQuestion(1, "q1", "a1", 7),
                new AnsweredQuestion(2, "q2", "a2", 6),
                new AnsweredQuestion(3, "q3", "a3", 4),
                new AnsweredQuestion(4, "q4", "a4", 10)));

        var notes = result.getAnswerNotes();
        assertEquals(3, notes.size());
        assertEquals("Left out the edge case.", notes.get(0).getMissed());
        assertTrue(notes.get(1).getMissed().contains("40%"));
        assertTrue(notes.get(2).getMissed().contains("60%"));
    }
}
