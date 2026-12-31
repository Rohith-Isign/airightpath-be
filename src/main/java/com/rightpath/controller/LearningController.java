package com.rightpath.controller;

import java.io.IOException;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.rightpath.dto.learning.LearningDtos.AssistantChatRequest;
import com.rightpath.dto.learning.LearningDtos.ChatMessageView;
import com.rightpath.dto.learning.LearningDtos.ChatRequest;
import com.rightpath.dto.learning.LearningDtos.DashboardView;
import com.rightpath.dto.learning.LearningDtos.EntitlementView;
import com.rightpath.dto.learning.LearningDtos.FinalTestStartRequest;
import com.rightpath.dto.learning.LearningDtos.GeneratePlanRequest;
import com.rightpath.dto.learning.LearningDtos.GrowEndRequest;
import com.rightpath.dto.learning.LearningDtos.GrowRespondRequest;
import com.rightpath.dto.learning.LearningDtos.GrowStartRequest;
import com.rightpath.dto.learning.LearningDtos.GrowTrackerUpdateRequest;
import com.rightpath.dto.learning.LearningDtos.GrowTrackerView;
import com.rightpath.dto.learning.LearningDtos.GrowTtsRequest;
import com.rightpath.dto.learning.LearningDtos.GrowTtsResponse;
import com.rightpath.dto.learning.LearningDtos.GrowVoiceLogUpdateRequest;
import com.rightpath.dto.learning.LearningDtos.GrowVoiceLogView;
import com.rightpath.dto.learning.LearningDtos.GrammarProgressUpdateRequest;
import com.rightpath.dto.learning.LearningDtos.GrammarProgressView;
import com.rightpath.dto.learning.LearningDtos.LearningJob;
import com.rightpath.dto.learning.LearningDtos.LearningJobCatalogItem;
import com.rightpath.dto.learning.LearningDtos.LessonView;
import com.rightpath.dto.learning.LearningDtos.NoteRequest;
import com.rightpath.dto.learning.LearningDtos.NoteView;
import com.rightpath.dto.learning.LearningDtos.PlanView;
import com.rightpath.dto.learning.LearningDtos.PracticeQuestionView;
import com.rightpath.dto.learning.LearningDtos.PracticeResult;
import com.rightpath.dto.learning.LearningDtos.PracticeSubmitRequest;
import com.rightpath.dto.learning.LearningDtos.ProfessorSessionView;
import com.rightpath.dto.learning.LearningDtos.ReadinessView;
import com.rightpath.dto.learning.LearningDtos.ReassessmentAttemptView;
import com.rightpath.dto.learning.LearningDtos.ReassessmentGenerateRequest;
import com.rightpath.dto.learning.LearningDtos.ReassessmentGenerated;
import com.rightpath.dto.learning.LearningDtos.ReassessmentSubmitRequest;
import com.rightpath.dto.learning.LearningDtos.AdminCandidateLearningSummary;
import com.rightpath.dto.learning.LearningDtos.LearningUpdateRequest;
import com.rightpath.dto.learning.LearningDtos.LearningUpdateView;
import com.rightpath.dto.learning.LearningDtos.SkillGapReport;
import com.rightpath.dto.learning.LearningDtos.SpeakProfessorRequest;
import com.rightpath.dto.learning.LearningDtos.SpeakProfessorResponse;
import com.rightpath.dto.learning.LearningDtos.SpeakTranscribeChunkResponse;
import com.rightpath.dto.learning.LearningDtos.SpeakTurn;
import com.rightpath.dto.learning.LearningDtos.SupportRequestCreate;
import com.rightpath.dto.learning.LearningDtos.SupportRequestView;
import com.rightpath.dto.learning.LearningDtos.TestSubmitRequest;
import com.rightpath.dto.learning.LearningDtos.TopicStatusRequest;
import com.rightpath.dto.learning.LearningDtos.TopicTestStartRequest;
import com.rightpath.dto.learning.LearningDtos.TopicTestView;
import com.rightpath.dto.learning.LearningDtos.TopicView;
import com.rightpath.enums.LearningTier;
import com.rightpath.service.OpenAiStreamingService;
import com.rightpath.service.TextToSpeechService;
import com.rightpath.service.learning.CareerService;
import com.rightpath.service.learning.GrowPersistenceService;
import com.rightpath.service.learning.GrowTrackerService;
import com.rightpath.service.learning.LearnTutorService;
import com.rightpath.service.learning.LearningDashboardService;
import com.rightpath.service.learning.LearningEntitlementService;
import com.rightpath.service.learning.LearningPlanService;
import com.rightpath.service.learning.LearningTestService;
import com.rightpath.service.learning.LearningTrackingService;
import com.rightpath.service.learning.LearningUpdateService;
import com.rightpath.service.learning.ProfessorService;
import com.rightpath.service.learning.SkillGapAnalyzer;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * The candidate's learning platform: Learn, Grow and Career.
 *
 * <p>Access is checked twice, on purpose. {@code LEARNING_USE} here says the
 * caller is a candidate using their own learning profile; the services then
 * check the plan tier (FREE / LEARN / GROW / CAREER) for the module asked for.
 * Every request is scoped to {@code authentication.getName()} — no endpoint
 * takes a candidate email, so no candidate can read another's data.</p>
 */
