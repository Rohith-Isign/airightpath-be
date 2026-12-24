package com.rightpath.service.impl;

import static org.junit.jupiter.api.Assertions.assertNull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import com.rightpath.controller.VoiceInterviewWebSocketController;
import com.rightpath.dto.voice.ResumeResponse;
import com.rightpath.dto.voice.VoiceAnswerRequest;
import com.rightpath.entity.CandidateInterviewSchedule;
import com.rightpath.entity.InterviewRecordingUpload;
import com.rightpath.enums.AttemptStatus;
import com.rightpath.enums.CompletionReason;
import com.rightpath.enums.InterviewRound;
import com.rightpath.exceptions.StorageException;
import com.rightpath.repository.CandidateInterviewScheduleRepository;
import com.rightpath.repository.InterviewRecordingUploadRepository;
import com.rightpath.repository.JobApplicationForCandidateRepository;
import com.rightpath.repository.ProctoringEventRepository;
import com.rightpath.repository.UsersRepository;
import com.rightpath.repository.VoiceConversationEntryRepository;
import com.rightpath.service.AudioTranscriptionService;
import com.rightpath.service.CandidatePerformanceAnalyzer;
import com.rightpath.service.InterviewConductPolicy;
import com.rightpath.service.InterviewContextService;
import com.rightpath.service.InterviewEvaluationService;
import com.rightpath.service.InterviewTemplateService;
import com.rightpath.service.InterviewTopicCoverage;
import com.rightpath.service.OpenAiStreamingService;
import com.rightpath.service.RecordingUploadCoordinator;
import com.rightpath.service.RecordingUploadSweeper;
import com.rightpath.service.StorageService;
import com.rightpath.service.TextToSpeechService;
import com.rightpath.service.ToneAnalysisService;
import com.rightpath.service.VoiceInterviewService;
import com.rightpath.service.state.SharedStateStore;
import com.rightpath.util.BusinessSchedule;
import com.rightpath.util.InterviewReplyParser;
import com.rightpath.util.PromptInjectionGuard;

class VoiceInterviewReliabilityTest {

    private CandidateInterviewScheduleRepository scheduleRepo;
    private VoiceConversationEntryRepository entryRepo;
    private InterviewEvaluationService evalService;
    private SimpMessagingTemplate messagingTemplate;
    private JobApplicationForCandidateRepository jobAppRepo;
    private SharedStateStore sharedState;
    private VoiceInterviewServiceImpl service;

    @BeforeEach
    void setUp() {
        scheduleRepo = mock(CandidateInterviewScheduleRepository.class);
        entryRepo = mock(VoiceConversationEntryRepository.class);
        evalService = mock(InterviewEvaluationService.class);
        messagingTemplate = mock(SimpMessagingTemplate.class);
        jobAppRepo = mock(JobApplicationForCandidateRepository.class);
        when(jobAppRepo.findByJobPost_JobPrefixAndUser_Email(any(), any())).thenReturn(Optional.empty());

        Map<String, String> stateMap = new ConcurrentHashMap<>();
        sharedState = new SharedStateStore() {
            @Override
            public boolean setIfAbsent(String key, String value, Duration ttl) {
                return stateMap.putIfAbsent(key, value) == null;
            }

            @Override
            public Optional<String> get(String key) {
                return Optional.ofNullable(stateMap.get(key));
            }

            @Override
            public void set(String key, String value, Duration ttl) {
                stateMap.put(key, value);
            }

            @Override
            public long increment(String key, Duration ttl) {
                return 1L;
            }

            @Override
            public void delete(String key) {
                stateMap.remove(key);
            }
        };

        service = new VoiceInterviewServiceImpl(
                scheduleRepo,
                entryRepo,
                mock(OpenAiStreamingService.class),
                mock(InterviewContextService.class),
                mock(TextToSpeechService.class),
                mock(ToneAnalysisService.class),
                evalService,
                mock(CandidatePerformanceAnalyzer.class),
                messagingTemplate,
                mock(TransactionTemplate.class),
                mock(InterviewConductPolicy.class),
                mock(InterviewReplyParser.class),
                mock(InterviewTopicCoverage.class),
                mock(PromptInjectionGuard.class),
                mock(InterviewTemplateService.class),
                mock(UsersRepository.class));
        ReflectionTestUtils.setField(service, "jobAppRepo", jobAppRepo);
        ReflectionTestUtils.setField(service, "businessSchedule", new BusinessSchedule("Asia/Kolkata"));
        ReflectionTestUtils.setField(service, "sharedState", sharedState);
    }

