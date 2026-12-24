package com.rightpath.controller;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.rightpath.dto.AssignInterviewBulkDTO;
import com.rightpath.dto.AssignInterviewDTO;
import com.rightpath.dto.CandidateInterviewScheduleDTO;
import com.rightpath.dto.DeleteInterviewResultRequest;
import com.rightpath.dto.RecordingOutcomeRequest;
import com.rightpath.dto.InterviewStatsDTO;
import com.rightpath.dto.voice.VoiceConversationEntryDTO;
import com.rightpath.enums.InterviewRound;
import com.rightpath.dto.StartInterviewRequest;
import com.rightpath.dto.StartInterviewResponse;
import com.rightpath.dto.InterviewReviewDTO;
import com.rightpath.dto.ProctoringEventDTO;
import com.rightpath.dto.InterviewReviewRequest;
import com.rightpath.entity.InterviewReview;
import com.rightpath.dto.voice.ResumeResponse;
import com.rightpath.dto.voice.VoiceEvaluationResult;
import com.rightpath.dto.voice.VoiceSessionStatus;
import com.rightpath.dto.voice.VoiceStartResponse;
import com.rightpath.entity.CandidateInterviewSchedule;
import com.rightpath.entity.ProctoringEvent;
import com.rightpath.entity.RoomVerificationSession;
import com.rightpath.enums.AttemptStatus;
import com.rightpath.enums.InterviewResult;
import com.rightpath.repository.CandidateInterviewScheduleRepository;
import com.rightpath.repository.ProctoringEventRepository;
import com.rightpath.repository.VoiceConversationEntryRepository;
import com.rightpath.service.InterviewQuestionsService;
import com.rightpath.service.InterviewService;
import com.rightpath.service.RoomVerificationService;
import com.rightpath.service.SpeechToTextService;
import com.rightpath.service.VoiceInterviewService;

@RestController
@RequestMapping("/api/interview")
public class InterviewController {

	/** Largest piece accepted through this server; bigger ones must go straight to storage. */
	@Value("${recording.legacy-part-max-bytes:33554432}")
	private long legacyPartMaxBytes;

	private static final Logger log = LoggerFactory.getLogger(InterviewController.class);
	
	@Autowired
	private com.rightpath.service.StorageService storageService;

	@Autowired
	private InterviewQuestionsService interviewQuestionsService;

	@Autowired
	private InterviewService interviewService;
	@Autowired
	private SpeechToTextService speechToTextService;
	@Autowired
	private VoiceInterviewService voiceInterviewService;
	@Autowired
	private ProctoringEventRepository proctoringEventRepository;

	@Autowired
	private CandidateInterviewScheduleRepository scheduleRepo;
	@Autowired
	private com.rightpath.service.learning.ResultVisibilityGuard resultGuard;
	@Autowired
	private VoiceConversationEntryRepository voiceConversationEntryRepository;
	
	@Autowired
	private RoomVerificationService roomVerificationService;

	@Autowired
	private com.rightpath.service.InterviewReviewService interviewReviewService;

	@Autowired
	private com.rightpath.service.InterviewEvaluationService evaluationService;

	@PostMapping("/assign-interview")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<?> assignInterview(@RequestBody AssignInterviewDTO dto) {
	    log.info("Assigning interview for job {} to {}", dto.getJobPrefix(), dto.getEmail());
	    CandidateInterviewSchedule schedule = interviewService.assignInterview(
	            dto.getJobPrefix(), 
	            dto.getEmail(),
	            dto.getAssignedAt(), 
	            dto.getDeadlineTime(),
	            dto.getQuestionsFromDate(),
	            dto.getQuestionsToDate()
	    );
	    return ResponseEntity.ok(new CandidateInterviewScheduleDTO(schedule));
	}

	@PostMapping("/assign-interview-bulk")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<?> assignInterviewBulk(@RequestBody AssignInterviewBulkDTO dto) {
	    log.info("Bulk interview assignment for job {} ({} candidates)", dto.getJobPrefix(),
	            dto.getEmails() == null ? 0 : dto.getEmails().size());
	    LocalDateTime assignedAt = dto.getAssignedAt() != null ? dto.getAssignedAt() : businessSchedule.now();

	    List<CandidateInterviewSchedule> schedules = interviewService.assignInterviewBulk(
	            dto.getJobPrefix(),
	            dto.getEmails(),
	            assignedAt,
	            dto.getDeadlineTime(),
	            dto.isSendEmail(),
	            dto.getQuestionsFromDate(),  // LocalDate
	            dto.getQuestionsToDate(),    // LocalDate
	            dto.getRound()
	    );

	    List<CandidateInterviewScheduleDTO> results = schedules.stream()
	            .map(CandidateInterviewScheduleDTO::new)
	            .toList();

	    return ResponseEntity.ok(results);
	}

	/** Moves the window of a booked interview that has not been started, and tells the candidate. */
	@PatchMapping("/schedules/{id}/schedule")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<?> rescheduleInterview(@PathVariable Long id,
			@RequestBody com.rightpath.dto.RescheduleInterviewDTO dto) {
		CandidateInterviewSchedule schedule = interviewService.rescheduleInterview(id, dto.getAssignedAt(),
				dto.getDeadlineTime(), dto.isNotify());
		return ResponseEntity.ok(new CandidateInterviewScheduleDTO(schedule));
	}

	/**
	 * @param round optional round filter; omit for all rounds. An unrecognised
	 *              value is a 400 rather than a silent "all rounds", so a typo in
	 *              a caller shows up as an error instead of wrong-looking data.
	 */
	@GetMapping("/results")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<?> getResults(@RequestParam(required = false) String jobPrefix,
			@RequestParam(required = false) InterviewRound round,
			@RequestParam(defaultValue = "false") boolean includeDeleted) {
		List<CandidateInterviewSchedule> results = interviewService.getResults(jobPrefix, round, includeDeleted);
		return ResponseEntity.ok(withReviews(results));
	}

