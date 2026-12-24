package com.rightpath.controller;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.rightpath.service.OpenAiStreamingService;
import com.rightpath.service.TextToSpeechService;
import com.rightpath.util.TranscriptionResult;

class DemoInterviewControllerTest {

	private TextToSpeechService tts;
	private OpenAiStreamingService openAi;
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		tts = mock(TextToSpeechService.class);
		openAi = mock(OpenAiStreamingService.class);
		DemoInterviewController controller = new DemoInterviewController(tts, openAi);
		mvc = MockMvcBuilders.standaloneSetup(controller).build();
	}

	@Test
	void l2ScriptIncludesTheoryAndCodingTurnsAndCachesTts() throws Exception {
		when(tts.generateTTSBase64(anyString())).thenReturn("bW9jay1tcDM=");

		mvc.perform(get("/api/interview/demo/script").param("round", "L2_TECHNICAL").accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.round").value("L2_TECHNICAL"))
				.andExpect(jsonPath("$.questions", hasSize(2)))
				.andExpect(jsonPath("$.questions[0].isCoding").value(false))
				.andExpect(jsonPath("$.questions[1].isCoding").value(true))
				.andExpect(jsonPath("$.questions[0].audioBase64").value("bW9jay1tcDM="));

		mvc.perform(get("/api/interview/demo/script").param("round", "L2_TECHNICAL").accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk());

		verify(tts, times(2)).generateTTSBase64(anyString());
	}

	@Test
	void l3ScriptHasNoCodingTurn() throws Exception {
		when(tts.generateTTSBase64(anyString())).thenReturn(null);

		mvc.perform(get("/api/interview/demo/script").param("round", "L4_MANAGERIAL").accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.round").value("L4_MANAGERIAL"))
				.andExpect(jsonPath("$.questions", hasSize(2)))
				.andExpect(jsonPath("$.questions[0].isCoding").value(false))
				.andExpect(jsonPath("$.questions[1].isCoding").value(false));
	}

	@Test
	void transcribeReturnsTranscriptWithoutPersistingAnything() throws Exception {
		byte[] audio = "fake-webm-audio".getBytes(StandardCharsets.UTF_8);
		when(openAi.transcribe(eq(audio), eq("demo.webm")))
				.thenReturn(new TranscriptionResult("I use Java and Spring Boot.", 3.2, List.of()));
		when(openAi.detectLanguage(any(), anyString())).thenReturn(Optional.empty());

		mvc.perform(multipart("/api/interview/demo/transcribe")
				.file(new MockMultipartFile("audio", "demo.webm", "audio/webm", audio))
				.accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.transcript").value("I use Java and Spring Boot."))
				.andExpect(jsonPath("$.empty").value(false));
	}
}
