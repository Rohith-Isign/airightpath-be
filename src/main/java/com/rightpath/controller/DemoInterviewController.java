package com.rightpath.controller;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.rightpath.enums.InterviewRound;
import com.rightpath.service.OpenAiStreamingService;
import com.rightpath.service.TextToSpeechService;
import com.rightpath.util.TranscriptionResult;

/**
 * Stateless practice endpoints for the pre-interview demo.
 *
 * <p>Serves fixed round-specific scripts (with cached TTS audio) and transcribes
 * practice clips through Whisper without creating or mutating any interview
 * schedule, transcript row, proctoring event, or S3 recording.</p>
 */
@RestController
@RequestMapping("/api/interview/demo")
public class DemoInterviewController {

	private static final Logger log = LoggerFactory.getLogger(DemoInterviewController.class);

	private static final long MAX_DEMO_AUDIO_BYTES = 10L * 1024 * 1024;

	private record DemoQuestionSpec(int index, String tag, boolean isCoding, String text) {
	}

	private static final List<DemoQuestionSpec> L2_QUESTIONS = List.of(
			new DemoQuestionSpec(
					0,
					"THEORY",
					false,
					"Welcome to the L2 Technical demo interview. Nothing here is scored or recorded. "
							+ "Let's test your speaker and microphone: in two or three sentences, tell me which "
							+ "programming language or technology you are most comfortable with and why."),
			new DemoQuestionSpec(
					1,
					"CODING",
					true,
					"Great, your voice came through! In your L2 interview, coding questions open the Coding Notepad "
							+ "below. Try typing a short function or pseudocode to reverse a string, optionally "
							+ "explain your approach out loud, and press Submit."));

	private static final List<DemoQuestionSpec> L3_QUESTIONS = List.of(
			new DemoQuestionSpec(
					0,
					"THEORY",
					false,
					"Welcome to the L3 Advanced Technical demo interview. Nothing here is scored or recorded. "
							+ "Let's test your speaker and microphone: in two or three sentences, describe a "
							+ "technically difficult problem you solved and the trade-offs you weighed."),
			new DemoQuestionSpec(
					1,
					"CODING",
					true,
					"Thank you! The L3 round goes deeper than L2, with expert-level and coding questions based on "
							+ "the job. Try typing a short function or pseudocode to detect a cycle in a linked "
							+ "list, optionally explain your approach out loud, and press Submit."));

	private static final List<DemoQuestionSpec> L4_QUESTIONS = List.of(
			new DemoQuestionSpec(
					0,
					"NON-TECH",
					false,
					"Welcome to the L4 Managerial demo interview. Nothing here is scored or recorded. "
							+ "Let's check your speaker and microphone: in two or three sentences, tell me about "
							+ "a recent project or achievement you enjoyed working on."),
			new DemoQuestionSpec(
					1,
					"NON-TECH",
					false,
					"Thank you! In the L4 round, questions focus on real situations using the STAR format — "
							+ "Situation, Task, Action, and Result. For practice, briefly share one challenge you "
							+ "faced in a team and how you handled it."));

	private final TextToSpeechService textToSpeechService;
	private final OpenAiStreamingService openAiStreamingService;
	private final Map<String, String> ttsCache = new ConcurrentHashMap<>();

	public DemoInterviewController(
			TextToSpeechService textToSpeechService,
			OpenAiStreamingService openAiStreamingService) {
		this.textToSpeechService = textToSpeechService;
		this.openAiStreamingService = openAiStreamingService;
	}

	/**
	 * Returns the fixed 2-step practice script and cached TTS audio for the requested round.
	 */
	@GetMapping(value = "/script", produces = MediaType.APPLICATION_JSON_VALUE)
	@PreAuthorize("hasAuthority('INTERVIEW_START')")
	public ResponseEntity<Map<String, Object>> getDemoScript(
			@RequestParam(required = false) InterviewRound round) {
		InterviewRound effectiveRound = InterviewRound.orDefault(round);
		List<DemoQuestionSpec> specs = switch (effectiveRound) {
			case L3_ADVANCED_TECHNICAL -> L3_QUESTIONS;
			case L4_MANAGERIAL -> L4_QUESTIONS;
			default -> L2_QUESTIONS;
		};

		List<Map<String, Object>> questions = specs.stream()
				.map(spec -> {
					String audioBase64 = resolveTts(effectiveRound, spec);
					Map<String, Object> item = new java.util.LinkedHashMap<>();
					item.put("index", spec.index());
					item.put("tag", spec.tag());
					item.put("isCoding", spec.isCoding());
					item.put("text", spec.text());
					item.put("audioBase64", audioBase64);
					return item;
				})
				.toList();

		return ResponseEntity.ok(Map.of(
				"round", effectiveRound.name(),
				"roundLabel", effectiveRound.getDisplayName(),
				"interviewerName", "Sarah",
				"questions", questions));
	}

	/**
	 * Transcribes a practice voice clip so the candidate can verify their mic and Whisper output.
	 */
	@PostMapping(value = "/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
	@PreAuthorize("hasAuthority('INTERVIEW_ANSWER')")
	public ResponseEntity<Map<String, Object>> transcribeDemoAudio(
			@RequestParam("audio") MultipartFile audio) throws IOException {
		if (audio == null || audio.isEmpty()) {
			throw new IllegalArgumentException("audio is required");
		}
		if (audio.getSize() > MAX_DEMO_AUDIO_BYTES) {
			throw new IllegalArgumentException(
					"The demo audio must be smaller than " + (MAX_DEMO_AUDIO_BYTES / (1024 * 1024)) + " MB");
		}

		byte[] bytes = audio.getBytes();
		TranscriptionResult result = openAiStreamingService.transcribe(bytes, "demo.webm");
		String transcript = result != null && result.getText() != null ? result.getText().trim() : "";
		double duration = result != null ? result.getDuration() : 0.0;

		String foreignLanguage = null;
		try {
			Optional<String[]> detected = openAiStreamingService.detectLanguage(bytes, "demo.webm");
			if (detected.isPresent()) {
				String lang = detected.get()[0];
				if (lang != null && !lang.isBlank() && !lang.toLowerCase().startsWith("en")) {
					foreignLanguage = lang;
				}
			}
		} catch (Exception e) {
			log.debug("Demo language check skipped: {}", e.getMessage());
		}

		Map<String, Object> response = new java.util.LinkedHashMap<>();
		response.put("transcript", transcript);
		response.put("durationSeconds", duration);
		response.put("empty", transcript.isBlank());
		if (foreignLanguage != null) {
			response.put("foreignLanguage", foreignLanguage);
		}
		return ResponseEntity.ok(response);
	}

	private String resolveTts(InterviewRound round, DemoQuestionSpec spec) {
		String key = round.name() + ":" + spec.index();
		String cached = ttsCache.get(key);
		if (cached != null) {
			return cached;
		}
		try {
			String generated = textToSpeechService.generateTTSBase64(spec.text());
			if (generated != null && !generated.isBlank()) {
				ttsCache.put(key, generated);
				return generated;
			}
		} catch (Exception e) {
			log.debug("Demo TTS fallback to browser speech for {}: {}", key, e.getMessage());
		}
		return null;
	}
}
