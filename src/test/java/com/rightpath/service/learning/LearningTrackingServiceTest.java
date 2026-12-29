package com.rightpath.service.learning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.rightpath.entity.learning.LearningCodingAttempt;
import com.rightpath.repository.learning.CommunicationAttemptRepository;
import com.rightpath.repository.learning.LearningCodingAttemptRepository;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.repository.learning.LearningPracticeQuestionRepository;
import com.rightpath.repository.learning.LearningTopicRepository;
import com.rightpath.repository.learning.LearningTopicTestRepository;
import com.rightpath.repository.learning.PracticeActivityRepository;
import com.rightpath.repository.learning.PracticeItemRepository;
import com.rightpath.repository.learning.ReassessmentAttemptRepository;

class LearningTrackingServiceTest {

    private static final String ME = "me@example.com";

    private final LearningCodingAttemptRepository codingTests = mock(LearningCodingAttemptRepository.class);
    private final LearningTrackingService service = new LearningTrackingService(mock(LearningPlanRepository.class),
            mock(LearningTopicRepository.class), mock(LearningTopicTestRepository.class),
            mock(LearningPracticeQuestionRepository.class), mock(PracticeActivityRepository.class),
            mock(PracticeItemRepository.class), mock(ReassessmentAttemptRepository.class),
            mock(CommunicationAttemptRepository.class), codingTests, mock(SkillGapAnalyzer.class));

    @Test
    void finishedCodingTestsCountOnTheirOwnJobOnly() {
        when(codingTests.findByCandidateEmailIgnoreCase(ME)).thenReturn(List.of(
                test("a", "JOB1", LearningCodingAttempt.SUBMITTED, 80),
                test("b", "JOB2", LearningCodingAttempt.SUBMITTED, 40),
                test("c", "JOB1", LearningCodingAttempt.STARTED, null)));

        var job1 = service.candidateProgress(ME, "JOB1").get(0);
        assertEquals(1, job1.recentTests().size());
        assertEquals("Weekly coding test", job1.recentTests().get(0).topicTitle());
        assertEquals(80, job1.recentTests().get(0).score());

        assertEquals(2, service.candidateProgress(ME, null).get(0).recentTests().size());
    }

    private static LearningCodingAttempt test(String key, String job, String status, Integer score) {
        LearningCodingAttempt a = new LearningCodingAttempt();
        a.setAttemptKey(key);
        a.setJobPrefix(job);
        a.setKind(LearningCodingAttempt.KIND_WEEKLY);
        a.setStatus(status);
        a.setScore(score);
        a.setTestsPassed(8);
        a.setTestsTotal(10);
        a.setPassed(score != null && score >= 70);
        a.setSubmittedAt(score == null ? null : LocalDateTime.of(2026, 1, 1, 10, 0));
        return a;
    }
}
