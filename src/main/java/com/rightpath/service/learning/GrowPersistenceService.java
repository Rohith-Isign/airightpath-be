package com.rightpath.service.learning;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.type.TypeReference;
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

/**
 * Persists Grammar Studio progress and unscored Grow voice/doubt logs
 * (Speak with AI transcripts and AI Professor side doubts) in the database so
 * progress survives browser clears/device switches and is readable by admins.
 */
@Service
public class GrowPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(GrowPersistenceService.class);
    private static final int MAX_GRAMMAR_TOPICS = 200;
    private static final int MAX_VOICE_MESSAGES = 120;
    private static final int MAX_SCOPE_LENGTH = 80;

    private final GrammarProgressRepository grammarRepository;
    private final GrowVoiceLogRepository voiceLogRepository;
    private final LearningEntitlementService entitlements;
    private final ObjectMapper mapper;

    public GrowPersistenceService(GrammarProgressRepository grammarRepository,
            GrowVoiceLogRepository voiceLogRepository,
            LearningEntitlementService entitlements,
            ObjectMapper mapper) {
        this.grammarRepository = grammarRepository;
        this.voiceLogRepository = voiceLogRepository;
        this.entitlements = entitlements;
        this.mapper = mapper;
    }

    // ── Grammar Studio Progress ───────────────────────────────────────────

    @Transactional(readOnly = true)
    public GrammarProgressView getGrammarProgress(String email) {
        entitlements.require(email, LearningTier.GROW);
        return grammarForAdmin(email);
    }

    @Transactional(readOnly = true)
    public GrammarProgressView grammarForAdmin(String email) {
        return grammarRepository.findByCandidateEmailIgnoreCase(email)
                .map(this::toGrammarView)
                .orElseGet(() -> new GrammarProgressView(0, 0, List.of(), List.of(), Map.of(), null));
    }

    @Transactional
    public GrammarProgressView saveGrammarProgress(String email, GrammarProgressUpdateRequest request) {
        entitlements.require(email, LearningTier.GROW);
        String normalizedEmail = email.trim().toLowerCase();

        GrammarProgress row = grammarRepository.findByCandidateEmailIgnoreCase(normalizedEmail)
                .orElseGet(() -> {
                    GrammarProgress fresh = new GrammarProgress();
                    fresh.setCandidateEmail(normalizedEmail);
                    return fresh;
                });

        if (request.points() != null) {
            row.setPoints(Math.max(0, Math.min(10000, request.points())));
        }
        if (request.streak() != null) {
            row.setStreak(Math.max(0, Math.min(1000, request.streak())));
        }
        if (request.readTopicIds() != null) {
            row.setReadTopicIdsJson(writeJson(sanitizeStringList(request.readTopicIds(), MAX_GRAMMAR_TOPICS), "[]"));
        }
        if (request.masteredTopicIds() != null) {
            row.setMasteredTopicIdsJson(
                    writeJson(sanitizeStringList(request.masteredTopicIds(), MAX_GRAMMAR_TOPICS), "[]"));
        }
        if (request.bestScoreByTopic() != null) {
            row.setBestScoresJson(writeJson(sanitizeScores(request.bestScoreByTopic()), "{}"));
        }
        row.setUpdatedAt(LocalDateTime.now());
        return toGrammarView(grammarRepository.save(row));
    }

    // ── Unscored Grow Voice & Doubt Logs ──────────────────────────────────

    @Transactional(readOnly = true)
    public GrowVoiceLogView getVoiceLog(String email, String scopeKey) {
        entitlements.require(email, LearningTier.GROW);
        String scope = sanitizeScope(scopeKey);
        return voiceLogRepository.findByCandidateEmailIgnoreCaseAndScopeKey(email, scope)
                .map(this::toVoiceLogView)
                .orElseGet(() -> new GrowVoiceLogView(scope, List.of(), null));
    }

    @Transactional
    public GrowVoiceLogView saveVoiceLog(String email, String scopeKey, GrowVoiceLogUpdateRequest request) {
        entitlements.require(email, LearningTier.GROW);
        String normalizedEmail = email.trim().toLowerCase();
        String scope = sanitizeScope(scopeKey);

        GrowVoiceLog row = voiceLogRepository.findByCandidateEmailIgnoreCaseAndScopeKey(normalizedEmail, scope)
                .orElseGet(() -> {
                    GrowVoiceLog fresh = new GrowVoiceLog();
                    fresh.setCandidateEmail(normalizedEmail);
                    fresh.setScopeKey(scope);
                    return fresh;
                });

        List<GrowVoiceLogEntry> cleaned = sanitizeMessages(request.messages());
        row.setMessagesJson(writeJson(cleaned, "[]"));
        row.setUpdatedAt(LocalDateTime.now());
        return toVoiceLogView(voiceLogRepository.save(row));
    }

    private String sanitizeScope(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("scopeKey is required");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_SCOPE_LENGTH) {
            throw new IllegalArgumentException("scopeKey is too long");
        }
        return trimmed;
    }

    private List<String> sanitizeStringList(List<String> raw, int max) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String item : raw) {
            if (set.size() >= max) {
                break;
            }
            if (item == null) {
                continue;
            }
            String clean = item.trim();
            if (!clean.isEmpty() && clean.length() <= 80) {
                set.add(clean);
            }
        }
        return new ArrayList<>(set);
    }

    private Map<String, Integer> sanitizeScores(Map<String, Integer> raw) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (var entry : raw.entrySet()) {
            if (out.size() >= MAX_GRAMMAR_TOPICS) {
                break;
            }
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            String key = entry.getKey().trim();
            if (!key.isEmpty() && key.length() <= 80) {
                int score = Math.max(0, Math.min(100, entry.getValue()));
                out.put(key, score);
            }
        }
        return out;
    }

    private List<GrowVoiceLogEntry> sanitizeMessages(List<GrowVoiceLogEntry> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        int start = Math.max(0, raw.size() - MAX_VOICE_MESSAGES);
        List<GrowVoiceLogEntry> out = new ArrayList<>();
        for (int i = start; i < raw.size(); i++) {
            GrowVoiceLogEntry m = raw.get(i);
            if (m == null || m.id() == null || m.role() == null || m.content() == null) {
                continue;
            }
            String role = "professor".equalsIgnoreCase(m.role().trim()) ? "professor" : "candidate";
            String content = m.content().trim();
            if (content.isEmpty()) {
                continue;
            }
            out.add(new GrowVoiceLogEntry(
                    truncate(m.id().trim(), 80),
                    role,
                    truncate(content, 8000),
                    m.createdAt() != null ? truncate(m.createdAt().trim(), 40) : null));
        }
        return out;
    }

    private GrammarProgressView toGrammarView(GrammarProgress row) {
        return new GrammarProgressView(
                row.getPoints(),
                row.getStreak(),
                readJson(row.getReadTopicIdsJson(), new TypeReference<List<String>>() {
                }, List.of()),
                readJson(row.getMasteredTopicIdsJson(), new TypeReference<List<String>>() {
                }, List.of()),
                readJson(row.getBestScoresJson(), new TypeReference<Map<String, Integer>>() {
                }, Map.of()),
                row.getUpdatedAt());
    }

    private GrowVoiceLogView toVoiceLogView(GrowVoiceLog row) {
        return new GrowVoiceLogView(
                row.getScopeKey(),
                readJson(row.getMessagesJson(), new TypeReference<List<GrowVoiceLogEntry>>() {
                }, List.of()),
                row.getUpdatedAt());
    }

    private <T> T readJson(String json, TypeReference<T> ref, T fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            return mapper.readValue(json, ref);
        } catch (Exception e) {
            log.debug("Ignoring malformed JSON in GrowPersistenceService: {}", e.getMessage());
            return fallback;
        }
    }

    private String writeJson(Object value, String fallback) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("Failed to serialize Grow persistence state: {}", e.getMessage());
            return fallback;
        }
    }

    private String truncate(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
