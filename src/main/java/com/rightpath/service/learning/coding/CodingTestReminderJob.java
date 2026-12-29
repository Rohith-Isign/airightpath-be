package com.rightpath.service.learning.coding;

import java.time.Duration;
import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.rightpath.entity.learning.LearningCodingAttempt;
import com.rightpath.enums.LearningTier;
import com.rightpath.repository.learning.LearningCodingAttemptRepository;
import com.rightpath.service.EmailService;
import com.rightpath.service.learning.LearningEntitlementService;
import com.rightpath.util.BusinessSchedule;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/** Emails a candidate once when an assigned coding test they have not opened is close to its last date. */
@Component
public class CodingTestReminderJob {

    private static final Logger log = LoggerFactory.getLogger(CodingTestReminderJob.class);
    private static final Duration BEFORE = Duration.ofHours(24);

    private final LearningCodingAttemptRepository attempts;
    private final LearningEntitlementService access;
    private final EmailService email;
    private final BusinessSchedule schedule;

    public CodingTestReminderJob(LearningCodingAttemptRepository attempts, LearningEntitlementService access,
            EmailService email, BusinessSchedule schedule) {
        this.attempts = attempts;
        this.access = access;
        this.email = email;
        this.schedule = schedule;
    }

    @Scheduled(fixedDelay = 30 * 60_000, initialDelay = 3 * 60_000)
    @SchedulerLock(name = "codingTestReminders", lockAtLeastFor = "PT1M", lockAtMostFor = "PT15M")
    public void remind() {
        LocalDateTime now = schedule.now();
        for (LearningCodingAttempt a : attempts.findToRemind(now, now.plus(BEFORE))) {
            try {
                if (due(a, now) && access.isEnabled(a.getCandidateEmail(), LearningTier.LEARN)) {
                    send(a);
                    attempts.markReminded(a.getId(), now);
                }
            } catch (RuntimeException e) {
                // Left unmarked, so the next run tries again while there is still time.
                log.warn("Reminder for coding test {} was not sent: {}", a.getAttemptKey(), e.getMessage());
            }
        }
    }

    /** Not before it opens; and in a short window, only once half of it has gone, not right after it was assigned. */
    static boolean due(LearningCodingAttempt a, LocalDateTime now) {
        LocalDateTime from = a.getOpensAt() != null && a.getOpensAt().isAfter(a.getCreatedAt()) ? a.getOpensAt()
                : a.getCreatedAt();
        return !now.isBefore(from) && Duration.between(from, now).compareTo(Duration.between(now, a.getDueAt())) >= 0;
    }

    private void send(LearningCodingAttempt a) {
        String name = LearningCodingAttempt.KIND_WEEKLY.equals(a.getKind()) ? "weekly coding test"
                : "final coding test";
        email.sendHtmlEmail(a.getCandidateEmail(), "Reminder: your " + name + " is waiting",
                "<p>Hello,</p><p>You have not started your <b>" + name + "</b> for "
                        + HtmlUtils.htmlEscape(a.getJobPrefix()) + " yet.</p><p>Start it before <b>"
                        + schedule.format(a.getDueAt()) + "</b>. After that it closes.</p>"
                        + "<p>To take it, sign in to RightPath and open Learn, then My interview roadmap. "
                        + "Use a laptop or desktop with a webcam.</p>");
    }
}
