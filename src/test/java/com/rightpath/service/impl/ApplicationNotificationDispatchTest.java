package com.rightpath.service.impl;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import com.rightpath.entity.JobApplicationForCandidate;
import com.rightpath.entity.JobPost;
import com.rightpath.enums.ApplicationStatus;
import com.rightpath.repository.JobApplicationForCandidateRepository;
import com.rightpath.repository.JobPostRepository;
import com.rightpath.repository.UsersRepository;
import com.rightpath.service.WhatsAppService;
import com.rightpath.util.BusinessSchedule;

class ApplicationNotificationDispatchTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aDecisionSendsOneEmailAndOneWhatsApp(boolean selected) {
        var applications = mock(JobApplicationForCandidateRepository.class);
        var users = mock(UsersRepository.class);
        var whatsApp = mock(WhatsAppService.class);
        var email = spy(new EmailServiceImpl(mock(JavaMailSender.class), whatsApp, users, applications,
                new BusinessSchedule("Asia/Kolkata")));
        doNothing().when(email).sendHtmlEmail(any(), any(), any());
        var service = new JobApplicationForCandidateServiceImpl(applications, users,
                mock(JobPostRepository.class), "https://example.test");
        ReflectionTestUtils.setField(service, "emailService", email);
        ReflectionTestUtils.setField(service, "whatsAppService", whatsApp);
        var application = JobApplicationForCandidate.builder()
                .firstName("Asha").lastName("Rao").mobileNumber("9000000000")
                .status(ApplicationStatus.INTERVIEW_COMPLETED)
                .jobPost(JobPost.builder().jobTitle("Developer").build()).build();
        when(applications.findByJobPrefixAndEmail("DEV-001", "candidate@example.test"))
                .thenReturn(List.of(application));

        if (selected) service.sendSuccessMail("DEV-001", "candidate@example.test");
        else service.sendRejectionMail("DEV-001", "candidate@example.test");

        verify(email).sendHtmlEmail(eq("candidate@example.test"), any(), any());
        verify(whatsApp).sendWhatsAppMessage("9000000000",
                selected ? WhatsAppService.MessageType.SHORTLIST : WhatsAppService.MessageType.REJECTION, "Asha Rao");
        verifyNoMoreInteractions(whatsApp);
    }
}