	/**
	 * Removes a finished interview's result from the results list, with a reason.
	 *
	 * <p><strong>Removal is soft.</strong> The row survives with its transcript,
	 * its proctoring events, its recordings and its evaluation intact; who
	 * removed it, when and why are recorded on it and shown to anyone who asks
	 * for removed results. Nothing about a hiring decision is destroyed, which
	 * is the point — this is a tidying action on a screen, not an erasure.</p>
	 *
	 * <p>Behind its own authority rather than INTERVIEW_ASSIGN: taking a result
	 * off the screen people decide from is a different kind of act from booking
	 * interviews and reading them.</p>
	 */
	@DeleteMapping("/results/{id}")
	@PreAuthorize("hasAuthority('INTERVIEW_RESULT_DELETE')")
	public ResponseEntity<?> deleteResult(@PathVariable Long id,
			@RequestBody DeleteInterviewResultRequest request) {
		log.info("Removal of interview result {} requested", id);
		CandidateInterviewSchedule removed = interviewService.deleteResult(id,
				request == null ? null : request.getReason());
		return ResponseEntity.ok(new CandidateInterviewScheduleDTO(
				removed, interviewReviewService.find(id).orElse(null)));
	}

	/**
	 * Grades an interview again and replaces the stored evaluation, score and recommendation. For results the reviewer
	 * does not trust, including ones graded before areas were scored only on what was asked. A reviewer's override of
	 * the result is not touched.
	 */
	@PostMapping("/results/{id}/re-evaluate")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<?> reEvaluate(@PathVariable Long id) {
		log.info("Re-evaluation of interview {} requested", id);
		evaluationService.reEvaluate(id);
		return ResponseEntity.ok(getResultDetail(id).getBody());
	}

	@Autowired
	private com.rightpath.repository.VoiceConversationEntryRepository entryRepository;

	/**
	 * A reviewer's score for one answer, with the reason, before the result is finalised.
	 *
	 * <p>For an answer the AI scored wrongly, a partial or corrected coding submission, or an inconsistency. The AI's
	 * own score is kept as it was, so the trail shows both; the reviewer's score is what the next re-evaluation grades
	 * from. A score of null clears the review.</p>
	 */
	@org.springframework.web.bind.annotation.PutMapping("/results/{id}/answers/{entryId}/review")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<?> reviewAnswer(@PathVariable Long id, @PathVariable Long entryId,
			@RequestBody Map<String, Object> body, Authentication authentication) {
		var entry = entryRepository.findById(entryId).orElse(null);
		if (entry == null || entry.getInterviewSchedule() == null || !id.equals(entry.getInterviewSchedule().getId())
				|| entry.getRole() != com.rightpath.enums.ConversationRole.CANDIDATE) {
			return ResponseEntity.badRequest().body(Map.of("message", "That answer is not part of this interview."));
		}
		Object raw = body.get("score");
		if (raw == null) {
			entry.setReviewedScore(null);
			entry.setReviewNote(null);
			entry.setReviewedBy(null);
			entry.setReviewedAt(null);
		} else {
			int score;
			try {
				score = Integer.parseInt(String.valueOf(raw));
			} catch (NumberFormatException e) {
				return ResponseEntity.badRequest().body(Map.of("message", "The score must be a whole number from 0 to 10."));
			}
			String note = body.get("note") == null ? "" : String.valueOf(body.get("note")).trim();
			if (score < 0 || score > 10) {
				return ResponseEntity.badRequest().body(Map.of("message", "The score must be from 0 to 10."));
			}
			if (note.length() < 3) {
				return ResponseEntity.badRequest().body(Map.of("message", "Say why the score is being changed."));
			}
			entry.setReviewedScore(score);
			entry.setReviewNote(note.length() > 1000 ? note.substring(0, 1000) : note);
			entry.setReviewedBy(authentication.getName());
			entry.setReviewedAt(LocalDateTime.now(java.time.ZoneOffset.UTC));
		}
		entryRepository.save(entry);
		log.info("Answer {} of interview {} reviewed by {}: {}", entryId, id, authentication.getName(),
				entry.getReviewedScore());
		return ResponseEntity.ok(VoiceConversationEntryDTO.from(entry));
	}

	/** Puts a removed result back. The counterpart to {@link #deleteResult}. */
	@PostMapping("/results/{id}/restore")
	@PreAuthorize("hasAuthority('INTERVIEW_RESULT_DELETE')")
	public ResponseEntity<?> restoreResult(@PathVariable Long id) {
		log.info("Restore of interview result {} requested", id);
		CandidateInterviewSchedule restored = interviewService.restoreResult(id);
		return ResponseEntity.ok(new CandidateInterviewScheduleDTO(
				restored, interviewReviewService.find(id).orElse(null)));
	}

	@GetMapping("/results/{id}")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<?> getResultDetail(@PathVariable Long id) {
		CandidateInterviewSchedule schedule = interviewService.getResultDetail(id);
		return ResponseEntity.ok(new CandidateInterviewScheduleDTO(
				schedule, interviewReviewService.find(id).orElse(null)));
	}

	/**
	 * Results with any reviewer override attached.
	 *
	 * <p>Reviews are fetched for the whole page in one query and matched in
	 * memory. Looking each one up as the DTO is built would put a query per row
	 * behind a screen that routinely renders fifty.</p>
	 */
	private List<CandidateInterviewScheduleDTO> withReviews(List<CandidateInterviewSchedule> schedules) {
		if (schedules.isEmpty()) {
			return List.of();
		}
		java.util.Map<Long, InterviewReview> byScheduleId = interviewReviewService
				.findAll(schedules.stream().map(CandidateInterviewSchedule::getId).toList())
				.stream()
				.collect(java.util.stream.Collectors.toMap(
						InterviewReview::getInterviewScheduleId, r -> r, (a, b) -> a));

		return schedules.stream()
				.map(schedule -> new CandidateInterviewScheduleDTO(
						schedule, byScheduleId.get(schedule.getId())))
				.toList();
	}