    @Test
    void timeoutSweepDoesNotHardStopL2AndCleansUpUnanchoredSessions() {
        ReflectionTestUtils.setField(service, "maxDurationMinutes", 0);
        ReflectionTestUtils.setField(service, "abandonedAfterHours", 12);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        CandidateInterviewSchedule overdueL2 = schedule(101L, AttemptStatus.IN_PROGRESS);
        overdueL2.setStartedAt(now.minusMinutes(100));
        CandidateInterviewSchedule activeL3 = schedule(102L, AttemptStatus.IN_PROGRESS);
        activeL3.setRound(InterviewRound.L3_ADVANCED_TECHNICAL);
        activeL3.setStartedAt(now.minusMinutes(100));
        CandidateInterviewSchedule abandoned = schedule(103L, AttemptStatus.IN_PROGRESS);
        abandoned.setAssignedAt(new BusinessSchedule("Asia/Kolkata").now().minusHours(13));
        CandidateInterviewSchedule recent = schedule(104L, AttemptStatus.IN_PROGRESS);
        recent.setAssignedAt(new BusinessSchedule("Asia/Kolkata").now().minusHours(1));
        when(scheduleRepo.findByAttemptStatusAndStartedAtBefore(eq(AttemptStatus.IN_PROGRESS), any()))
                .thenReturn(List.of(overdueL2, activeL3));
        when(scheduleRepo.findByAttemptStatusAndStartedAtIsNull(AttemptStatus.IN_PROGRESS))
                .thenReturn(List.of(abandoned, recent));
        when(scheduleRepo.markCompletedIfInProgress(any(), any(), eq(CompletionReason.TIMEOUT)))
                .thenReturn(1);

        service.enforceInterviewTimeouts();

        verify(scheduleRepo, never()).markCompletedIfInProgress(eq(101L), any(), any());
        verify(scheduleRepo).markCompletedIfInProgress(eq(103L), any(), eq(CompletionReason.TIMEOUT));
        verify(scheduleRepo, never()).markCompletedIfInProgress(eq(102L), any(), any());
        verify(scheduleRepo, never()).markCompletedIfInProgress(eq(104L), any(), any());
        verify(evalService, never()).triggerEvaluationAsync(101L);
        verify(evalService).triggerEvaluationAsync(103L);
    }

    private CandidateInterviewSchedule schedule(long id, AttemptStatus status) {
        CandidateInterviewSchedule s = new CandidateInterviewSchedule();
        s.setId(id);
        s.setEmail("cand@example.com");
        s.setJobPrefix("RP-JAVA-01");
        s.setRound(InterviewRound.L2_TECHNICAL);
        s.setAttemptStatus(status);
        s.setInterviewerName("Sarah");
        return s;
    }