@RestController
@RequestMapping("/api/learning")
@PreAuthorize("hasAuthority('LEARNING_USE')")
public class LearningController {

    private static final Logger log = LoggerFactory.getLogger(LearningController.class);
    private static final long MAX_SPEAK_VOICE_BYTES = 10L * 1024 * 1024;

    private final LearningEntitlementService entitlements;
    private final SkillGapAnalyzer analyzer;
    private final LearningPlanService plans;
    private final LearnTutorService tutor;
    private final ProfessorService professor;
    private final GrowTrackerService growTracker;
    private final GrowPersistenceService growPersistence;
    private final CareerService career;
    private final LearningDashboardService dashboard;
    private final LearningTestService tests;
    private final LearningTrackingService tracking;
    private final LearningUpdateService updates;
    private final OpenAiStreamingService openAiStreamingService;
    private final TextToSpeechService textToSpeechService;
    private final ObjectMapper mapper;

    public LearningController(LearningEntitlementService entitlements, SkillGapAnalyzer analyzer,
            LearningPlanService plans, LearnTutorService tutor, ProfessorService professor,
            GrowTrackerService growTracker, GrowPersistenceService growPersistence, CareerService career,
            LearningDashboardService dashboard, LearningTestService tests, LearningTrackingService tracking,
            LearningUpdateService updates,
            OpenAiStreamingService openAiStreamingService, TextToSpeechService textToSpeechService,
            ObjectMapper mapper) {
        this.mapper = mapper;
        this.entitlements = entitlements;
        this.analyzer = analyzer;
        this.plans = plans;
        this.tutor = tutor;
        this.professor = professor;
        this.growTracker = growTracker;
        this.growPersistence = growPersistence;
        this.career = career;
        this.dashboard = dashboard;
        this.tests = tests;
        this.tracking = tracking;
        this.updates = updates;
        this.openAiStreamingService = openAiStreamingService;
        this.textToSpeechService = textToSpeechService;
    }

    // ── FREE: access, dashboard, results evidence, roadmap ────────────────

    @GetMapping("/access/me")
    public EntitlementView myAccess(Authentication auth) {
        return entitlements.view(auth.getName());
    }

    @GetMapping("/dashboard")
    public DashboardView dashboard(Authentication auth) {
        return dashboard.dashboard(auth.getName());
    }

    @GetMapping("/jobs")
    public List<LearningJob> jobs(Authentication auth) {
        return analyzer.jobs(auth.getName());
    }

    /** All active admin-created Job IDs (safe metadata + status flags) for the roadmap Job ID dropdown. */
    @GetMapping("/job-catalog")
    public List<LearningJobCatalogItem> jobCatalog(Authentication auth) {
        return analyzer.allAdminJobs(auth.getName());
    }

    @GetMapping("/skill-gaps")
    public SkillGapReport skillGaps(@RequestParam String jobPrefix, Authentication auth) {
        return analyzer.analyze(auth.getName(), jobPrefix);
    }

    @GetMapping("/plan")
    public PlanView plan(@RequestParam String jobPrefix, Authentication auth) {
        return plans.getPlan(auth.getName(), jobPrefix);
    }