	@Autowired
	private com.rightpath.util.BusinessSchedule businessSchedule;

	@GetMapping("/active")
	@PreAuthorize("hasAuthority('INTERVIEW_START')")
	public ResponseEntity<?> getActiveInterviews(@RequestParam String email,
			org.springframework.security.core.Authentication authentication) {
		// A candidate sees only their own interviews (any email was accepted before), and a round whose result has
		// not been released to them comes back without its score, outcome, report or feedback.
		resultGuard.requireSelfOrStaff(authentication, email);

		List<CandidateInterviewSchedule> list = interviewService.getActiveInterviewsByEmail(email);

		List<CandidateInterviewScheduleDTO> dtoList = list.stream().map(CandidateInterviewScheduleDTO::new)
				.map(dto -> resultGuard.redactIfHidden(authentication, dto)).toList();

		return ResponseEntity.ok(dtoList);
	}

	/**
	 * The signed-in candidate's own finished interviews, newest first, each with its graded evaluation.
	 *
	 * <p>What the candidate's skill-gap view is built from: gaps that keep coming up across interviews are the ones
	 * worth studying first. The email is taken from the authenticated user, never from the request, so a candidate
	 * can only ever read their own history. Results an admin has removed from the list are left out, and an
	 * interview that was never graded is skipped — it says nothing about skills.</p>
	 */
	@GetMapping("/my-history")
	@PreAuthorize("hasAuthority('INTERVIEW_START')")
	public ResponseEntity<List<CandidateInterviewScheduleDTO>> getMyInterviewHistory(Authentication authentication) {
		List<CandidateInterviewScheduleDTO> history = scheduleRepo
				.findByEmailIgnoreCaseAndAttemptStatusOrderByAssignedAtDesc(authentication.getName(),
						com.rightpath.enums.AttemptStatus.COMPLETED)
				.stream()
				.filter(s -> !s.isDeleted() && s.getEvaluationJson() != null && !s.getEvaluationJson().isBlank())
				.map(CandidateInterviewScheduleDTO::new)
				.map(dto -> resultGuard.redactIfHidden(authentication, dto))
				.toList();
		return ResponseEntity.ok(history);
	}

	@PostMapping("/start")
	@PreAuthorize("hasAuthority('INTERVIEW_START')")
	public StartInterviewResponse start(@RequestBody StartInterviewRequest req) {
		log.info("Interview start requested for job {} by {}", req.getJobPrefix(), req.getEmail());
		return interviewService.start(req.getJobPrefix(), req.getEmail(), req.getResumeSummary());
	}

	@PostMapping("/answer")
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public String answerQuestion(@RequestParam Long interviewScheduleId,
	                             @RequestParam String answer,
	                             @RequestParam(required = false) boolean finalAnswer,
	                             @RequestParam String jobPrefix,
	                             @RequestParam(required = false) String codeContent,
	                             @RequestParam(required = false) String codeLanguage) {
	    log.debug("Answer received for interview {} (final={})", interviewScheduleId, finalAnswer);
	    return interviewService.answer(interviewScheduleId, answer, finalAnswer, jobPrefix, codeContent, codeLanguage);
	}

