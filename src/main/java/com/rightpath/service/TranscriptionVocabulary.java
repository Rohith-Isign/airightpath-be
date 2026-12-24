package com.rightpath.service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.rightpath.entity.CandidateInterviewSchedule;
import com.rightpath.entity.VoiceConversationEntry;
import com.rightpath.enums.ConversationRole;
import com.rightpath.repository.CandidateInterviewScheduleRepository;
import com.rightpath.repository.VoiceConversationEntryRepository;
import com.rightpath.util.PromptPlaceholderResolver;
import com.rightpath.util.TechVocabulary;

/**
 * A short spelling reference for technical terms, prioritizing the current question.
 * Long resume/skill inventories can be echoed as words the candidate never spoke.
 */
@Component
public class TranscriptionVocabulary {

    private static final Logger log = LoggerFactory.getLogger(TranscriptionVocabulary.class);

    /** The speech model reads about the last 224 tokens of its hint; this keeps well inside that. */
    private static final int MAX_HINT_CHARS = 200;
    private static final int MAX_HINT_TERMS = 6;

    /** How long the question's terms are reused before the question is looked up again. */
    private static final long QUESTION_TTL_MS = 8_000;

    private final CandidateInterviewScheduleRepository scheduleRepo;
    private final VoiceConversationEntryRepository entryRepository;
    private final PromptPlaceholderResolver placeholderResolver;

    private final Map<Long, Set<String>> jobTerms = new ConcurrentHashMap<>();
    private final Map<Long, CachedQuestion> questionTerms = new ConcurrentHashMap<>();

    private record CachedQuestion(Set<String> terms, long at) {
    }

    public TranscriptionVocabulary(CandidateInterviewScheduleRepository scheduleRepo,
            VoiceConversationEntryRepository entryRepository, PromptPlaceholderResolver placeholderResolver,
            CandidateNameResolver nameResolver) {
        this.scheduleRepo = scheduleRepo;
        this.entryRepository = entryRepository;
        this.placeholderResolver = placeholderResolver;
    }

    /** The hint for a chunk of this interview, or null when there is nothing to hint. */
    public String hint(Long scheduleId) {
        if (scheduleId == null) {
            return null;
        }
        // The question's vocabulary comes first; never feed the recognizer an entire resume/skill list.
        Set<String> terms = new LinkedHashSet<>(questionTerms(scheduleId));
        terms.addAll(jobTerms(scheduleId));
        return spellingHint(terms);
    }

    static String spellingHint(Set<String> terms) {
        String prefix = "Spelling reference: ";
        StringBuilder hint = new StringBuilder(prefix);
        int included = 0;
        Set<String> seen = new LinkedHashSet<>();
        for (String term : terms) {
            String word = term.strip();
            if (word.isEmpty() || !seen.add(word.toLowerCase(java.util.Locale.ROOT))) continue;
            String next = (included > 0 ? ", " : "") + word;
            if (hint.length() + next.length() > MAX_HINT_CHARS) continue;
            hint.append(next);
            if (++included >= MAX_HINT_TERMS) break;
        }
        return included == 0 ? null : hint.toString();
    }

    /** Suspected prompt leakage: re-decode the audio without a hint, rather than deleting spoken words. */
    public static boolean echoesHint(String transcript, String hint) {
        if (transcript == null || hint == null) return false;
        String text = transcript.toLowerCase(java.util.Locale.ROOT);
        if (text.contains("spelling reference:") || text.contains("speaker's name is")
                || text.contains("a technical interview answer mentioning")) return true;
        String normalizedHint = " " + hint.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
        long listedTerms = java.util.Arrays.stream(text.split("[,;]"))
                .map(t -> t.replaceAll("[^a-z0-9]+", " ").trim())
                .filter(t -> !t.isEmpty() && normalizedHint.contains(" " + t + " "))
                .count();
        // "Spring Boot" or "dependency injection" by themselves can be real short answers.
        return listedTerms >= 3;
    }

    private Set<String> jobTerms(Long scheduleId) {
        return jobTerms.computeIfAbsent(scheduleId, id -> {
            try {
                CandidateInterviewSchedule schedule = scheduleRepo.findById(id).orElse(null);
                if (schedule == null) {
                    return Set.of();
                }
                String skills = placeholderResolver.resolveJobPlaceholders("{{skills}}", schedule.getJobPrefix());
                String text = placeholderResolver.resolveAllInterviewPlaceholders(
                        "{{skills}} {{jobDescription}} {{resumeSummary}}", schedule.getJobPrefix(),
                        schedule.getEmail(), schedule.getInterviewerName(), schedule.getEffectiveRound());
                Set<String> terms = new LinkedHashSet<>();
                // The job's own skill names first, as the job writes them.
                if (skills != null && !skills.contains("{{")) {
                    for (String skill : skills.split("[,;|\\n]")) {
                        if (!skill.isBlank() && skill.trim().length() <= 40) {
                            terms.add(skill.trim());
                        }
                    }
                }
                terms.addAll(TechVocabulary.termsIn(text));
                return terms;
            } catch (Exception e) {
                log.debug("No vocabulary for interview {}", id, e);
                return Set.of();
            }
        });
    }

    private Set<String> questionTerms(Long scheduleId) {
        CachedQuestion cached = questionTerms.get(scheduleId);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.at() < QUESTION_TTL_MS) {
            return cached.terms();
        }
        Set<String> terms = Set.of();
        try {
            List<VoiceConversationEntry> entries = entryRepository.findByInterviewScheduleIdOrderByTimestampAsc(
                    scheduleId);
            for (int i = entries.size() - 1; i >= 0; i--) {
                if (entries.get(i).getRole() == ConversationRole.INTERVIEWER) {
                    terms = TechVocabulary.termsIn(entries.get(i).getContent());
                    break;
                }
            }
        } catch (Exception e) {
            log.debug("No question terms for interview {}", scheduleId, e);
        }
        questionTerms.put(scheduleId, new CachedQuestion(terms, now));
        return terms;
    }
}