    /** Candidate's own live per-skill progress, daily activity, streak, and test history for one job. */
    @GetMapping("/progress")
    public AdminCandidateLearningSummary progress(@RequestParam String jobPrefix, Authentication auth) {
        if (entitlements.visibleLevels(auth.getName(), jobPrefix).isEmpty()) {
            return null;
        }
        return tracking.candidateProgress(auth.getName(), jobPrefix).stream().findFirst().orElse(null);
    }

    // ── Daily & Weekly Learning Updates (LEARN tier) ──────────────────────

    @GetMapping("/updates")
    public List<LearningUpdateView> listUpdates(
            @RequestParam(required = false) String jobPrefix,
            @RequestParam(required = false) String cadence,
            Authentication auth) {
        return updates.listMine(auth.getName(), jobPrefix, cadence);
    }

    @PostMapping("/updates")
    public LearningUpdateView createUpdate(@Valid @RequestBody LearningUpdateRequest request, Authentication auth) {
        return updates.create(auth.getName(), request);
    }

    @PutMapping("/updates/{updateKey}")
    public LearningUpdateView editUpdate(@PathVariable String updateKey,
            @Valid @RequestBody LearningUpdateRequest request, Authentication auth) {
        return updates.update(auth.getName(), updateKey, request);
    }

    @DeleteMapping("/updates/{updateKey}")
    public void deleteUpdate(@PathVariable String updateKey, Authentication auth) {
        updates.delete(auth.getName(), updateKey);
    }

    @PostMapping("/plan/generate")
    public PlanView generatePlan(@Valid @RequestBody GeneratePlanRequest request, Authentication auth) {
        return plans.generatePlan(auth.getName(), request.jobPrefix(), Boolean.TRUE.equals(request.regenerate()));
    }

    /** The learning assistant in the corner of the page. FREE, within a daily message allowance. */
    @GetMapping("/assistant")
    public List<ChatMessageView> assistantHistory(@RequestParam String jobPrefix, Authentication auth) {
        return tutor.assistantHistory(auth.getName(), jobPrefix);
    }

    @PostMapping("/assistant")
    public ChatMessageView assistant(@Valid @RequestBody AssistantChatRequest request, Authentication auth) {
        return tutor.sendAssistant(auth.getName(), request.jobPrefix(), request.message());
    }

    // ── LEARN: lessons, progress, tutor, notes, practice ──────────────────

    @GetMapping("/topics/{topicId}/lesson")
    public LessonView lesson(@PathVariable String topicId, Authentication auth) {
        return plans.lesson(auth.getName(), topicId);
    }

    @PatchMapping("/topics/{topicId}/status")
    public TopicView topicStatus(@PathVariable String topicId, @Valid @RequestBody TopicStatusRequest request,
            Authentication auth) {
        return plans.updateStatus(auth.getName(), topicId, request.status());
    }

    @GetMapping("/learn/chat/{topicId}")
    public List<ChatMessageView> chatHistory(@PathVariable String topicId, Authentication auth) {
        return tutor.chatHistory(auth.getName(), topicId);
    }

    @PostMapping("/learn/chat")
    public ChatMessageView chat(@Valid @RequestBody ChatRequest request, Authentication auth) {
        return tutor.sendChat(auth.getName(), request.topicId(), request.message());
    }

    /** The tutor's reply streamed as it is written (newline-delimited JSON, see ChatStreamWriter). */
    @PostMapping("/learn/chat/stream")
    public void chatStream(@Valid @RequestBody ChatRequest request, Authentication auth, HttpServletResponse response) {
        ChatStreamWriter out = new ChatStreamWriter(response, mapper);
        try {
            out.done(tutor.sendChat(auth.getName(), request.topicId(), request.message(), out::token));
        } catch (RuntimeException e) {
            if (!out.started()) {
                throw e;
            }
            out.error(null);
        }
    }

    /** The assistant's reply streamed as it is written. */
    @PostMapping("/assistant/stream")
    public void assistantStream(@Valid @RequestBody AssistantChatRequest request, Authentication auth,
            HttpServletResponse response) {
        ChatStreamWriter out = new ChatStreamWriter(response, mapper);
        try {
            out.done(tutor.sendAssistant(auth.getName(), request.jobPrefix(), request.message(), out::token));
        } catch (RuntimeException e) {
            if (!out.started()) {
                throw e;
            }
            out.error(null);
        }
    }