	@PostMapping(value = "/voice-to-text", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public String convertVoiceToText(@RequestParam("file") MultipartFile file) throws Exception {

		byte[] audioBytes = file.getBytes();
		if (audioBytes == null || audioBytes.length == 0) {
			log.warn("Voice-to-text rejected: empty audio file");
			throw new IllegalArgumentException("Audio file is empty");
		}

		return speechToTextService.transcribeAudio(audioBytes, file.getOriginalFilename());
	}

	@PostMapping(value = "/{interviewScheduleId}/video", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public String uploadInterviewVideo(@PathVariable Long interviewScheduleId,
			@RequestParam("file") MultipartFile videoFile) {
		log.info("Camera recording upload for interview {}", interviewScheduleId);
		return interviewService.storeRecording(interviewScheduleId, videoFile);
	}

	@PostMapping(value = "/{interviewScheduleId}/screen-recording", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public String uploadScreenRecording(@PathVariable Long interviewScheduleId,
			@RequestParam("file") MultipartFile screenFile) {
		log.info("Screen recording upload for interview {}", interviewScheduleId);
		return interviewService.storeScreenRecording(interviewScheduleId, screenFile);
	}

	// A recording sent in pieces. See StorageService.beginMultipartUpload for why:
	// a whole recording in one request does not get through whatever sits in
	// front of the server, and a piece of a few megabytes does.
	@PostMapping("/{interviewScheduleId}/recording-upload")
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public ResponseEntity<Map<String, String>> beginRecordingUpload(@PathVariable Long interviewScheduleId,
			@RequestParam String kind) {
		return ResponseEntity.ok(interviewService.beginRecordingUpload(interviewScheduleId, kind));
	}

	// The way large recordings should be sent: the browser asks for a URL for each piece and PUTs the bytes
	// straight to storage, so they never pass through (or sit in the memory of) this server. The piece's size
	// is signed into the URL. complete, below, joins whatever storage holds.
	@PostMapping("/{interviewScheduleId}/recording-upload/part-url")
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public ResponseEntity<Map<String, Object>> recordingPartUrl(@PathVariable Long interviewScheduleId,
			@RequestParam String uploadId, @RequestParam String blobName, @RequestParam int part,
			@RequestParam long size) {
		String url = interviewService.presignRecordingPart(interviewScheduleId, blobName, uploadId, part, size);
		return ResponseEntity.ok(Map.of("url", url, "method", "PUT"));
	}

	// Kept for clients that predate part-url. Bounded: a piece larger than recording.legacy-part-max-bytes is
	// refused before any of it is read.
	@PostMapping(value = "/{interviewScheduleId}/recording-upload/part", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public ResponseEntity<Void> uploadRecordingPart(@PathVariable Long interviewScheduleId,
			@RequestParam String uploadId, @RequestParam String blobName, @RequestParam int part,
			jakarta.servlet.http.HttpServletRequest request) throws java.io.IOException {
		byte[] data = com.rightpath.util.BoundedBody.read(request, legacyPartMaxBytes);
		interviewService.uploadRecordingPart(interviewScheduleId, blobName, uploadId, part, data);
		return ResponseEntity.ok().build();
	}

	@PostMapping("/{interviewScheduleId}/recording-upload/complete")
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public String completeRecordingUpload(@PathVariable Long interviewScheduleId, @RequestParam String kind,
			@RequestParam String uploadId, @RequestParam String blobName) {
		log.info("Completing {} recording upload for interview {}", kind, interviewScheduleId);
		return interviewService.completeRecordingUpload(interviewScheduleId, kind, blobName, uploadId);
	}

	// ==================== Voice Interview Endpoints ====================

	@PostMapping("/voice/start")
	@PreAuthorize("hasAuthority('INTERVIEW_START')")
	public ResponseEntity<VoiceStartResponse> startVoiceInterview(@RequestBody StartInterviewRequest req) {
	    log.info("Voice interview start requested for job {} by {} (schedule {})", req.getJobPrefix(),
	            req.getEmail(), req.getScheduleId());
	    VoiceStartResponse response = voiceInterviewService.startVoiceInterview(
	            req.getJobPrefix(),
	            req.getEmail(),
	            req.getFromDate(),
	            req.getToDate(),
	            req.getScheduleId(),
	            req.getSessionId());
	    return ResponseEntity.ok(response);
	}

	/**
	 * Keeps this tab's hold on the interview while it is open (every 15 seconds), so no other browser or tab can open
	 * it at the same time. 409 when another tab holds it: this one has been replaced and must stop.
	 */
	@PostMapping("/voice/{id}/heartbeat")
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public ResponseEntity<?> voiceHeartbeat(@PathVariable Long id, @RequestParam("sessionId") String sessionId,
			org.springframework.security.core.Authentication authentication) {
		var owned = scheduleRepo.findByIdAndEmail(id, authentication.getName());
		if (owned.isEmpty()) {
			throw new org.springframework.security.access.AccessDeniedException(
					"Interview " + id + " is not assigned to the authenticated candidate");
		}
		String active = owned.get().getActiveSessionId();
		boolean ours = active == null || active.equals(sessionId);
		if (!ours || !examSessionLock.claim(com.rightpath.service.ExamSessionLock.INTERVIEW, id, sessionId)) {
			return ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT)
					.body(Map.of("message", com.rightpath.service.ExamSessionLock.OPEN_ELSEWHERE));
		}
		// The page is open and talking to us: the reconnect window counts from here.
		scheduleRepo.touchHeartbeat(id, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC));
		return ResponseEntity.ok().build();
	}

	/** Gives this tab's hold on the interview back, when the page is closed or left. */
	@PostMapping("/voice/{id}/release")
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public ResponseEntity<?> voiceRelease(@PathVariable Long id, @RequestParam("sessionId") String sessionId,
			org.springframework.security.core.Authentication authentication) {
		if (scheduleRepo.findByIdAndEmail(id, authentication.getName()).isPresent()) {
			examSessionLock.release(com.rightpath.service.ExamSessionLock.INTERVIEW, id, sessionId);
		}
		return ResponseEntity.ok().build();
	}

	@Autowired
	private com.rightpath.service.ExamSessionLock examSessionLock;
	
	
	private void requireCandidateOrAdmin(Long scheduleId,
			org.springframework.security.core.Authentication authentication) {
		if (authentication == null || authentication.getName() == null) {
			return;
		}
		boolean isAdmin = authentication.getAuthorities().stream()
				.anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()) || "INTERVIEW_ASSIGN".equals(a.getAuthority()));
		if (isAdmin) {
			return;
		}
		boolean owned = scheduleRepo.findById(scheduleId)
				.map(s -> s.getEmail() != null && s.getEmail().equalsIgnoreCase(authentication.getName()))
				.orElseGet(() -> scheduleRepo.findByIdAndEmail(scheduleId, authentication.getName()).isPresent());
		if (!owned) {
			log.warn("Unauthorized interview access: user {} attempted schedule {}", authentication.getName(), scheduleId);
			throw new org.springframework.security.access.AccessDeniedException(
					"Interview " + scheduleId + " is not assigned to the authenticated candidate");
		}
	}

