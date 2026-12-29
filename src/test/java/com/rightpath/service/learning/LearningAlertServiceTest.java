package com.rightpath.service.learning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.rightpath.dto.learning.LearningOverviewDtos.LearningAlert;
import com.rightpath.entity.learning.CareerSupportRequest;
import com.rightpath.entity.learning.LearningCodingAttempt;
import com.rightpath.entity.learning.LearningEntitlement;
import com.rightpath.entity.learning.LearningUpdate;
import com.rightpath.enums.LearningTier;
import com.rightpath.repository.learning.CareerSupportRequestRepository;
import com.rightpath.repository.learning.LearningCodingAttemptRepository;
import com.rightpath.repository.learning.LearningEntitlementRepository;
import com.rightpath.repository.learning.LearningUpdateRepository;
import com.rightpath.util.BusinessSchedule;

/** Tests stay in the bell until taken; feedback, mentor replies and access changes only until seen. */
class LearningAlertServiceTest {

    private static final String ME = "me@x";
    private final LocalDateTime now = LocalDateTime.now();
    private final LearningCodingAttemptRepository coding = mock(LearningCodingAttemptRepository.class);
    private final LearningUpdateRepository updates = mock(LearningUpdateRepository.class);
    private final CareerSupportRequestRepository support = mock(CareerSupportRequestRepository.class);
    private final LearningEntitlementRepository entitlements = mock(LearningEntitlementRepository.class);
    private final LearningEntitlementService access = mock(LearningEntitlementService.class);
    private final BusinessSchedule schedule = mock(BusinessSchedule.class);
    private final LearningEntitlement mine = new LearningEntitlement();
    private LearningAlertService service;

    @BeforeEach
    void setUp() {
        when(schedule.now()).thenReturn(now);
        when(schedule.format(any(LocalDateTime.class))).thenReturn("later");
        when(access.isEnabled(anyString(), any())).thenReturn(true);
        when(access.hasAnyPlan(ME)).thenReturn(true);
        mine.setUpdatedAt(now.minusHours(2));
        when(entitlements.findByCandidateEmailIgnoreCase(ME)).thenReturn(Optional.of(mine));
        LearningUpdate u = new LearningUpdate();
        u.setUpdateKey("u");
        u.setReviewedAt(now.minusHours(1));
        u.setReviewerNote("Well done");
        when(updates.findByCandidateEmailIgnoreCaseOrderByPeriodDateDescCreatedAtDesc(ME)).thenReturn(List.of(u));
        CareerSupportRequest asked = new CareerSupportRequest();
        asked.setId(1L);
        asked.setUpdatedAt(now.minusHours(1));
        CareerSupportRequest answered = new CareerSupportRequest();
        answered.setId(2L);
        answered.setStatus(CareerSupportRequest.ASSIGNED);
        answered.setAssignedTo("Asha");
        answered.setUpdatedAt(now.minusHours(3));
        when(support.findByCandidateEmailIgnoreCaseOrderByCreatedAtDesc(ME)).thenReturn(List.of(asked, answered));
        service = new LearningAlertService(coding, updates, support, entitlements, access, schedule);
    }

    private LearningCodingAttempt test(String key, LocalDateTime due) {
        LearningCodingAttempt a = new LearningCodingAttempt();
        a.setAttemptKey(key);
        a.setKind(LearningCodingAttempt.KIND_FINAL);
        a.setAssignedBy("admin@x");
        a.setDueAt(due);
        a.setDurationMinutes(60);
        a.setCreatedAt(now.minusDays(1));
        return a;
    }

    private List<String> ids() {
        return service.alerts(ME).stream().map(LearningAlert::id).toList();
    }

    @Test
    void showsTestsSoonestFirstThenNewsNewestFirst() {
        LearningCodingAttempt submitted = test("done", null);
        submitted.setStatus(LearningCodingAttempt.SUBMITTED);
        LearningCodingAttempt practice = test("practice", null);
        practice.setAssignedBy(null);
        LearningCodingAttempt retake = test("retake", null);
        retake.setRetryOf("done");
        LearningCodingAttempt ranOut = test("ranOut", null);
        ranOut.setStartedAt(now.minusHours(2));
        when(coding.findByCandidateEmailIgnoreCase(ME)).thenReturn(List.of(test("open", null),
                test("later", now.plusDays(2)), test("soon", now.plusHours(3)), test("missed", now.minusHours(1)),
                submitted, practice, retake, ranOut));
        List<String> ids = ids();
        assertEquals(List.of("test-soon", "test-later", "test-open", "feedback-u"), ids.subList(0, 4));
        assertTrue(ids.get(4).startsWith("access-"));
        assertEquals(List.of("mentor-2"), ids.subList(5, ids.size()));
    }

    @Test
    void openingTheBellClearsNewsButNotTests() {
        when(coding.findByCandidateEmailIgnoreCase(ME)).thenReturn(List.of(test("open", null)));
        mine.setAlertsSeenAt(now);
        assertEquals(List.of("test-open"), ids());
    }

    @Test
    void withoutLearnThereAreNoTestsOrFeedback() {
        when(access.isEnabled(ME, LearningTier.LEARN)).thenReturn(false);
        when(access.hasAnyPlan(ME)).thenReturn(false);
        when(coding.findByCandidateEmailIgnoreCase(ME)).thenReturn(List.of(test("open", null)));
        assertEquals(List.of("mentor-2"), ids());
    }
}