    /** The tutor beside a Job-ready skills chapter: its conversation so far. */
    @GetMapping("/chapter-chat/{subjectKey}/{topicKey}")
    public List<ChatMessageView> chapterChat(@PathVariable String subjectKey, @PathVariable String topicKey,
            Authentication auth) {
        return tutor.chapterHistory(auth.getName(), subjectKey, topicKey);
    }

    /** Asks the chapter tutor; the reply is streamed as it is written. */
    @PostMapping("/chapter-chat/{subjectKey}/{topicKey}/stream")
    public void chapterChatStream(@PathVariable String subjectKey, @PathVariable String topicKey,
            @Valid @RequestBody ChapterChatRequest request, Authentication auth, HttpServletResponse response) {
        ChatStreamWriter out = new ChatStreamWriter(response, mapper);
        try {
            out.done(tutor.sendChapter(auth.getName(), subjectKey, topicKey, request.message(), out::token));
        } catch (RuntimeException e) {
            if (!out.started()) {
                throw e;
            }
            out.error(null);
        }
    }

    /** A question for the chapter tutor. */
    public record ChapterChatRequest(@jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(max = 2000) String message) {
    }

    @GetMapping("/notes")
    public List<NoteView> notes(Authentication auth) {
        return tutor.allNotes(auth.getName());
    }

    @GetMapping("/notes/{topicId}")
    public NoteView note(@PathVariable String topicId, Authentication auth) {
        return tutor.note(auth.getName(), topicId);
    }

    @PutMapping("/notes/{topicId}")
    public NoteView saveNote(@PathVariable String topicId, @Valid @RequestBody NoteRequest request,
            Authentication auth) {
        return tutor.saveNote(auth.getName(), topicId, request.content());
    }

    @GetMapping("/practice/{topicId}")
    public List<PracticeQuestionView> practice(@PathVariable String topicId, Authentication auth) {
        return tutor.practice(auth.getName(), topicId);
    }

    @PostMapping("/practice/{topicId}/more")
    public List<PracticeQuestionView> morePractice(@PathVariable String topicId, Authentication auth) {
        return tutor.morePractice(auth.getName(), topicId);
    }

    @PostMapping("/practice/submit")
    public PracticeResult submitPractice(@Valid @RequestBody PracticeSubmitRequest request, Authentication auth) {
        return tutor.submitPractice(auth.getName(), request.questionId(), request.selectedOptionIndex());
    }

    // ── LEARN: topic tests, re-tests and the final plan test ──────────────

    @GetMapping("/tests/topic/{topicId}")
    public List<TopicTestView> topicTests(@PathVariable String topicId, Authentication auth) {
        return tests.topicTests(auth.getName(), topicId);
    }

    /** Body kind TOPIC (completes the topic when passed) or RETEST (after completion). */
    @PostMapping("/tests/topic/{topicId}/start")
    public TopicTestView startTopicTest(@PathVariable String topicId, @Valid @RequestBody TopicTestStartRequest request,
            Authentication auth) {
        return tests.startTopicTest(auth.getName(), topicId, request.kind());
    }

    @GetMapping("/tests/final")
    public List<TopicTestView> finalTests(@RequestParam String jobPrefix, Authentication auth) {
        return tests.finalTests(auth.getName(), jobPrefix);
    }

    @PostMapping("/tests/final/start")
    public TopicTestView startFinalTest(@Valid @RequestBody FinalTestStartRequest request, Authentication auth) {
        return tests.startFinalTest(auth.getName(), request.jobPrefix());
    }

    @PostMapping("/tests/submit")
    public TopicTestView submitTest(@Valid @RequestBody TestSubmitRequest request, Authentication auth) {
        return tests.submit(auth.getName(), request.testId(), request.answers(), request.warnings(),
                request.endReason());
    }

    // ── GROW: AI Professor ────────────────────────────────────────────────

    @PostMapping("/grow/start")
    public ProfessorSessionView growStart(@Valid @RequestBody GrowStartRequest request, Authentication auth) {
        return professor.start(auth.getName(), request.topicId(), request.language(), request.difficulty());
    }

    @PostMapping("/grow/respond")
    public ProfessorSessionView growRespond(@Valid @RequestBody GrowRespondRequest request, Authentication auth) {
        return professor.respond(auth.getName(), request.sessionId(), request.answerText(), request.language(),
                request.difficulty());
    }

