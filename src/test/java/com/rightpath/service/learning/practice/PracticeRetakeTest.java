package com.rightpath.service.learning.practice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.entity.learning.PracticeItem;
import com.rightpath.repository.learning.PracticeActivityRepository;
import com.rightpath.repository.learning.PracticeItemRepository;
import com.rightpath.repository.learning.PracticeLessonRepository;
import com.rightpath.service.learning.LearningAi;
import com.rightpath.service.learning.LearningEntitlementService;
import com.rightpath.service.learning.SkillGapAnalyzer;
import com.rightpath.util.BusinessSchedule;

/** A chapter MCQ answered wrong can be taken again; one answered right stays right. */
class PracticeRetakeTest {

    private static final String ME = "me@x";

    @Test
    void aWrongAnswerCanBeTakenAgainAndARightOneStands() {
        PracticeItem item = new PracticeItem();
        item.setItemKey("i");
        item.setCandidateEmail(ME);
        item.setSubjectKey("java");
        item.setTopicKey("loops");
        item.setKind(PracticeItem.MCQ);
        item.setStatus(PracticeItem.NOT_STARTED);
        item.setContentJson("{\"prompt\":\"?\",\"options\":[\"a\",\"b\",\"c\"]}");
        item.setAnswerJson("{\"correctIndex\":1,\"explanation\":\"because\"}");

        PracticeItemRepository items = mock(PracticeItemRepository.class);
        when(items.findByItemKeyAndCandidateEmailIgnoreCase("i", ME)).thenReturn(Optional.of(item));
        when(items.findByCandidateEmailIgnoreCase(ME)).thenReturn(List.of(item));
        when(items.save(any())).thenAnswer(x -> x.getArgument(0));
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(x -> x.<TransactionCallback<?>>getArgument(0).doInTransaction(null));
        LearningAi ai = mock(LearningAi.class);
        when(ai.fromJson(anyString(), any(Class.class)))
                .thenAnswer(x -> new ObjectMapper().readValue(x.<String>getArgument(0), x.<Class<?>>getArgument(1)));
        PracticeService service = new PracticeService(items, mock(PracticeLessonRepository.class),
                mock(PracticeActivityRepository.class), null, null, mock(LearningEntitlementService.class),
                mock(SkillGapAnalyzer.class), ai, new BusinessSchedule("Asia/Kolkata"), tx);

        assertFalse(service.answerMcq(ME, "i", 0).correct());
        assertEquals(PracticeItem.ATTEMPTED, item.getStatus());

        assertTrue(service.answerMcq(ME, "i", 1).correct());
        assertEquals(PracticeItem.SOLVED, item.getStatus());
        assertEquals(2, item.getAttempts());

        service.answerMcq(ME, "i", 0);
        assertEquals(PracticeItem.SOLVED, item.getStatus(), "a right answer is never lost");
        assertEquals(1, item.getSelectedIndex());
        assertEquals(2, item.getAttempts());
    }
}
