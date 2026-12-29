package com.rightpath.service.learning.coding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.rightpath.entity.learning.LearningCodingAttempt;
import com.rightpath.repository.learning.LearningCodingAttemptRepository;
import com.rightpath.service.EmailService;
import com.rightpath.service.learning.LearningEntitlementService;
import com.rightpath.util.BusinessSchedule;

/** One reminder per test, near its last date, and never lost to a failed email. */
class CodingTestReminderJobTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 29, 10, 0);

    private static LearningCodingAttempt test(long id, LocalDateTime created, LocalDateTime opens, LocalDateTime due) {
        LearningCodingAttempt a = new LearningCodingAttempt();
        a.setId(id);
        a.setAttemptKey("k" + id);
        a.setCandidateEmail(id + "@x");
        a.setJobPrefix("JOB");
        a.setKind(LearningCodingAttempt.KIND_WEEKLY);
        a.setCreatedAt(created);
        a.setOpensAt(opens);
        a.setDueAt(due);
        return a;
    }

    @Test
    void waitsUntilHalfOfAShortWindowHasGone() {
        LocalDateTime due = NOW.plusHours(10);
        assertEquals(true, CodingTestReminderJob.due(test(1, NOW.minusDays(5), null, due), NOW));
        assertEquals(false, CodingTestReminderJob.due(test(1, NOW.minusHours(1), null, due), NOW), "just assigned");
        assertEquals(false, CodingTestReminderJob.due(test(1, NOW.minusDays(5), NOW.plusHours(1), due), NOW),
                "not open yet");
        assertEquals(true, CodingTestReminderJob.due(test(1, NOW.minusHours(10), null, due), NOW));
    }

    @Test
    void marksOnlyTheTestsWhoseEmailWasSent() {
        LearningCodingAttemptRepository attempts = mock(LearningCodingAttemptRepository.class);
        LearningEntitlementService access = mock(LearningEntitlementService.class);
        EmailService email = mock(EmailService.class);
        BusinessSchedule schedule = mock(BusinessSchedule.class);
        when(schedule.now()).thenReturn(NOW);
        LocalDateTime old = NOW.minusDays(5);
        LocalDateTime due = NOW.plusHours(10);
        when(attempts.findToRemind(NOW, NOW.plusHours(24)))
                .thenReturn(List.of(test(1, old, null, due), test(2, old, null, due), test(3, old, null, due)));
        when(access.isEnabled(anyString(), any())).thenReturn(true);
        when(access.isEnabled(eq("3@x"), any())).thenReturn(false);
        doThrow(new IllegalStateException("mail is down")).when(email).sendHtmlEmail(eq("1@x"), any(), any());

        new CodingTestReminderJob(attempts, access, email, schedule).remind();

        verify(email).sendHtmlEmail(eq("2@x"), contains("weekly coding test"), contains("JOB"));
        verify(attempts).markReminded(2L, NOW);
        verify(attempts, never()).markReminded(eq(1L), any());
        verify(email, never()).sendHtmlEmail(eq("3@x"), any(), any());
    }
}
