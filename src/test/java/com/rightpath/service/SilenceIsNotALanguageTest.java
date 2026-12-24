package com.rightpath.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A candidate in a silent room was told their answer "sounded like Telugu": on silence the language check invents a
 * sentence in another script. A chunk's language now counts only when its English transcript held real words.
 */
class SilenceIsNotALanguageTest {

    @Test
    void silenceAndStockFillersAreNotSpeech() {
        assertFalse(AudioTranscriptionService.hasSpeech(null));
        assertFalse(AudioTranscriptionService.hasSpeech(""));
        assertFalse(AudioTranscriptionService.hasSpeech("   "));
        assertFalse(AudioTranscriptionService.hasSpeech("you"));
        assertFalse(AudioTranscriptionService.hasSpeech("Thank you."));
        assertFalse(AudioTranscriptionService.hasSpeech("Thanks for watching!"));
        assertFalse(AudioTranscriptionService.hasSpeech("..."));
    }

    @Test
    void anActualAnswerIsSpeech() {
        assertTrue(AudioTranscriptionService.hasSpeech("My name is Praveen"));
        assertTrue(AudioTranscriptionService.hasSpeech("Dependency injection"));
        assertTrue(AudioTranscriptionService.hasSpeech("H E L L O"));
    }

    @Test
    void anAnswerIsNotJudgedWhileItsLanguageCheckIsStillRunning() throws Exception {
        var state = new com.rightpath.service.state.InMemorySharedStateStore();
        var ttl = java.time.Duration.ofMinutes(1);
        state.increment(AudioTranscriptionService.languageStartedKey(1L, "0"), ttl);

        var waiting = java.util.concurrent.CompletableFuture.runAsync(() -> AudioTranscriptionService
                .awaitLanguageChecks(state, 1L, java.time.Duration.ofSeconds(10)));
        Thread.sleep(300);
        assertFalse(waiting.isDone());

        state.increment(AudioTranscriptionService.languageFinishedKey(1L, "0"), ttl);
        waiting.get(2, java.util.concurrent.TimeUnit.SECONDS);
    }

    @Test
    void anotherLanguageWithNoTranscriptIsNamedOnlyWhenClearlySpoken() {
        String telugu = "నా పేరు ప్రవీణ్ నేను ఇంజనీర్";
        assertTrue(AudioTranscriptionService.clearlyForeign(new String[] {"telugu", telugu, "clear"}));
        assertFalse(AudioTranscriptionService.clearlyForeign(new String[] {"telugu", telugu, "unclear"}));
        assertFalse(AudioTranscriptionService.clearlyForeign(new String[] {"telugu", "ధన్యవాదాలు అందరికీ", "clear"}));
        assertFalse(AudioTranscriptionService.clearlyForeign(new String[] {"english", "my name is Praveen", "clear"}));
    }

    @Test
    void aNewRecordingStartsWithNothingHeard() {
        var state = new com.rightpath.service.state.InMemorySharedStateStore();
        var ttl = java.time.Duration.ofMinutes(1);
        state.increment(AudioTranscriptionService.languageTotalKey(1L), ttl);
        state.increment(AudioTranscriptionService.languageForeignKey(1L), ttl);
        state.setIfAbsent(AudioTranscriptionService.languageWarnedKey(1L), "1", ttl);

        AudioTranscriptionService.resetLanguageCheck(state, 1L);

        assertTrue(state.get(AudioTranscriptionService.languageTotalKey(1L)).isEmpty());
        assertTrue(state.get(AudioTranscriptionService.languageForeignKey(1L)).isEmpty());
        assertTrue(state.get(AudioTranscriptionService.languageWarnedKey(1L)).isEmpty());
        assertTrue(state.get(AudioTranscriptionService.languageGenerationKey(1L)).isPresent());
    }

    @Test
    void evenOneWordOfAnotherLanguageIsNoticed() {
        assertTrue(AudioTranscriptionService.containsOtherLanguage("A for loop is used అంటే to repeat code"));
        // "matlab" also names a programming environment; text alone cannot classify it as Hindi.
        assertFalse(AudioTranscriptionService.containsOtherLanguage("I used it, matlab, to repeat code"));
        assertTrue(AudioTranscriptionService.containsOtherLanguage("I used it, kyunki, to repeat code"));
        assertFalse(AudioTranscriptionService.containsOtherLanguage("A for loop is used to repeat code, Sai."));
        assertFalse(AudioTranscriptionService.containsOtherLanguage(""));
    }

    @Test
    void foreignTextStillNeedsTheTranscriptToHaveWords() {
        // The check that flags Telugu is unchanged; it is only no longer reached for an empty chunk.
        assertTrue(AudioTranscriptionService.looksForeign("telugu", "నా పేరు ప్రవీణ్ నేను ఇంజనీర్"));
        assertFalse(AudioTranscriptionService.looksForeign("english", "my name is Praveen"));
    }
}
