package com.rightpath.service.learning;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rightpath.dto.learning.LearningOverviewDtos.LearningAlert;
import com.rightpath.entity.learning.CareerSupportRequest;
import com.rightpath.entity.learning.LearningCodingAttempt;
import com.rightpath.entity.learning.LearningEntitlement;
import com.rightpath.enums.LearningTier;
import com.rightpath.repository.learning.CareerSupportRequestRepository;
import com.rightpath.repository.learning.LearningCodingAttemptRepository;
import com.rightpath.repository.learning.LearningEntitlementRepository;
import com.rightpath.repository.learning.LearningUpdateRepository;
import com.rightpath.util.BusinessSchedule;

/**
 * What the bell tells a candidate about learning. Read from the records themselves, so nothing has to be written when
 * an admin acts: assigned tests stay until taken, everything else until the candidate has opened the bell.
 */
@Service
public class LearningAlertService {

    /** News older than this is not shown to someone who never opened the bell. */
    static final int NEWS_DAYS = 14;
    private static final int MAX_ALERTS = 20;

    private final LearningCodingAttemptRepository codingTests;
    private final LearningUpdateRepository updates;
    private final CareerSupportRequestRepository support;
    private final LearningEntitlementRepository entitlements;
    private final LearningEntitlementService access;
    private final BusinessSchedule schedule;

    public LearningAlertService(LearningCodingAttemptRepository codingTests, LearningUpdateRepository updates,
            CareerSupportRequestRepository support, LearningEntitlementRepository entitlements,
            LearningEntitlementService access, BusinessSchedule schedule) {
        this.codingTests = codingTests;
        this.updates = updates;
        this.support = support;
        this.entitlements = entitlements;
        this.access = access;
        this.schedule = schedule;
    }

    @Transactional(readOnly = true)
    public List<LearningAlert> alerts(String email) {
        List<LearningAlert> tests = new ArrayList<>();
        List<LearningAlert> news = new ArrayList<>();
        boolean learnOn = access.isEnabled(email, LearningTier.LEARN);
        if (learnOn) {
            LocalDateTime now = schedule.now();
            codingTests.findByCandidateEmailIgnoreCase(email).stream().filter(a -> waiting(a, now))
                    .forEach(a -> tests.add(test(a, now)));
        }

        LearningEntitlement e = entitlements.findByCandidateEmailIgnoreCase(email).orElse(null);
        LocalDateTime since = LocalDateTime.now().minusDays(NEWS_DAYS);
        if (e != null && e.getAlertsSeenAt() != null && e.getAlertsSeenAt().isAfter(since)) {
            since = e.getAlertsSeenAt();
        }
        LocalDateTime from = since;
        if (learnOn) {
            updates.findByCandidateEmailIgnoreCaseOrderByPeriodDateDescCreatedAtDesc(email).stream()
                    .filter(u -> isAfter(u.getReviewedAt(), from))
                    .forEach(u -> news.add(new LearningAlert("feedback-" + u.getUpdateKey(), "FEEDBACK",
                            "Feedback on your learning update", u.getReviewerNote(), u.getJobPrefix(),
                            u.getReviewedAt(), null)));
        }
        support.findByCandidateEmailIgnoreCaseOrderByCreatedAtDesc(email).stream()
                .filter(r -> isAfter(r.getUpdatedAt(), from) && answered(r))
                .forEach(r -> news.add(new LearningAlert("mentor-" + r.getId(), "MENTOR",
                        CareerSupportRequest.RESOLVED.equals(r.getStatus()) ? "Your mentor request is resolved"
                                : "Update on your mentor request",
                        r.getFollowUp() != null && !r.getFollowUp().isBlank() ? r.getFollowUp()
                                : r.getAssignedTo() != null ? "Assigned to " + r.getAssignedTo() : null,
                        r.getJobPrefix(), r.getUpdatedAt(), null)));
        if (e != null && isAfter(e.getUpdatedAt(), from) && access.hasAnyPlan(email)) {
            news.add(new LearningAlert("access-" + e.getUpdatedAt(), "ACCESS", "Your learning access was updated",
                    "Open Learning to see what is available to you", null, e.getUpdatedAt(), null));
        }

        tests.sort(Comparator.comparing(LearningAlert::dueAt, Comparator.nullsLast(Comparator.naturalOrder())));
        news.sort(Comparator.comparing(LearningAlert::at).reversed());
        tests.addAll(news);
        return tests.stream().limit(MAX_ALERTS).toList();
    }

    /** The candidate opened the bell: news up to now is read. */
    @Transactional
    public void seen(String email) {
        entitlements.markAlertsSeen(email, LocalDateTime.now());
    }

    /** Assigned by an admin and still to be taken. A retake the candidate asked for is not news to them. */
    static boolean waiting(LearningCodingAttempt a, LocalDateTime now) {
        return a.getAssignedBy() != null && LearningCodingAttempt.STARTED.equals(a.getStatus())
                && (a.getStartedAt() != null ? now.isBefore(a.getStartedAt().plusMinutes(a.getDurationMinutes()))
                        : a.getRetryOf() == null && (a.getDueAt() == null || !now.isAfter(a.getDueAt())));
    }

    private LearningAlert test(LearningCodingAttempt a, LocalDateTime now) {
        String name = LearningCodingAttempt.KIND_WEEKLY.equals(a.getKind()) ? "Weekly coding test"
                : "Final coding test";
        String detail = a.getStartedAt() != null ? "In progress. Continue before the clock runs out"
                : a.getOpensAt() != null && now.isBefore(a.getOpensAt())
                        ? "Opens " + schedule.format(a.getOpensAt())
                        : "Assigned to you and ready to start";
        return new LearningAlert("test-" + a.getAttemptKey(), "TEST", name, detail, a.getJobPrefix(),
                a.getCreatedAt(), a.getStartedAt() == null ? a.getDueAt() : null);
    }

    private static boolean answered(CareerSupportRequest r) {
        return !CareerSupportRequest.OPEN.equals(r.getStatus())
                || r.getFollowUp() != null && !r.getFollowUp().isBlank();
    }

    private static boolean isAfter(LocalDateTime at, LocalDateTime from) {
        return at != null && at.isAfter(from);
    }
}
