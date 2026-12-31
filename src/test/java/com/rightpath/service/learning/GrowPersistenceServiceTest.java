package com.rightpath.service.learning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.dto.learning.LearningDtos.GrammarProgressUpdateRequest;
import com.rightpath.dto.learning.LearningDtos.GrammarProgressView;
import com.rightpath.dto.learning.LearningDtos.GrowVoiceLogEntry;
import com.rightpath.dto.learning.LearningDtos.GrowVoiceLogUpdateRequest;
import com.rightpath.dto.learning.LearningDtos.GrowVoiceLogView;
import com.rightpath.entity.learning.GrammarProgress;
import com.rightpath.entity.learning.GrowVoiceLog;
import com.rightpath.enums.LearningTier;
import com.rightpath.repository.learning.GrammarProgressRepository;
import com.rightpath.repository.learning.GrowVoiceLogRepository;

@ExtendWith(MockitoExtension.class)
class GrowPersistenceServiceTest {

    @Mock
    private GrammarProgressRepository grammarRepository;
    @Mock
    private GrowVoiceLogRepository voiceLogRepository;
    @Mock
    private LearningEntitlementService entitlements;

    private GrowPersistenceService service;

    @BeforeEach
    void setUp() {
        service = new GrowPersistenceService(grammarRepository, voiceLogRepository, entitlements, new ObjectMapper());
    }

    @Test
    void saveGrammarProgressClampsScoresAndDeduplicatesTopics() {
        when(grammarRepository.findByCandidateEmailIgnoreCase("user@example.com")).thenReturn(Optional.empty());
        when(grammarRepository.save(any(GrammarProgress.class))).thenAnswer(inv -> inv.getArgument(0));

        GrammarProgressView saved = service.saveGrammarProgress("user@example.com", new GrammarProgressUpdateRequest(
                3, 2,
                List.of("parts-of-speech", "parts-of-speech", "articles"),
                List.of("parts-of-speech"),
                Map.of("parts-of-speech", 140, "articles", -10)));

        verify(entitlements).require("user@example.com", LearningTier.GROW);
        assertEquals(3, saved.points());
        assertEquals(2, saved.streak());
        assertEquals(List.of("parts-of-speech", "articles"), saved.readTopicIds());
        assertEquals(100, saved.bestScoreByTopic().get("parts-of-speech"));
        assertEquals(0, saved.bestScoreByTopic().get("articles"));
    }

    @Test
    void saveVoiceLogNormalizesRoleAndPersistsMessages() {
        when(voiceLogRepository.findByCandidateEmailIgnoreCaseAndScopeKey("user@example.com", "speak"))
                .thenReturn(Optional.empty());
        when(voiceLogRepository.save(any(GrowVoiceLog.class))).thenAnswer(inv -> inv.getArgument(0));

        GrowVoiceLogView saved = service.saveVoiceLog("user@example.com", "speak", new GrowVoiceLogUpdateRequest(List.of(
                new GrowVoiceLogEntry("m1", "candidate", "Hello Aria", "2026-12-31T10:00:00Z"),
                new GrowVoiceLogEntry("m2", "PROFESSOR", "Hi! How can I help?", "2026-12-31T10:00:02Z"))));

        verify(entitlements).require("user@example.com", LearningTier.GROW);
        assertEquals("speak", saved.scopeKey());
        assertEquals(2, saved.messages().size());
        assertEquals("candidate", saved.messages().get(0).role());
        assertEquals("professor", saved.messages().get(1).role());
        assertTrue(saved.updatedAt() != null);
    }
}
