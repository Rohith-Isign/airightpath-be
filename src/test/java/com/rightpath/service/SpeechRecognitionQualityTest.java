package com.rightpath.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.service.state.InMemorySharedStateStore;
import com.rightpath.util.TranscriptionResult;

class SpeechRecognitionQualityTest {
    @Test
    void hintsAreShortSpellingReferencesAndNeverDeleteShortTechnicalAnswers() {
        String hint = TranscriptionVocabulary.spellingHint(new LinkedHashSet<>(
                List.of("Spring Boot", "Maven", "Gradle", "Java", "java", "SQL", "REST", "React", "Docker")));
        assertTrue(hint.length() <= 200);
        assertFalse(hint.contains("React"));
        assertFalse(hint.contains("answer mentioning"));
        assertFalse(TranscriptionVocabulary.echoesHint("Spring Boot", hint));
        assertFalse(TranscriptionVocabulary.echoesHint("I use Maven for dependency management.", hint));
        assertTrue(TranscriptionVocabulary.echoesHint(
                "I use Spring Boot. Java, Maven, Gradle, SQL, REST.", hint));
    }

    @Test
    void suspectedGlossaryLeakIsDecodedAgainFromAudioInsteadOfPublishedOrDiscarded() {
        var ai = mock(OpenAiStreamingService.class);
        var ws = mock(SimpMessagingTemplate.class);
        var vocabulary = mock(TranscriptionVocabulary.class);
        var service = new AudioTranscriptionService(ai, ws, new InMemorySharedStateStore());
        ReflectionTestUtils.setField(service, "detectLanguage", false);
        ReflectionTestUtils.setField(service, "vocabulary", vocabulary);
        String hint = "Spelling reference: Java, Spring Boot, Maven, Gradle";
        when(vocabulary.hint(1L)).thenReturn(hint);
        byte[] audio = new byte[3000];
        when(ai.transcribe(audio, "chunk_0.webm", hint))
                .thenReturn(new TranscriptionResult("I use Maven. Java, Spring Boot, Maven, Gradle.", 5, List.of()));
        when(ai.transcribe(audio, "chunk_0.webm", null))
                .thenReturn(new TranscriptionResult("I use Maven for dependency management.", 5, List.of()));
        service.transcribeAsync(1L, audio, 0);
        verify(ai).transcribe(audio, "chunk_0.webm", null);
        verify(ws).convertAndSend(eq("/topic/interview/1/transcription"), argThat((Map<String, Object> msg) ->
                "I use Maven for dependency management.".equals(msg.get("text"))));
    }

    @Test
    void shortAnswerCanBeRepeatedForANewQuestion() {
        var ai = mock(OpenAiStreamingService.class);
        var ws = mock(SimpMessagingTemplate.class);
        var service = new AudioTranscriptionService(ai, ws, new InMemorySharedStateStore());
        ReflectionTestUtils.setField(service, "detectLanguage", false);
        byte[] audio = new byte[3000];
        when(ai.transcribe(audio, "chunk_0.webm", null))
                .thenReturn(new TranscriptionResult("Spring Boot", 2, List.of()));
        service.transcribeAsync(1L, audio, 0);
        service.transcribeAsync(1L, audio, 0);
        verify(ws, times(2)).convertAndSend(eq("/topic/interview/1/transcription"), any(Map.class));
    }

    @Test
    void indianEnglishInAnotherScriptNeedsConfirmationBeforeAlerting() {
        var ai = mock(OpenAiStreamingService.class);
        var service = new AudioTranscriptionService(ai, mock(SimpMessagingTemplate.class),
                new InMemorySharedStateStore());
        String detected = "\u0c38\u0c4d\u0c2a\u0c4d\u0c30\u0c3f\u0c02\u0c17\u0c4d \u0c2c\u0c42\u0c1f\u0c4d";
        when(ai.confirmNotEnglish(anyString(), eq(detected), anyString())).thenReturn(false);
        assertFalse(service.confirmedOtherLanguage(detected, "Spring Boot"));
        when(ai.confirmNotEnglish(anyString(), eq(detected), anyString())).thenReturn(true);
        assertTrue(service.confirmedOtherLanguage(detected, ""));
    }

    @Test
    void failedOrAmbiguousConfirmationNeverMeansNonEnglish() {
        var ai = mock(OpenAiStreamingService.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(ai, "objectMapper", new ObjectMapper());
        for (String response : List.of("", "not json", "{}", "{\"spoken\":\"uncertain\"}", "{\"spoken\":\"english\"}")) {
            doReturn(response).when(ai).chatCompletion(anyList(), anyInt(), anyDouble(), anyBoolean(), any());
            assertFalse(ai.confirmNotEnglish("Telugu", "ambiguous speech", "Spring Boot"));
        }
        doReturn("{\"spoken\":\"other\"}").when(ai)
                .chatCompletion(anyList(), anyInt(), anyDouble(), anyBoolean(), any());
        assertTrue(ai.confirmNotEnglish("Telugu", "confirmed non-English speech", ""));
    }
}