    @PostMapping("/grow/end")
    public ProfessorSessionView growEnd(@Valid @RequestBody GrowEndRequest request, Authentication auth) {
        return professor.end(auth.getName(), request.sessionId());
    }

    @GetMapping("/grow/sessions")
    public List<ProfessorSessionView> growSessions(Authentication auth) {
        return professor.history(auth.getName());
    }

    @GetMapping("/grow/sessions/{sessionId}")
    public ProfessorSessionView growSession(@PathVariable String sessionId, Authentication auth) {
        return professor.get(auth.getName(), sessionId);
    }

    /**
     * Speak with AI voice turn: transcribes candidate mic audio via Whisper STT, gets Prof. Aria's
     * reply from OpenAI, and returns OpenAI TTS MP3 audio so the avatar speaks the answer back.
     */
    @PostMapping(value = "/grow/speak-professor/voice", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SpeakProfessorResponse speakWithProfessorVoice(
            @RequestParam("audio") MultipartFile audio,
            @RequestParam(value = "historyJson", required = false) String historyJson,
            Authentication auth) throws IOException {
        String email = auth.getName();
        entitlements.require(email, LearningTier.GROW);
        if (audio == null || audio.isEmpty()) {
            throw new IllegalArgumentException("audio is required");
        }
        if (audio.getSize() > MAX_SPEAK_VOICE_BYTES) {
            throw new IllegalArgumentException("Audio clip must be smaller than 10 MB");
        }

        String filename = audio.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            filename = "speak-with-ai.webm";
        }

        var stt = openAiStreamingService.transcribe(audio.getBytes(), filename);
        String transcript = stt != null && stt.getText() != null ? stt.getText().trim() : "";
        if (transcript.isBlank()) {
            log.info("Speak with AI voice clip for {} produced empty transcript", email);
            return new SpeakProfessorResponse(true, "", "", null);
        }

        List<SpeakTurn> history = parseSpeakHistory(historyJson);
        String replyText = professor.speakReply(email, transcript, history);
        String audioBase64 = textToSpeechService.generateTTSBase64(replyText);

        log.info("Speak with AI voice turn for {}: transcriptChars={}, replyChars={}, hasAudio={}",
                email, transcript.length(), replyText.length(), audioBase64 != null);
        return new SpeakProfessorResponse(false, transcript, replyText, audioBase64);
    }

    /** Transcribes a single self-contained audio chunk into text via OpenAI Whisper. */
    @PostMapping(value = "/grow/speak-professor/transcribe-chunk", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SpeakTranscribeChunkResponse transcribeSpeakChunk(
            @RequestParam("audio") MultipartFile audio,
            Authentication auth) throws IOException {
        entitlements.require(auth.getName(), LearningTier.GROW);
        if (audio == null || audio.isEmpty()) {
            return new SpeakTranscribeChunkResponse(true, "");
        }
        if (audio.getSize() > MAX_SPEAK_VOICE_BYTES) {
            throw new IllegalArgumentException("Audio chunk must be smaller than 10 MB");
        }
        String filename = audio.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            filename = "speak-chunk.webm";
        }
        var stt = openAiStreamingService.transcribe(audio.getBytes(), filename);
        String transcript = stt != null && stt.getText() != null ? stt.getText().trim() : "";
        return new SpeakTranscribeChunkResponse(transcript.isBlank(), transcript);
    }

    /** Sends the assembled spoken question text to OpenAI and returns Prof. Aria's reply + TTS MP3 audio. */
    @PostMapping("/grow/speak-professor/ask")
    public SpeakProfessorResponse speakWithProfessorAsk(
            @Valid @RequestBody SpeakProfessorRequest request,
            Authentication auth) {
        String email = auth.getName();
        String question = request.question().trim();
        String replyText = professor.speakReply(email, question, request.history(), request.language());
        String audioBase64 = textToSpeechService.generateTTSBase64(replyText);
        log.info("Speak with AI ask turn for {}: questionChars={}, replyChars={}, hasAudio={}",
                email, question.length(), replyText.length(), audioBase64 != null);
        return new SpeakProfessorResponse(false, question, replyText, audioBase64);
    }

