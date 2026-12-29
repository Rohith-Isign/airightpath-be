package com.rightpath.service.learning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.data.projection.SpelAwareProxyProjectionFactory;

import com.rightpath.dto.learning.LearningOverviewDtos.LearnerRow;
import com.rightpath.repository.UsersRepository;
import com.rightpath.repository.learning.LearningCodingAttemptRepository;
import com.rightpath.repository.learning.LearningCodingAttemptRepository.CodingRow;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.repository.learning.LearningPlanRepository.PlanRow;
import com.rightpath.repository.learning.LearningTopicRepository;
import com.rightpath.repository.learning.LearningTopicRepository.TopicRow;
import com.rightpath.repository.learning.LearningTopicTestRepository;
import com.rightpath.repository.learning.LearningTopicTestRepository.TestRow;
import com.rightpath.repository.learning.LearningUpdateRepository;
import com.rightpath.repository.learning.PracticeActivityRepository;
import com.rightpath.util.BusinessSchedule;

/** Who the admin sees in the learning overview, and the status each learner gets. */
class LearningOverviewServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 29, 10, 0);

    private static <T> T of(Class<T> type, Object... pairs) {
        Map<String, Object> values = new java.util.HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return new SpelAwareProxyProjectionFactory().createProjection(type, values);
    }

    private static TopicRow topic(String key, String status, LocalDateTime started) {
        return of(TopicRow.class, "planId", 1L, "topicKey", key, "title", "Topic " + key, "skillName", "Java",
                "status", status, "startedAt", started);
    }

    private static TestRow test(String topic, String kind, int score, LocalDateTime at) {
        return of(TestRow.class, "planId", 1L, "topicKey", topic, "kind", kind, "score", score, "passed", score >= 70,
                "submittedAt", at);
    }

    private static CodingRow coding(String kind, Integer score, LocalDateTime due, LocalDateTime submitted) {
        return of(CodingRow.class, "candidateEmail", "ravi@x", "jobPrefix", "JOB", "kind", kind, "status",
                score == null ? "STARTED" : "SUBMITTED", "assignedBy", "admin", "dueAt", due, "score", score,
                "submittedAt", submitted);
    }

    private static LearnerRow row(List<TopicRow> topics, List<TestRow> tests, List<CodingRow> coding) {
        return LearningOverviewService.row("ravi@x", "Ravi", "JOB", "Dev", true, true, topics, tests, coding, null, NOW);
    }

    @Test
    void givesEachLearnerAStatus() {
        LocalDateTime today = NOW.minusHours(1);
        LocalDateTime longAgo = NOW.minusDays(8);
        assertEquals("NOT_STARTED", row(List.of(topic("a", "NOT_STARTED", null)), List.of(), List.of()).status());
        assertEquals("ACTIVE", row(List.of(topic("a", "IN_PROGRESS", today)), List.of(), List.of()).status());
        assertEquals("INACTIVE", row(List.of(topic("a", "IN_PROGRESS", longAgo)), List.of(), List.of()).status());
        assertEquals("COMPLETED", row(List.of(topic("a", "COMPLETED", longAgo)), List.of(), List.of()).status());
        LearnerRow stuck = row(List.of(topic("a", "IN_PROGRESS", today)), List.of(test("a", "TOPIC", 40, today),
                test("a", "TOPIC", 50, today), test("a", "TOPIC", 60, today)), List.of());
        assertEquals("STUCK", stuck.status());
        assertEquals("Topic a", stuck.stuckOn());
        assertEquals(50, stuck.averageTestScore());
        assertEquals(50, stuck.skills().get(0).averageScore());
    }

    @Test
    void countsWaitingAndMissedTestsAndPicksTheRightScores() {
        LearnerRow r = row(List.of(), List.of(test(null, "FINAL", 55, NOW), test(null, "FINAL", 80, NOW)), List.of(
                coding("WEEKLY", null, NOW.plusDays(1), null), coding("FINAL", null, null, null),
                coding("WEEKLY", null, NOW.minusDays(1), null), coding("WEEKLY", 90, null, NOW.minusDays(3)),
                coding("WEEKLY", 30, null, NOW.minusDays(2)), coding("FINAL", 70, null, NOW.minusDays(3)),
                coding("FINAL", 20, null, NOW.minusDays(2))));
        assertEquals(2, r.waitingTests());
        assertEquals(1, r.missedTests());
        assertEquals(30, r.lastWeeklyScore());
        assertEquals(70, r.bestFinalCodingScore());
        assertEquals(80, r.bestFinalTestScore());
    }

    @Test
    void listsPlansOnceAndLearnersWithoutARoadmap() {
        LearningPlanRepository plans = mock(LearningPlanRepository.class);
        when(plans.findAllRows()).thenReturn(List.of(of(PlanRow.class, "id", 1L, "candidateEmail", "Ravi@x",
                "jobPrefix", "JOB", "jobTitle", "Dev")));
        LearningTopicRepository topics = mock(LearningTopicRepository.class);
        when(topics.findAllRows()).thenReturn(List.of(topic("a", "COMPLETED", NOW), topic("b", "IN_PROGRESS", NOW)));
        LearningCodingAttemptRepository attempts = mock(LearningCodingAttemptRepository.class);
        when(attempts.findAllRows()).thenReturn(List.of(coding("WEEKLY", 90, null, NOW)));
        LearningEntitlementService access = mock(LearningEntitlementService.class);
        when(access.learnEnabledEmails()).thenReturn(Set.of("ravi@x", "new@x"));
        UsersRepository users = mock(UsersRepository.class);
        when(users.findNames(any())).thenReturn(List.of(of(UsersRepository.UserName.class, "email", "ravi@x",
                "firstName", "Ravi", "lastName", "K")));
        BusinessSchedule schedule = mock(BusinessSchedule.class);
        when(schedule.now()).thenReturn(NOW);
        List<LearnerRow> rows = new LearningOverviewService(plans, topics, mock(LearningTopicTestRepository.class),
                attempts, mock(PracticeActivityRepository.class), mock(LearningUpdateRepository.class), access, users,
                mock(SkillGapAnalyzer.class), schedule).learners();
        assertEquals(List.of("new@x", "Ravi K"), rows.stream().map(LearnerRow::name).toList());
        assertFalse(rows.get(0).hasPlan());
        assertEquals("NOT_STARTED", rows.get(0).status());
        assertEquals(50, rows.get(1).percentComplete());
        assertEquals(90, rows.get(1).lastWeeklyScore());
    }
}