    @Test
    void startRefusesAlreadyCompletedInterview() {
        CandidateInterviewSchedule done = schedule(10L, AttemptStatus.COMPLETED);
        when(scheduleRepo.findById(10L)).thenReturn(Optional.of(done));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.startVoiceInterview("RP-JAVA-01", "cand@example.com", null, null, 10L, "sess-1"));
        assertTrue(ex.getMessage().contains("already been submitted"));
    }

    @Test
    void resumeReturnsTimeExpiredWhenDurationExceeded() {
        ReflectionTestUtils.setField(service, "maxDurationMinutes", 30);
        CandidateInterviewSchedule overdue = schedule(11L, AttemptStatus.IN_PROGRESS);
        overdue.setRound(InterviewRound.L3_ADVANCED_TECHNICAL);
        overdue.setStartedAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(45));
        when(scheduleRepo.findById(11L)).thenReturn(Optional.of(overdue));
        when(entryRepo.findByInterviewScheduleIdOrderByTimestampAsc(11L)).thenReturn(List.of());
        when(scheduleRepo.markCompletedIfInProgress(eq(11L), any(), eq(CompletionReason.TIMEOUT))).thenReturn(1);

        ResumeResponse response = service.resumeInterview(11L);
        assertFalse(response.isHasActiveSession());
        assertEquals("TIME_EXPIRED", response.getReason());
        verify(evalService).triggerEvaluationAsync(11L);
    }

    @Test
    void l2HasNoExpiryEvenWhenGlobalHardLimitIsConfigured() {
        ReflectionTestUtils.setField(service, "maxDurationMinutes", 90);
        CandidateInterviewSchedule running = schedule(12L, AttemptStatus.IN_PROGRESS);
        running.setStartedAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(100));
        assertNull(ReflectionTestUtils.invokeMethod(service, "expiryOf", running));
    }

    @Test
    void endVoiceInterviewIsIdempotentWhenAlreadyCompleted() {
        CandidateInterviewSchedule completed = schedule(20L, AttemptStatus.COMPLETED);
        completed.setCompletionReason(CompletionReason.TIMEOUT);
        when(scheduleRepo.findById(20L)).thenReturn(Optional.of(completed));

        service.endVoiceInterview(20L, CompletionReason.CANDIDATE_ENDED);

        verify(scheduleRepo, never()).markCompletedIfInProgress(any(), any(), any());
        verify(evalService, never()).triggerEvaluationAsync(any());
    }

    @Test
    void concurrentEndTransitionsOnceAndEvaluatesOnce() {
        CandidateInterviewSchedule running = schedule(21L, AttemptStatus.IN_PROGRESS);
        when(scheduleRepo.findById(21L)).thenReturn(Optional.of(running));
        when(scheduleRepo.markCompletedIfInProgress(eq(21L), any(), eq(CompletionReason.CANDIDATE_ENDED)))
                .thenReturn(1)
                .thenReturn(0);

        service.endVoiceInterview(21L, CompletionReason.CANDIDATE_ENDED);
        service.endVoiceInterview(21L, CompletionReason.CANDIDATE_ENDED);

        verify(evalService).triggerEvaluationAsync(21L);
    }

    @Test
    void wsDeduplicationUsesClientTurnIdEvenForSkippedAnswers() {
        VoiceInterviewService wsVoice = mock(VoiceInterviewService.class);
        AudioTranscriptionService stt = mock(AudioTranscriptionService.class);
        ProctoringEventRepository procRepo = mock(ProctoringEventRepository.class);
        when(scheduleRepo.findById(40L)).thenReturn(Optional.of(schedule(40L, AttemptStatus.IN_PROGRESS)));

        VoiceInterviewWebSocketController controller = new VoiceInterviewWebSocketController(
                wsVoice, stt, messagingTemplate, scheduleRepo, procRepo, sharedState);
        org.springframework.messaging.simp.SimpMessageHeaderAccessor headers =
                org.springframework.messaging.simp.SimpMessageHeaderAccessor.create();
        headers.setSessionAttributes(Map.of(com.rightpath.websocket.WebSocketAuthInterceptor.USER_EMAIL_ATTR, "cand@example.com"));

        VoiceAnswerRequest req = new VoiceAnswerRequest();
        req.setSkipped(true);
        req.setClientTurnId("turn-abc-123");

        controller.handleSubmitAnswer(40L, req, headers);
        controller.handleSubmitAnswer(40L, req, headers);

        verify(wsVoice).processVoiceAnswer(eq(40L), any());
    }

    @Test
    void sweeperAbortsEmptyUploadsAndMarksPermanentErrorsFailed() {
        InterviewRecordingUploadRepository uploadRepo = mock(InterviewRecordingUploadRepository.class);
        RecordingUploadCoordinator coordinator = mock(RecordingUploadCoordinator.class);
        StorageService storage = mock(StorageService.class);
        RecordingUploadSweeper sweeper = new RecordingUploadSweeper(uploadRepo, coordinator, storage, scheduleRepo);
        ReflectionTestUtils.setField(sweeper, "interviewPrefix", "interview");

        InterviewRecordingUpload ghostUpload = InterviewRecordingUpload.builder()
                .id(1L).interviewScheduleId(50L).kind("camera")
                .blobName("interview-50/cam.webm").uploadId("u-empty")
                .status(InterviewRecordingUpload.OPEN).partsReceived(0)
                .startedAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(1))
                .lastActivityAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(45))
                .build();
        InterviewRecordingUpload brokenUpload = InterviewRecordingUpload.builder()
                .id(2L).interviewScheduleId(51L).kind("screen")
                .blobName("interview-51/scr.webm").uploadId("u-broken")
                .status(InterviewRecordingUpload.OPEN).partsReceived(1)
                .startedAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(1))
                .lastActivityAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(45))
                .build();

        when(uploadRepo.findByStatusAndLastActivityAtBefore(eq(InterviewRecordingUpload.COMPLETING), any()))
                .thenReturn(List.of());
        when(uploadRepo.findByStatusAndLastActivityAtBefore(eq(InterviewRecordingUpload.OPEN), any()))
                .thenReturn(List.of(ghostUpload, brokenUpload))
                .thenReturn(List.of());
        when(storage.hasUploadedParts("interview", "interview-50/cam.webm", "u-empty")).thenReturn(false);
        doThrow(new StorageException("NoSuchUpload: upload does not exist", null))
                .when(coordinator).complete(51L, "screen", "interview-51/scr.webm", "u-broken");

        sweeper.sweep();

        verify(storage).abortMultipartUpload("interview", "interview-50/cam.webm", "u-empty");
        verify(uploadRepo).markAborted(1L);
        verify(uploadRepo).markFailed(2L);
    }

    @Test
    void sweeperCompletesUploadWithLaggingTouchWhenS3HasParts() {
        InterviewRecordingUploadRepository uploadRepo = mock(InterviewRecordingUploadRepository.class);
        RecordingUploadCoordinator coordinator = mock(RecordingUploadCoordinator.class);
        StorageService storage = mock(StorageService.class);
        RecordingUploadSweeper sweeper = new RecordingUploadSweeper(uploadRepo, coordinator, storage, scheduleRepo);
        ReflectionTestUtils.setField(sweeper, "interviewPrefix", "interview");

        InterviewRecordingUpload unbumpedUpload = InterviewRecordingUpload.builder()
                .id(3L).interviewScheduleId(52L).kind("screen")
                .blobName("interview-52/scr.webm").uploadId("u-has-parts")
                .status(InterviewRecordingUpload.OPEN).partsReceived(0)
                .startedAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(1))
                .lastActivityAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(45))
                .build();

        when(uploadRepo.findByStatusAndLastActivityAtBefore(eq(InterviewRecordingUpload.COMPLETING), any()))
                .thenReturn(List.of());
        when(uploadRepo.findByStatusAndLastActivityAtBefore(eq(InterviewRecordingUpload.OPEN), any()))
                .thenReturn(List.of(unbumpedUpload))
                .thenReturn(List.of());
        when(storage.hasUploadedParts("interview", "interview-52/scr.webm", "u-has-parts")).thenReturn(true);

        sweeper.sweep();

        verify(coordinator).complete(52L, "screen", "interview-52/scr.webm", "u-has-parts");
        verify(uploadRepo, never()).markAborted(3L);
    }

    @Test
    void nonEnglishTranscriptEmitsUiWarningAndRetriesInEveryRound() {
        var ai = (OpenAiStreamingService) ReflectionTestUtils.getField(service, "openAiStreamingService");
        when(ai.confirmNotEnglish(any(), any(), any())).thenReturn(true);
        long id = 200;
        for (InterviewRound round : InterviewRound.values()) {
            CandidateInterviewSchedule current = schedule(id, AttemptStatus.IN_PROGRESS);
            current.setRound(round);
            when(scheduleRepo.findById(id)).thenReturn(Optional.of(current));
            Boolean retry = ReflectionTestUtils.invokeMethod(service, "askAgainInEnglish", id,
                    "I used this in my project and nenu work chesanu");
            assertTrue(Boolean.TRUE.equals(retry));
            verify(messagingTemplate).convertAndSend("/topic/interview/" + id + "/language-warning",
                    Map.of("source", "transcript"));
            verify(entryRepo, never()).save(any());
            id++;
        }
    }

    @Test
    void l3DoesNotFallBackToAnL2QuestionWhenRegenerationFails() {
        var context = (InterviewContextService) ReflectionTestUtils.getField(service, "contextService");
        CandidateInterviewSchedule current = schedule(300L, AttemptStatus.IN_PROGRESS);
        current.setRound(InterviewRound.L3_ADVANCED_TECHNICAL);
        String question = "Explain how a database index speeds up a query?";
        when(entryRepo.findByInterviewScheduleIdOrderByTimestampAsc(300L)).thenReturn(List.of());
        when(context.repeatedPriorRoundQuestion(current, question)).thenReturn(question);
        var reply = new com.rightpath.dto.voice.ParsedInterviewReply(question, 6,
                com.rightpath.enums.TurnKind.NEW_QUESTION, null, false);
        assertThrows(IllegalStateException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "withoutRepeat", current, reply, "next turn"));
    }

    @Test
    void repeatedCurrentRoundQuestionIsRejectedWhenRegenerationFails() {
        CandidateInterviewSchedule current = schedule(301L, AttemptStatus.IN_PROGRESS);
        String question = "Explain how a database index speeds up a query?";
        when(entryRepo.findByInterviewScheduleIdOrderByTimestampAsc(301L)).thenReturn(List.of(
                com.rightpath.entity.VoiceConversationEntry.builder()
                        .role(com.rightpath.enums.ConversationRole.INTERVIEWER)
                        .content(question).build(),
                com.rightpath.entity.VoiceConversationEntry.builder()
                        .role(com.rightpath.enums.ConversationRole.CANDIDATE)
                        .content("It reduces the rows scanned.").build()));
        var reply = new com.rightpath.dto.voice.ParsedInterviewReply(question, 6,
                com.rightpath.enums.TurnKind.NEW_QUESTION, null, false);
        assertThrows(IllegalStateException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "withoutRepeat", current, reply, "next turn"));
    }

    @Test
    void aReturnToCompletedJavaIsRejectedEvenWhenItsQuestionIsNew() {
        var context = (InterviewContextService) ReflectionTestUtils.getField(service, "contextService");
        CandidateInterviewSchedule current = schedule(302L, AttemptStatus.IN_PROGRESS);
        when(context.requiredSkills(current)).thenReturn(List.of("Java", "HTML"));
        when(context.canonicalSkill(current, "Java")).thenReturn("Java");
        when(entryRepo.findByInterviewScheduleIdOrderByTimestampAsc(302L)).thenReturn(List.of(
                com.rightpath.entity.VoiceConversationEntry.builder()
                        .role(com.rightpath.enums.ConversationRole.INTERVIEWER)
                        .skill("Java").content("Explain inheritance").build(),
                com.rightpath.entity.VoiceConversationEntry.builder()
                        .role(com.rightpath.enums.ConversationRole.INTERVIEWER)
                        .skill("HTML").content("Explain semantic elements").build()));
        var reply = new com.rightpath.dto.voice.ParsedInterviewReply(
                "How does garbage collection work?", 6,
                com.rightpath.enums.TurnKind.NEW_QUESTION, "Technical", false,
                "BASIC", false, "Java", false, "garbage collection");
        assertThrows(IllegalStateException.class,
                () -> ReflectionTestUtils.invokeMethod(service, "withoutRepeat", current, reply, "next turn"));
    }

    @Test
    void mixedLanguageModelFlagsAreConfirmedInsteadOfDiscardedByEnglishWordCount() {
        var ai = (OpenAiStreamingService) ReflectionTestUtils.getField(service, "openAiStreamingService");
        String mixed = "I used this in my project porque necesitaba mejorar el rendimiento and it worked well.";
        assertTrue(VoiceInterviewServiceImpl.looksEnglish(mixed));
        when(ai.confirmNotEnglish(any(), eq(mixed), eq(mixed))).thenReturn(true);
        assertTrue(service.answerNeedsEnglishReminder(mixed, true));
        String english = "I used this in my project and it worked well for the team.";
        when(ai.confirmNotEnglish(any(), eq(english), eq(english))).thenReturn(false);
        assertFalse(service.answerNeedsEnglishReminder(english, true));
        assertFalse(service.answerNeedsEnglishReminder(english, false));
    }

    @Test
    void unconfirmedLanguageWarningNeverSurvivesAsAZeroScoreOnFailure() {
        CandidateInterviewSchedule current = schedule(400L, AttemptStatus.IN_PROGRESS);
        var reply = service.replaceUnconfirmedLanguageReply(current, "next turn");
        assertFalse(reply.notEnglish());
        assertFalse(reply.hasScore());
        assertFalse(reply.spokenText().contains("English"));
    }
}