    /** Generates OpenAI TTS MP3 base64 audio for greeting or replay. */
    @PostMapping("/grow/tts")
    public GrowTtsResponse growTts(@Valid @RequestBody GrowTtsRequest request, Authentication auth) {
        entitlements.require(auth.getName(), LearningTier.GROW);
        return new GrowTtsResponse(textToSpeechService.generateTTSBase64(request.text()));
    }

    /** Lists persisted Grow Course Tracker states (objectives, tasks, pause, subtask completion). */
    @GetMapping("/grow/tracker")
    public List<GrowTrackerView> growTrackers(@RequestParam(required = false) Long planId, Authentication auth) {
        return growTracker.list(auth.getName(), planId);
    }

    /** Fetches persisted Grow Course Tracker state for one roadmap topic. */
    @GetMapping("/grow/tracker/{topicId}")
    public GrowTrackerView growTracker(@PathVariable String topicId, Authentication auth) {
        return growTracker.get(auth.getName(), topicId);
    }

    /** Upserts persisted Grow Course Tracker state for one roadmap topic. */
    @PutMapping("/grow/tracker/{topicId}")
    public GrowTrackerView saveGrowTracker(@PathVariable String topicId,
            @Valid @RequestBody GrowTrackerUpdateRequest request, Authentication auth) {
        return growTracker.upsert(auth.getName(), topicId, request);
    }

    /** Gets persisted Grammar Studio progress (mastered topics, points, streak, best scores). */
    @GetMapping("/grow/grammar-progress")
    public GrammarProgressView grammarProgress(Authentication auth) {
        return growPersistence.getGrammarProgress(auth.getName());
    }

    /** Upserts persisted Grammar Studio progress. */
    @PutMapping("/grow/grammar-progress")
    public GrammarProgressView saveGrammarProgress(@Valid @RequestBody GrammarProgressUpdateRequest request,
            Authentication auth) {
        return growPersistence.saveGrammarProgress(auth.getName(), request);
    }

    /** Gets persisted unscored voice/doubt log for a scope ("speak", "__general__", or sessionId). */
    @GetMapping("/grow/voice-log/{scopeKey}")
    public GrowVoiceLogView growVoiceLog(@PathVariable String scopeKey, Authentication auth) {
        return growPersistence.getVoiceLog(auth.getName(), scopeKey);
    }

    /** Upserts persisted unscored voice/doubt log for a scope. */
    @PutMapping("/grow/voice-log/{scopeKey}")
    public GrowVoiceLogView saveGrowVoiceLog(@PathVariable String scopeKey,
            @Valid @RequestBody GrowVoiceLogUpdateRequest request, Authentication auth) {
        return growPersistence.saveVoiceLog(auth.getName(), scopeKey, request);
    }

    private List<SpeakTurn> parseSpeakHistory(String historyJson) {
        if (historyJson == null || historyJson.isBlank()) {
            return List.of();
        }
        try {
            return mapper.readValue(historyJson, new TypeReference<List<SpeakTurn>>() {
            });
        } catch (Exception e) {
            log.debug("Ignoring malformed speak-with-ai historyJson: {}", e.getMessage());
            return List.of();
        }
    }

    // ── CAREER: readiness, reassessment, support ──────────────────────────

    @GetMapping("/career/readiness")
    public ReadinessView readiness(@RequestParam String jobPrefix, Authentication auth) {
        return career.readiness(auth.getName(), jobPrefix);
    }

    @PostMapping("/career/reassessment/generate")
    public ReassessmentGenerated generateReassessment(@Valid @RequestBody ReassessmentGenerateRequest request,
            Authentication auth) {
        return career.generateReassessment(auth.getName(), request.jobPrefix());
    }

    @PostMapping("/career/reassessment/submit")
    public ReassessmentAttemptView submitReassessment(@Valid @RequestBody ReassessmentSubmitRequest request,
            Authentication auth) {
        return career.submitReassessment(auth.getName(), request.attemptId(), request.answers());
    }

    @GetMapping("/career/support")
    public List<SupportRequestView> mySupportRequests(Authentication auth) {
        return career.mySupportRequests(auth.getName());
    }

    @PostMapping("/career/support")
    @ResponseStatus(HttpStatus.CREATED)
    public SupportRequestView createSupportRequest(@Valid @RequestBody SupportRequestCreate request,
            Authentication auth) {
        return career.createSupportRequest(auth.getName(), request);
    }
}