	@PostMapping("/voice/{id}/end")
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public ResponseEntity<?> endVoiceInterview(@PathVariable Long id,
			@RequestParam(value = "sessionId", required = false) String sessionId,
			@RequestParam(value = "reason", required = false) String reason,
			org.springframework.security.core.Authentication authentication) {
		// Only the candidate the interview belongs to may end it.
		var owned = scheduleRepo.findByIdAndEmail(id, authentication.getName());
		if (owned.isEmpty()) {
			log.warn("End refused: interview {} is not assigned to {}", id, authentication.getName());
			throw new org.springframework.security.access.AccessDeniedException(
					"Interview " + id + " is not assigned to the authenticated candidate");
		}
		// And only from the window running it: a window another one has replaced must not end the interview there.
		String active = owned.get().getActiveSessionId();
		if (sessionId != null && !sessionId.isBlank() && active != null && !active.equals(sessionId)) {
			log.warn("End refused for interview {}: sent from a window that has been replaced", id);
			return ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT).build();
		}
		com.rightpath.enums.CompletionReason completionReason = parseCompletionReason(reason);
		log.info("Voice interview {} end requested (reason={})", id, completionReason);
		voiceInterviewService.endVoiceInterview(id, completionReason);
		if (sessionId != null && !sessionId.isBlank()) {
			examSessionLock.release(com.rightpath.service.ExamSessionLock.INTERVIEW, id, sessionId);
		}
		return ResponseEntity.ok().build();
	}

	private com.rightpath.enums.CompletionReason parseCompletionReason(String reason) {
		if (reason == null || reason.isBlank()) {
			return com.rightpath.enums.CompletionReason.CANDIDATE_ENDED;
		}
		return switch (reason.trim().toUpperCase()) {
			case "TIMEOUT", "TIME_UP" -> com.rightpath.enums.CompletionReason.TIMEOUT;
			case "MAX_SKIPS", "NO_RESPONSE", "INACTIVITY" -> com.rightpath.enums.CompletionReason.MAX_SKIPS;
			default -> com.rightpath.enums.CompletionReason.CANDIDATE_ENDED;
		};
	}

	@GetMapping("/voice/{id}/status")
	@PreAuthorize("hasAuthority('INTERVIEW_START')")
	public ResponseEntity<VoiceSessionStatus> getVoiceInterviewStatus(@PathVariable Long id,
			org.springframework.security.core.Authentication authentication) {
		requireCandidateOrAdmin(id, authentication);
		return ResponseEntity.ok(voiceInterviewService.getSessionStatus(id));
	}

	@GetMapping("/voice/{id}/evaluation")
	@PreAuthorize("hasAuthority('INTERVIEW_START')")
	public ResponseEntity<VoiceEvaluationResult> getVoiceEvaluation(@PathVariable Long id,
			org.springframework.security.core.Authentication authentication) {
		requireCandidateOrAdmin(id, authentication);
		// Staff may read any evaluation; a candidate only their own (any id was accepted before), and only once
		// the round's result has been released to them. The evaluation is still produced either way, so the
		// hiring team has it — the candidate is just not shown it (403 RESULT_NOT_RELEASED).
		CandidateInterviewSchedule schedule = scheduleRepo.findById(id)
				.orElseThrow(() -> new com.rightpath.exceptions.ResourceNotFoundException("Interview not found"));
		resultGuard.requireSelfOrStaff(authentication, schedule.getEmail());
		VoiceEvaluationResult evaluation = voiceInterviewService.getEvaluation(id);
		resultGuard.requireVisible(authentication, schedule.getEmail(), schedule.getJobPrefix(),
				com.rightpath.enums.ResultLevel.of(schedule.getRound()));
		return ResponseEntity.ok(evaluation);
	}

	@GetMapping("/voice/{scheduleId}/resume")
	@PreAuthorize("hasAuthority('INTERVIEW_START')")
	public ResponseEntity<ResumeResponse> resumeVoiceInterview(@PathVariable Long scheduleId,
			org.springframework.security.core.Authentication authentication) {
		requireCandidateOrAdmin(scheduleId, authentication);
		log.info("Voice interview {} resume requested", scheduleId);
		return ResponseEntity.ok(voiceInterviewService.resumeInterview(scheduleId));
	}

	/**
	 * An interview's proctoring events, oldest first.
	 *
	 * <p>Projected rather than returned as entities. The event points back at
	 * its schedule and the schedule holds a list of its events, with neither
	 * side ignored by Jackson — so serialising one walked the cycle until the
	 * stack ran out and every call answered 500. Same failure, same fix, as the
	 * transcript beside it; see {@link ProctoringEventDTO}.</p>
	 */
	@GetMapping("/{scheduleId}/proctoring-events")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<List<ProctoringEventDTO>> getProctoringEvents(@PathVariable Long scheduleId) {
		List<ProctoringEventDTO> events = proctoringEventRepository
				.findByScheduleIdOrderByTimestampAsc(scheduleId)
				.stream()
				.map(ProctoringEventDTO::from)
				.toList();
		return ResponseEntity.ok(events);
	}

	/**
	 * Records what became of one of an interview's recordings.
	 *
	 * <p>Over HTTP, deliberately. The same report already goes over the
	 * interview WebSocket, but the failures most worth auditing — the
	 * candidate's connection dropping, the upload timing out — are the ones
	 * that have usually taken the socket with them, so the record of them
	 * never arrived. An audit that only survives when nothing went wrong is
	 * not an audit.</p>
	 *
	 * <p>Saved whatever the outcome. "No recording" and "a recording that did
	 * not survive the upload" look identical on a reviewer's screen otherwise,
	 * and only one of them is the candidate's doing. Never counts towards the
	 * proctoring warnings that fail an interview: a failed upload is the
	 * network, not conduct.</p>
	 *
	 * <p>Idempotent in the way that matters — the client retries this call
	 * until it lands, so duplicates are possible and are harmless. Two
	 * identical audit lines are a far better outcome than none.</p>
	 */
	@PostMapping("/{scheduleId}/recording-outcome")
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public ResponseEntity<Void> recordRecordingOutcome(@PathVariable Long scheduleId,
			@RequestBody RecordingOutcomeRequest request) {

		String kind = request.getKind() == null ? "recording" : request.getKind();
		String eventType = request.isSuccess() ? "recording_uploaded" : "recording_upload_failed";

		StringBuilder details = new StringBuilder();
		details.append(kind).append(" recording ");
		details.append(request.isSuccess() ? "saved" : "was not saved");
		details.append(" (").append(Math.round(request.getBytes() / 1024.0)).append(" KB");
		if (request.getParts() > 1) {
			details.append(", ").append(request.getParts()).append(" parts");
		}
		if (request.getAttempts() > 1) {
			// The attempt count is the signal that the candidate's connection
			// was struggling, which is worth knowing even when it succeeded in
			// the end.
			details.append(", ").append(request.getAttempts()).append(" attempts");
		}
		details.append(')');
		if (!request.isSuccess() && request.getFailureReason() != null && !request.getFailureReason().isBlank()) {
			details.append(": ").append(request.getFailureReason().trim());
		}

		try {
			proctoringEventRepository.save(ProctoringEvent.builder()
					.schedule(scheduleRepo.getReferenceById(scheduleId))
					.eventType(eventType)
					.details(details.toString())
					.build());
		} catch (Exception e) {
			// Reported, not thrown. The client is in its end-of-interview
			// flow and a failure to file the audit must not also cost the
			// candidate their completion.
			log.error("Failed to record the {} recording outcome for schedule {}", kind, scheduleId, e);
			return ResponseEntity.ok().build();
		}

		if (request.isSuccess()) {
			log.info("Schedule {}: {}", scheduleId, details);
		} else {
			log.warn("Schedule {}: {}", scheduleId, details);
		}
		return ResponseEntity.ok().build();
	}

	@Autowired
	private com.rightpath.repository.InterviewRecordingUploadRepository recordingUploadRepository;

	@Autowired
	private com.rightpath.service.AudioTranscriptionService audioTranscriptionService;

	/** Whisper refuses anything over 25 MB; this leaves a margin for the multipart framing. */
	private static final long MAX_ANSWER_AUDIO_BYTES = 24L * 1024 * 1024;

	/**
	 * A stretch of the candidate's answer, to be turned into text.
	 *
	 * <p>A file over HTTP rather than base64 over the socket, which takes about 200 KB a message and so forced
	 * the audio into pieces of a few seconds. A file here is cut by the browser at a natural pause, about every
	 * 20 to 40 seconds (the span the speech model reads at once), so an answer is a few ordered calls; the page
	 * joins the texts by {@code chunkIndex}. The text comes back on the interview's
	 * transcription topic, one message per chunk, with {@code done} set even when the chunk held no speech.</p>
	 */
	@PostMapping(value = "/voice/{scheduleId}/audio-chunk", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public ResponseEntity<Void> audioChunk(@PathVariable Long scheduleId, @RequestParam("audio") MultipartFile audio,
			@RequestParam(value = "chunkIndex", defaultValue = "0") int chunkIndex,
			@RequestParam(value = "sessionId", required = false) String sessionId,
			org.springframework.security.core.Authentication authentication) throws java.io.IOException {
		var owned = scheduleRepo.findByIdAndEmail(scheduleId, authentication.getName());
		if (owned.isEmpty()) {
			log.warn("Audio chunk refused: interview {} is not assigned to {}", scheduleId, authentication.getName());
			throw new org.springframework.security.access.AccessDeniedException(
					"Interview " + scheduleId + " is not assigned to the authenticated candidate");
		}
		// Only the window that opened the interview last may answer. Audio from a window that has been replaced is
		// refused, so two browsers cannot both feed answers into one interview. No id: a page from before the check.
		String active = owned.get().getActiveSessionId();
		if (sessionId != null && !sessionId.isBlank() && active != null && !active.equals(sessionId)) {
			log.warn("Audio chunk refused for interview {}: sent from a window that has been replaced", scheduleId);
			return ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT).build();
		}
		if (audio.isEmpty()) {
			throw new IllegalArgumentException("audio is required");
		}
		if (audio.getSize() > MAX_ANSWER_AUDIO_BYTES) {
			throw new IllegalArgumentException("The audio is larger than " + (MAX_ANSWER_AUDIO_BYTES / (1024 * 1024)) + " MB");
		}
		log.debug("Audio chunk {} ({} bytes) received for interview {}", chunkIndex, audio.getSize(), scheduleId);
		audioTranscriptionService.transcribeAsync(scheduleId, audio.getBytes(), chunkIndex);
		return ResponseEntity.accepted().build();
	}

	/** A few seconds of an answer in progress, checked only for being in English. */
	@PostMapping(value = "/voice/{scheduleId}/language-probe", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public ResponseEntity<Void> languageProbe(@PathVariable Long scheduleId, @RequestParam("audio") MultipartFile audio,
			@RequestParam(value = "sessionId", required = false) String sessionId,
			org.springframework.security.core.Authentication authentication) throws java.io.IOException {
		var owned = scheduleRepo.findByIdAndEmail(scheduleId, authentication.getName());
		if (owned.isEmpty()) {
			throw new org.springframework.security.access.AccessDeniedException(
					"Interview " + scheduleId + " is not assigned to the authenticated candidate");
		}
		String active = owned.get().getActiveSessionId();
		if (sessionId != null && !sessionId.isBlank() && active != null && !active.equals(sessionId)) {
			return ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT).build();
		}
		// A probe is seconds long; anything large is not one.
		if (audio.isEmpty() || audio.getSize() > 1024 * 1024) {
			throw new IllegalArgumentException("A short audio clip is required");
		}
		audioTranscriptionService.probeLanguageAsync(scheduleId, audio.getBytes());
		return ResponseEntity.accepted().build();
	}

	/**
	 * A playable link to one of an interview's recordings.
	 *
	 * <p>The schedule stores {@code s3://bucket/key}, which a browser cannot
	 * open — reviewers clicking "Camera" or "Shared screen" got a blank tab. A
	 * signed URL is returned rather than the bytes: a full interview's screen
	 * recording is far too large to pass through the application, and a video
	 * player needs range requests to seek.</p>
	 *
	 * @param kind {@code camera} for the webcam, {@code screen} for the shared screen
	 */
	@GetMapping("/{scheduleId}/recording")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<Map<String, Object>> getRecordingLink(@PathVariable Long scheduleId,
			@RequestParam(defaultValue = "camera") String kind,
			@RequestParam(defaultValue = "inline") String disposition,
			@RequestParam(defaultValue = "0") int part) {

		CandidateInterviewSchedule schedule = interviewService.getResultDetail(scheduleId);

		String recordingKind = "screen".equalsIgnoreCase(kind) ? "screen"
				: "mobile".equalsIgnoreCase(kind) ? "mobile" : "camera";
		boolean screen = recordingKind.equals("screen");
		String stored = screen ? schedule.getScreenRecordReferences()
				: recordingKind.equals("mobile") ? schedule.getMobileRecordReferences()
						: schedule.getRecordReferences();

		if (stored == null || stored.isBlank()) {
			log.warn("No {} recording stored for interview {}", recordingKind, scheduleId);
			// A 404 rather than an empty 200: "never recorded" is a different
			// thing from "here is a link to nothing", and the reviewer's screen
			// says which.
			throw new com.rightpath.exceptions.ResourceNotFoundException("No " + recordingKind
					+ " recording was stored for this interview.");
		}

		// A screen recording may be several files: sharing can stop and be
		// picked up again mid-interview, and each share is stored separately
		// because concatenated WebM plays only as far as the first boundary.
		// Older rows hold a single reference and split to a list of one, so
		// nothing recorded before this needs migrating.
		List<String> listed = Arrays.stream(stored.split("\\R"))
				.map(String::trim)
				.filter(ref -> !ref.isEmpty())
				.toList();

		// Only files this interview's own upload produced. Every recording is stored under
		// "interview-<id>/", so a reference pointing into another interview's folder is not one of its parts.
		// Showing it as "part 2" put a different interview's footage in this reviewer's player, under a message
		// saying the recording had stopped and restarted.
		String ownFolder = "/interview-" + scheduleId + "/";
		List<String> references = listed.stream()
				.filter(ref -> ("/" + ref).contains(ownFolder))
				.toList();
		if (references.size() != listed.size()) {
			log.warn("Interview {} lists {} {} recording part(s) stored under other interviews; they were left out: {}",
					scheduleId, listed.size() - references.size(), recordingKind,
					listed.stream().filter(ref -> !references.contains(ref)).toList());
		}
		if (references.isEmpty()) {
			throw new com.rightpath.exceptions.ResourceNotFoundException("No " + recordingKind
					+ " recording was stored for this interview.");
		}

		if (part < 0 || part >= references.size()) {
			throw new com.rightpath.exceptions.ResourceNotFoundException(
					"This interview has " + references.size() + " " + recordingKind
							+ " recording part(s); part " + (part + 1) + " does not exist.");
		}
		String reference = references.get(part);

		// The reference is only a string on a row; it says the upload was
		// *started*, not that anything landed. Signing without checking hands
		// the reviewer a player that cannot play and no reason why — the browser
		// reports "format not supported" whether the object is missing, empty or
		// genuinely corrupt. One HEAD turns all of that into a straight answer.
		long sizeBytes = storageService.objectSize(reference)
				.orElseThrow(() -> new com.rightpath.exceptions.ResourceNotFoundException(
						"The " + recordingKind + " recording for this interview was not saved. "
								+ "The upload did not complete, so there is nothing to play."));

		if (sizeBytes <= 0) {
			throw new com.rightpath.exceptions.ResourceNotFoundException(
					"The " + recordingKind + " recording for this interview is empty. "
							+ "The upload started but no data arrived.");
		}

		// Long enough to watch an hour-long interview through, short enough that
		// a copied link does not become a permanent public one.
		Duration ttl = Duration.ofHours(2);

		String url = "attachment".equalsIgnoreCase(disposition)
				? storageService.presignedDownloadUrl(reference,
						"interview-" + scheduleId + "-" + recordingKind
								+ (references.size() > 1 ? "-part" + (part + 1) : "") + ".webm", ttl)
				: storageService.presignedUrl(reference, ttl);

		// Size goes back with the link so the player can say how big the file is
		// — and so a suspiciously small recording is visible before someone
		// spends time deciding the player is broken.
		// `parts` goes back so the reviewer's player can offer the rest. Without
		// it a two-part recording looks like a short one that cuts off, and the
		// gap in the middle is exactly what a reviewer needs to notice.
		Map<String, Object> body = new java.util.HashMap<>();
		body.put("url", url);
		body.put("expiresInSeconds", ttl.toSeconds());
		body.put("sizeBytes", sizeBytes);
		body.put("part", part);
		body.put("parts", references.size());

		// When this recording was made, so a reviewer can tell which sitting it is. The upload's own start is
		// the moment this file began; older recordings have no such row and fall back to the interview's start.
		java.time.LocalDateTime recordedAt = recordingUploadRepository.findFirstByStoredReference(reference)
				.map(upload -> upload.getStartedAt())
				.orElse(schedule.getStartedAt());
		if (recordedAt != null) {
			// Bare UTC with the zone said outright, so the browser shows the reader's own clock.
			body.put("recordedAt", recordedAt + "Z");
		}
		return ResponseEntity.ok(body);
	}

	/**
	 * The full transcript of one interview, oldest turn first.
	 *
	 * <p>Projected rather than returned as entities: the entry's schedule is a
	 * lazy relation, and serialising it outside a transaction answered 500 for
	 * every interview — see {@link VoiceConversationEntryDTO}.</p>
	 */
	@GetMapping("/{scheduleId}/conversation")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<List<VoiceConversationEntryDTO>> getConversation(@PathVariable Long scheduleId) {
		List<VoiceConversationEntryDTO> transcript = voiceConversationEntryRepository
				.findByInterviewScheduleIdOrderByTimestampAsc(scheduleId)
				.stream()
				.map(VoiceConversationEntryDTO::from)
				.toList();
		return ResponseEntity.ok(transcript);
	}

	@GetMapping("/stats")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<InterviewStatsDTO> getInterviewStats(@RequestParam(required = false) String jobPrefix,
			@RequestParam(required = false) InterviewRound round) {
		// Same call the results list makes, so the summary cards can never
		// describe a different set of interviews than the table under them.
		List<CandidateInterviewSchedule> all = interviewService.getResults(jobPrefix, round);

		long total = all.size();
		long completed = all.stream().filter(s -> s.getAttemptStatus() == AttemptStatus.COMPLETED).count();
		long passed = all.stream().filter(s -> s.getInterviewResult() == InterviewResult.PASSED).count();
		double passRate = completed > 0 ? (double) passed / completed * 100 : 0;

		double avgScore = all.stream()
				.filter(s -> s.getEvaluationJson() != null && !s.getEvaluationJson().isBlank())
				.mapToDouble(s -> {
					try {
						// Extract overallScore from JSON
						String json = s.getEvaluationJson();
						int idx = json.indexOf("\"overallScore\"");
						if (idx < 0) return 0;
						String after = json.substring(idx + 15);
						// find the number
						StringBuilder num = new StringBuilder();
						for (char c : after.toCharArray()) {
							if (Character.isDigit(c) || c == '.') num.append(c);
							else if (num.length() > 0) break;
						}
						return num.length() > 0 ? Double.parseDouble(num.toString()) : 0;
					} catch (Exception e) {
						log.debug("Could not read overallScore for schedule {}", s.getId());
						return 0;
					}
				})
				.filter(score -> score > 0)
				.average()
				.orElse(0);

		double avgDuration = all.stream()
				.filter(s -> s.getStartedAt() != null && s.getEndedAt() != null)
				.mapToDouble(s -> Duration.between(s.getStartedAt(), s.getEndedAt()).toMinutes())
				.average()
				.orElse(0);

		return ResponseEntity.ok(InterviewStatsDTO.builder()
				.totalInterviews(total)
				.passRate(Math.round(passRate * 10.0) / 10.0)
				.avgScore(Math.round(avgScore * 10.0) / 10.0)
				.avgDurationMinutes(Math.round(avgDuration * 10.0) / 10.0)
				.build());
	}
	
	@PostMapping("/verification-session")
	public ResponseEntity<?> createVerificationSession() {

	    String sessionId = roomVerificationService.createSession();
	    log.info("Room verification session created");

	    return ResponseEntity.ok(
	            Map.of("sessionId", sessionId)
	    );	
	}

	@PostMapping(value = "/verify-room", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<?> verifyRoom(
	        @RequestParam String sessionId,
	        @RequestParam MultipartFile image
	) {

	    log.info("Room verification image received for session {}", sessionId);
	    roomVerificationService.verifyRoom(sessionId, image);

	    return ResponseEntity.ok().build();
	}

	@GetMapping("/verification-status")
	public ResponseEntity<?> verificationStatus(@RequestParam String sessionId) {

	    RoomVerificationSession session =
	            roomVerificationService.getStatus(sessionId);

	    return ResponseEntity.ok(
	            Map.of(
	                    "status", session.getStatus(),
	                    "reason", session.getReason()
	            )
	    );
	}
	
	@PostMapping(value = "/upload-interview-questions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<?> uploadInterviewQuestions(
	        @RequestParam String jobPrefix,
	        @RequestParam("file") MultipartFile file) {

	    log.info("Interview questions upload for job {}", jobPrefix);
	    interviewQuestionsService.uploadInterviewQuestions(jobPrefix, file);

	    return ResponseEntity.ok(
	            Map.of("message", "Interview questions uploaded successfully")
	    );
	}
	

	@GetMapping("/questions")
	@PreAuthorize("hasAuthority('INTERVIEW_START')")
	public ResponseEntity<?> getInterviewQuestions(@RequestParam String jobPrefix) {

	    String data = interviewQuestionsService.fetchInterviewQuestions(jobPrefix);

	    return ResponseEntity.ok(data);
	}

	
	
	@PostMapping("/update-questions/{jobPrefix}")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<?> updateInterviewQuestions(
	        @PathVariable String jobPrefix,
	        @RequestParam(required = false) List<String> categories,
	        @RequestParam(required = false) Integer totalQuestions) {

	    if (categories == null || categories.isEmpty()) {
	        categories = List.of("OOP", "ExceptionHandling", "Multithreading", "Collections",
	                "Java8", "JVM", "I_O", "Generics", "DesignPatterns", "JDBC");
	    }
	    if (totalQuestions == null || totalQuestions <= 0) {
	        totalQuestions = 100;
	    }
	    log.info("Interview question refresh for job {} ({} questions)", jobPrefix, totalQuestions);
	    interviewQuestionsService.updateInterviewQuestionsWithAI(jobPrefix, categories, totalQuestions);
	    return ResponseEntity.ok(Map.of("message", "Interview questions updated successfully"));
	}

	/**
	 * What a person decided about this interview, if anyone has looked at it.
	 *
	 * <p>204 rather than an empty object when nobody has: "not yet reviewed"
	 * and "reviewed, with nothing to say" are different states, and a screen
	 * showing the second when it means the first tells a reviewer their
	 * colleague has already been through it.</p>
	 */
	@GetMapping("/{scheduleId}/review")
	@PreAuthorize("hasAuthority('INTERVIEW_ASSIGN')")
	public ResponseEntity<InterviewReviewDTO> getReview(@PathVariable Long scheduleId) {
		return interviewReviewService.find(scheduleId)
				.map(InterviewReviewDTO::from)
				.map(ResponseEntity::ok)
				.orElseGet(() -> ResponseEntity.noContent().build());
	}

	/**
	 * Records a reviewer's notes, and their result if they are overturning it.
	 *
	 * <p>Behind INTERVIEW_REVIEW rather than the INTERVIEW_ASSIGN that guards
	 * reading: changing a finished result is the one action here that alters a
	 * hiring outcome after the fact, and it should be grantable separately from
	 * booking interviews and reading their scores.</p>
	 *
	 * <p>The reviewer is taken from the authenticated principal. A client-supplied
	 * author on a record of who overturned a decision records whoever the client
	 * said it was.</p>
	 */
	@PostMapping("/{scheduleId}/review")
	@PreAuthorize("hasAuthority('INTERVIEW_REVIEW')")
	public ResponseEntity<InterviewReviewDTO> saveReview(
			@PathVariable Long scheduleId,
			@RequestBody InterviewReviewRequest request) {

		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		String reviewer = (authentication == null || authentication.getName() == null)
				? "system"
				: authentication.getName();

		log.info("Interview {} review saved by {}", scheduleId, reviewer);
		InterviewReview saved = interviewReviewService.save(
				scheduleId,
				reviewer,
				request.getNotes(),
				request.getOverriddenResult(),
				request.getOverrideReason());

		return ResponseEntity.ok(InterviewReviewDTO.from(saved));
	}
}
