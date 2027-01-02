package com.rightpath.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.rightpath.dto.JobApplicationForCandidateDTO;
import com.rightpath.entity.JobApplicationForCandidate;
import com.rightpath.entity.JobPost;
import com.rightpath.entity.Users;
import com.rightpath.repository.JobApplicationForCandidateRepository;
import com.rightpath.repository.JobPostRepository;
import com.rightpath.repository.UsersRepository;
import com.rightpath.service.EmailAsyncService;
import com.rightpath.service.WhatsAppService;
import com.rightpath.util.BusinessSchedule;

class ApplicationSubmissionLockTest {
    private static final String EMAIL = "candidate@example.test";
    private static final String PREFIX = "DEV-2026-001";

    private final UsersRepository users = mock(UsersRepository.class);
    private final JobPostRepository jobs = mock(JobPostRepository.class);
    private final JobApplicationForCandidateRepository applications = mock(JobApplicationForCandidateRepository.class);
    private final EmailServiceImpl email = mock(EmailServiceImpl.class);
    private final WhatsAppService whatsApp = mock(WhatsAppService.class);
    private JobApplicationForCandidateServiceImpl prefixService;
    private JobPostServiceImpl idService;

    @BeforeEach
    void setUp() {
        Users candidate = new Users();
        candidate.setEmail(EMAIL);
        when(users.findByEmailForApplicationUpdate(EMAIL)).thenReturn(Optional.of(candidate));
        JobPost job = JobPost.builder().id(7L).jobPrefix(PREFIX).jobTitle("Developer").build();
        when(jobs.findById(7L)).thenReturn(Optional.of(job));
        when(jobs.findByJobPrefix(PREFIX)).thenReturn(Optional.of(job));

        prefixService = new JobApplicationForCandidateServiceImpl(applications, users, jobs, "https://example.test");
        ReflectionTestUtils.setField(prefixService, "emailService", email);
        ReflectionTestUtils.setField(prefixService, "emailAsyncService", new EmailAsyncService(email));
        ReflectionTestUtils.setField(prefixService, "whatsAppService", whatsApp);

        idService = new JobPostServiceImpl();
        ReflectionTestUtils.setField(idService, "repository", jobs);
        ReflectionTestUtils.setField(idService, "usersRepository", users);
        ReflectionTestUtils.setField(idService, "jobApplicationRepository", applications);
    }

    @Test
    void prefixEndpointLocksBeforeReadingAndRejectsAnExistingApplication() {
        when(applications.existsByJobPost_JobPrefixAndUser_Email(PREFIX, EMAIL)).thenReturn(true);

        assertThrows(IllegalStateException.class, () -> prefixService.applyForJob(request()));

        var order = inOrder(users, jobs, applications);
        order.verify(users).findByEmailForApplicationUpdate(EMAIL);
        order.verify(jobs).findByJobPrefix(PREFIX);
        order.verify(applications).existsByJobPost_JobPrefixAndUser_Email(PREFIX, EMAIL);
        verify(applications, never()).save(any());
        verifyNoInteractions(email, whatsApp);
    }

    @Test
    void idEndpointUsesTheSameLockAndDoesNotSaveARepeatedApplication() {
        when(applications.findByJobPost_JobPrefixAndUser_Email(PREFIX, EMAIL))
                .thenReturn(Optional.of(new JobApplicationForCandidate()));

        assertEquals("User already applied for this job.", idService.applyToJob(7L, EMAIL));

        var order = inOrder(users, jobs, applications);
        order.verify(users).findByEmailForApplicationUpdate(EMAIL);
        order.verify(jobs).findById(7L);
        order.verify(applications).findByJobPost_JobPrefixAndUser_Email(PREFIX, EMAIL);
        verify(applications, never()).save(any());
    }

    @Test
    void candidateNotificationsWaitForTheApplicationCommit() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            prefixService.applyForJob(request());

            verify(applications).save(any(JobApplicationForCandidate.class));
            verifyNoInteractions(email, whatsApp);
            var callbacks = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, callbacks.size());
            callbacks.get(0).afterCommit();
            verify(email).sendUniversalEmail(any(), any());
            verifyNoInteractions(whatsApp);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void oneApplicationSendsExactlyOneWhatsAppThroughTheEmailService() {
        EmailServiceImpl realEmail = spy(new EmailServiceImpl(mock(JavaMailSender.class), whatsApp,
                users, applications, new BusinessSchedule("Asia/Kolkata")));
        doNothing().when(realEmail).sendHtmlEmail(any(), any(), any());
        ReflectionTestUtils.setField(prefixService, "emailService", realEmail);
        ReflectionTestUtils.setField(prefixService, "emailAsyncService", new EmailAsyncService(realEmail));
        JobApplicationForCandidateDTO dto = request();
        dto.setFirstName("Asha");
        dto.setLastName("Rao");
        dto.setMobileNumber("9000000000");

        prefixService.applyForJob(dto);

        verify(realEmail).sendHtmlEmail(eq(EMAIL), any(), any());
        verify(whatsApp).sendWhatsAppMessage("9000000000", WhatsAppService.MessageType.JOB_APPLIED,
                "Asha", "Rao", PREFIX, "Developer");
        verifyNoMoreInteractions(whatsApp);
    }

    @Test
    void aRolledBackApplicationDoesNotSendNotifications() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            prefixService.applyForJob(request());
            for (var callback : TransactionSynchronizationManager.getSynchronizations()) {
                callback.afterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verifyNoInteractions(email, whatsApp);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static JobApplicationForCandidateDTO request() {
        JobApplicationForCandidateDTO dto = new JobApplicationForCandidateDTO();
        dto.setEmail(EMAIL);
        dto.setJobPrefix(PREFIX);
        return dto;
    }
}
