package com.rightpath.service.learning;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.rightpath.dto.learning.LearningDtos.ProfessorSessionView;
import com.rightpath.dto.learning.LearningDtos.ProfessorTurn;
import com.rightpath.dto.learning.LearningDtos.SpeakTurn;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.entity.learning.ProfessorSession;
import com.rightpath.enums.LearningTier;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.learning.ProfessorSessionRepository;

/**
 * Grow: the AI Professor, a one-to-one coaching conversation on one topic.
 *
 * <p>Each exchange is explain → ask → listen → feed back → adapt. The professor
 * judges every answer as NEEDS_REVIEW, DEVELOPING or STRONG and steers the next
 * step by it: a weak answer gets a simpler explanation and the same idea asked
 * again, a strong one moves to a harder or more applied question.</p>
 *
 * <p>Business rules:</p>
 * <ul>
 *   <li><b>GROW tier.</b> Every call checks it.</li>
 *   <li><b>One active session per topic.</b> Starting again on a topic with a
 *       session still open resumes it, so a refresh never forks the conversation.</li>
 *   <li><b>Mastery is computed, not asked for.</b> The session's mastery score is
 *       the average of the per-answer judgements (STRONG 90, DEVELOPING 60,
 *       NEEDS_REVIEW 30), so it moves only with the answers actually given. The
 *       model writes the summary in words; it does not pick the number.</li>
 *   <li><b>Bounded length.</b> After {@link #MAX_ANSWERS} answers the professor
 *       wraps up and the session must be ended; long sessions stop teaching and
 *       start costing.</li>
 * </ul>
 */
@Service
public class ProfessorService {

    private static final Logger log = LoggerFactory.getLogger(ProfessorService.class);

    static final int MAX_ANSWERS = 15;
    private static final int TIMEOUT_SECONDS = 60;
    private static final int HISTORY_TURNS = 12;

    private final ProfessorSessionRepository sessionRepository;
    private final LearningPlanService planService;
    private final LearningEntitlementService entitlements;
    private final LearningAi ai;
    private final TransactionTemplate tx;

    public ProfessorService(ProfessorSessionRepository sessionRepository, LearningPlanService planService,
            LearningEntitlementService entitlements, LearningAi ai, TransactionTemplate tx) {
        this.sessionRepository = sessionRepository;
        this.planService = planService;
        this.entitlements = entitlements;
        this.ai = ai;
        this.tx = tx;
    }

    /** Opens a session on a topic, or resumes the one already open there. */
    public ProfessorSessionView start(String email, String topicId) {
        return start(email, topicId, null);
    }

    /** Opens a session on a topic in the requested language, or resumes the one already open there. */
    public ProfessorSessionView start(String email, String topicId, String language) {
        return start(email, topicId, language, null);
    }

    /** Opens a session on a topic with optional language and difficulty level, or resumes the one already open there. */
    public ProfessorSessionView start(String email, String topicId, String language, String difficulty) {
        entitlements.require(email, LearningTier.GROW);
        LearningTopic topic = tx.execute(s -> planService.ownTopic(email, topicId));

        var open = tx.execute(s -> sessionRepository.findByCandidateEmailIgnoreCaseOrderByStartedAtDesc(email).stream()
                .filter(x -> ProfessorSession.ACTIVE.equals(x.getStatus()) && topicId.equals(x.getTopicKey()))
                .findFirst());
        if (open.isPresent()) {
            return toView(open.get());
        }

        String prompt = """
                You are the AI Professor: a warm, expert one-to-one coach guiding a student step by step.
                Topic: "%s" (skill: %s). Objectives: %s
                What this candidate's interview showed they need: %s
                %s%s
                We teach this concept in 5 interactive steps:
                Step 1: Core Idea & Why It Matters
                Step 2: Real-World / Code Example
                Step 3: Common Mistakes & Interview Traps
                Step 4: Quick Understanding Check
                Step 5: Apply in an Interview Scenario

                Start with **Step 1 (Core Idea)**:
                Greet the candidate in one warm sentence, briefly outline what we will cover step by step,
                explain the single most important idea of this topic in simple terms with one tiny analogy (under 110 words),
                and end with ONE easy interactive question checking whether it clicks before moving to Step 2.
                Speak naturally as in a live voice conversation; avoid awkward markdown bullets.
                JSON shape: {"content":"<your opening Step 1 message ending with the question>"}
                """.formatted(topic.getTitle(), topic.getSkillName(),
                String.join("; ", planService.objectives(topic)),
                topic.getEvidence() == null ? "general gap" : topic.getEvidence(),
                languageInstruction(language),
                difficultyInstruction(difficulty, null));
        String opening = LearningAi.text(ai.askJson(prompt, TIMEOUT_SECONDS), "content",
                "Let's work on " + topic.getTitle() + ". In your own words, what do you already know about it?");

        return tx.execute(s -> {
            ProfessorSession session = new ProfessorSession();
            session.setSessionKey(UUID.randomUUID().toString());
            session.setCandidateEmail(email);
            session.setTopicKey(topicId);
            session.setTopicTitle(topic.getTitle());
            session.setSkillName(topic.getSkillName());
            LocalDateTime now = LocalDateTime.now();
            session.setStartedAt(now);
            session.setUpdatedAt(now);
            session.setTurnsJson(ai.toJson(List.of(turn("professor", opening, null, null))));
            log.info("AI Professor session started for {} on topic {}", email, topicId);
            return toView(sessionRepository.save(session));
        });
    }

    /** Takes the candidate's answer; returns the session with the feedback and the next step. */
    public ProfessorSessionView respond(String email, String sessionId, String answerText) {
        return respond(email, sessionId, answerText, null);
    }

    /** Takes the candidate's answer in the requested language; returns the session with feedback and the next step. */
    public ProfessorSessionView respond(String email, String sessionId, String answerText, String language) {
        return respond(email, sessionId, answerText, language, null);
    }

    /** Takes the candidate's answer with optional language and adaptive difficulty level. */
    public ProfessorSessionView respond(String email, String sessionId, String answerText, String language,
            String difficulty) {
        entitlements.require(email, LearningTier.GROW);
        String answer = answerText.trim();
        ProfessorSession session = tx.execute(s -> ownSession(email, sessionId));
        if (!ProfessorSession.ACTIVE.equals(session.getStatus())) {
            throw new IllegalStateException("This session has ended. Start a new one to keep practising.");
        }
        List<ProfessorTurn> turns = turns(session);
        long answers = turns.stream().filter(t -> "candidate".equals(t.role())).count();
        if (answers >= MAX_ANSWERS) {
            throw new IllegalStateException("This session has reached its limit. End it to see your summary.");
        }
        boolean lastAnswer = answers + 1 >= MAX_ANSWERS;

        String previousLevel = turns.stream()
                .filter(t -> "candidate".equals(t.role()) && t.understandingLevel() != null)
                .reduce((first, second) -> second)
                .map(ProfessorTurn::understandingLevel)
                .orElse(null);

        StringBuilder transcript = new StringBuilder();
        for (ProfessorTurn t : turns.subList(Math.max(0, turns.size() - HISTORY_TURNS), turns.size())) {
            transcript.append("professor".equals(t.role()) ? "Professor: " : "Candidate: ").append(t.content())
                    .append('\n');
        }
        long strongOrDeveloping = turns.stream()
                .filter(t -> "candidate".equals(t.role())
                        && ("STRONG".equals(t.understandingLevel()) || "DEVELOPING".equals(t.understandingLevel())))
                .count();
        int stepNumber = (int) Math.min(5, 1 + strongOrDeveloping);
        String stepLabel = switch (stepNumber) {
            case 1 -> "Step 1: Core Idea & Why It Matters";
            case 2 -> "Step 2: Real-World / Code Example";
            case 3 -> "Step 3: Common Mistakes & Interview Traps";
            case 4 -> "Step 4: Quick Understanding Check";
            default -> "Step 5: Apply in an Interview Scenario";
        };

        String prompt = """
                You are the AI Professor in an interactive step-by-step coaching session on "%s" (skill: %s).
                Current teaching step: %s
                Objectives: %s
                Conversation so far:
                %s
                The candidate's response:
                %s
                %s%s
                1. Judge the response: "STRONG" (correct and well explained), "DEVELOPING" (partly right or vague) or
                   "NEEDS_REVIEW" (wrong, missing or "I don't know"). Judge only the content.
                2. Give encouraging feedback: what was right, what was missing or wrong, and the clear fix (under 70 words).
                3. Guide the next step interactively:
                   - If NEEDS_REVIEW: stay on the current idea, re-explain it step by step more simply with a new analogy,
                     and ask an easier checkpoint question.
                   - If DEVELOPING: clarify the missing piece cleanly, then introduce the next step (%s) briefly with one
                     follow-up question.
                   - If STRONG: celebrate briefly and advance smoothly to the next step with a concrete example or a
                     slightly harder applied question.%s
                Ask exactly ONE question. Conversational, easy to listen to aloud; avoid cluttered formatting.
                JSON shape: {"understandingLevel":"<STRONG|DEVELOPING|NEEDS_REVIEW>","coachingTip":"<one short tip>",
                "content":"<your feedback followed by the step-by-step explanation and question>"}
                """.formatted(session.getTopicTitle(), session.getSkillName(),
                stepLabel,
                String.join("; ", objectivesFor(email, session)), transcript, LearningAi.candidateInput(answer),
                languageInstruction(language),
                difficultyInstruction(difficulty, previousLevel),
                stepLabel,
                lastAnswer ? "\nThis is the last exchange: give the feedback, then close warmly with one line on what"
                        + " to practise next instead of asking a new question." : "");
        JsonNode reply = ai.askJson(prompt, TIMEOUT_SECONDS);
        String level = normaliseLevel(LearningAi.text(reply, "understandingLevel", "DEVELOPING"));
        String tip = LearningAi.text(reply, "coachingTip", null);
        String content = LearningAi.text(reply, "content", "Thanks — let's keep going. Can you say a bit more?");

        return tx.execute(s -> {
            ProfessorSession fresh = ownSession(email, sessionId);
            List<ProfessorTurn> current = turns(fresh);
            // A reply sent from another tab while the model was thinking: refuse rather than interleave.
            if (current.size() != turns.size() || !ProfessorSession.ACTIVE.equals(fresh.getStatus())) {
                throw new IllegalStateException("This session changed while you were answering. Reload it to continue.");
            }
            List<ProfessorTurn> updated = new ArrayList<>(current);
            updated.add(turn("candidate", answer, level, tip));
            updated.add(turn("professor", content, null, null));
            fresh.setTurnsJson(ai.toJson(updated));
            fresh.setUpdatedAt(LocalDateTime.now());
            return toView(sessionRepository.save(fresh));
        });
    }

    /** Ends the session: computes the mastery score and has the professor summarise. */
    public ProfessorSessionView end(String email, String sessionId) {
        entitlements.require(email, LearningTier.GROW);
        ProfessorSession session = tx.execute(s -> ownSession(email, sessionId));
        if (ProfessorSession.COMPLETED.equals(session.getStatus())) {
            return toView(session);
        }
        List<ProfessorTurn> turns = turns(session);
        List<String> levels = turns.stream().filter(t -> "candidate".equals(t.role()))
                .map(ProfessorTurn::understandingLevel).toList();
        Integer mastery = levels.isEmpty() ? null
                : (int) Math.round(levels.stream().mapToInt(ProfessorService::levelScore).average().orElse(0));

        String summary;
        if (levels.isEmpty()) {
            summary = "The session ended before any answers, so there is nothing to assess yet.";
        } else {
            StringBuilder transcript = new StringBuilder();
            turns.forEach(t -> transcript.append("professor".equals(t.role()) ? "Professor: " : "Candidate: ")
                    .append(LearnTutorService.abbreviate(t.content(), 400))
                    .append(t.understandingLevel() == null ? "" : " [" + t.understandingLevel() + "]").append('\n'));
            String prompt = """
                    Summarise this coaching session on "%s" for the candidate in 3-4 sentences: what they now understand,
                    what still needs work, and the single next thing to practise. Base it only on the transcript.
                    Transcript:
                    %s
                    JSON shape: {"summary":"<text>"}
                    """.formatted(session.getTopicTitle(), transcript);
            summary = LearningAi.text(ai.askJson(prompt, TIMEOUT_SECONDS), "summary",
                    "Session complete. Review the feedback above and revisit the topics marked for review.");
        }

        String finalSummary = summary;
        return tx.execute(s -> {
            ProfessorSession fresh = ownSession(email, sessionId);
            fresh.setStatus(ProfessorSession.COMPLETED);
            fresh.setMasteryScore(mastery);
            fresh.setSummary(finalSummary);
            fresh.setEndedAt(LocalDateTime.now());
            fresh.setUpdatedAt(LocalDateTime.now());
            log.info("AI Professor session {} ended for {}: mastery {}", sessionId, email, mastery);
            return toView(sessionRepository.save(fresh));
        });
    }

    /** Session history, newest first, without the turns. */
    @Transactional(readOnly = true)
    public List<ProfessorSessionView> history(String email) {
        entitlements.require(email, LearningTier.GROW);
        return historyForAdmin(email);
    }

    /** The same without the plan check: the admin controller checks its own permission. */
    @Transactional(readOnly = true)
    public List<ProfessorSessionView> historyForAdmin(String email) {
        return sessionRepository.findByCandidateEmailIgnoreCaseOrderByStartedAtDesc(email).stream()
                .map(s -> new ProfessorSessionView(s.getSessionKey(), s.getTopicKey(), s.getTopicTitle(),
                        s.getSkillName(), s.getStatus(), List.of(), s.getMasteryScore(), s.getSummary(),
                        s.getStartedAt(), s.getEndedAt()))
                .toList();
    }

    /** One session with its questions and answers, for the admin's candidate profile. */
    @Transactional(readOnly = true)
    public ProfessorSessionView getForAdmin(String email, String sessionId) {
        return toView(ownSession(email, sessionId));
    }

    @Transactional(readOnly = true)
    public ProfessorSessionView get(String email, String sessionId) {
        entitlements.require(email, LearningTier.GROW);
        return toView(ownSession(email, sessionId));
    }

    /**
     * Answers a candidate's spoken question directly as Prof. Aria without altering scored sessions.
     */
    public String speakReply(String email, String question, List<SpeakTurn> history) {
        return speakReply(email, question, history, null);
    }

    /**
     * Answers a candidate's spoken question or doubt directly as Prof. Aria in the requested language
     * without altering scored sessions.
     */
    public String speakReply(String email, String question, List<SpeakTurn> history, String language) {
        entitlements.require(email, LearningTier.GROW);
        String trimmedQuestion = question == null ? "" : question.trim();
        if (trimmedQuestion.isEmpty()) {
            throw new IllegalArgumentException("Question text is required");
        }

        StringBuilder conversation = new StringBuilder();
        if (history != null && !history.isEmpty()) {
            int start = Math.max(0, history.size() - HISTORY_TURNS);
            for (SpeakTurn turn : history.subList(start, history.size())) {
                if (turn == null || turn.content() == null || turn.content().isBlank()) {
                    continue;
                }
                String speaker = "professor".equalsIgnoreCase(turn.role()) ? "Prof. Aria: " : "Candidate: ";
                conversation.append(speaker)
                        .append(LearnTutorService.abbreviate(turn.content().trim(), 400))
                        .append('\n');
            }
        }

        String prompt = """
                You are Prof. Aria, a warm, clear one-to-one AI Professor having a live spoken voice conversation.

                Conversation so far:
                %s
                Candidate's latest spoken question or message:
                %s
                %s
                Answer directly, accurately, and naturally as if speaking face-to-face. Give one short concrete example
                when helpful, keep your reply under 100 words, avoid markdown bullets or formatting that sounds awkward
                read aloud, and invite their next question briefly.
                JSON shape: {"reply":"<your spoken response>"}
                """.formatted(
                conversation.isEmpty() ? "(first turn)\n" : conversation,
                LearningAi.candidateInput(trimmedQuestion),
                languageInstruction(language));

        JsonNode reply = ai.askJson(prompt, TIMEOUT_SECONDS);
        String answer = LearningAi.text(reply, "reply",
                "That's a good question. Could you tell me a little more about what you'd like to explore?");
        log.info("Speak with AI reply generated for {} (questionChars={}, replyChars={})",
                email, trimmedQuestion.length(), answer.length());
        return answer;
    }

    /** Count and average mastery of finished sessions, for the dashboard. No tier check: read-only stats. */
    @Transactional(readOnly = true)
    public Integer[] stats(String email) {
        List<ProfessorSession> all = sessionRepository.findByCandidateEmailIgnoreCaseOrderByStartedAtDesc(email);
        var scored = all.stream().map(ProfessorSession::getMasteryScore).filter(java.util.Objects::nonNull).toList();
        Integer avg = scored.isEmpty() ? null
                : (int) Math.round(scored.stream().mapToInt(Integer::intValue).average().orElse(0));
        return new Integer[] { all.size(), avg };
    }

    // ── helpers ───────────────────────────────────────────────────────────

    private List<String> objectivesFor(String email, ProfessorSession session) {
        try {
            return tx.execute(s -> planService.objectives(planService.ownTopic(email, session.getTopicKey())));
        } catch (ResourceNotFoundException e) {
            return List.of(); // the topic left the plan on a regeneration; the session can still go on
        }
    }

    private ProfessorSession ownSession(String email, String sessionId) {
        return sessionRepository.findBySessionKeyAndCandidateEmailIgnoreCase(sessionId, email)
                .orElseThrow(() -> new ResourceNotFoundException("Coaching session not found"));
    }

    private List<ProfessorTurn> turns(ProfessorSession s) {
        List<ProfessorTurn> list = ai.fromJson(s.getTurnsJson(), new TypeReference<List<ProfessorTurn>>() {
        });
        return list == null ? List.of() : list;
    }

    private ProfessorSessionView toView(ProfessorSession s) {
        return new ProfessorSessionView(s.getSessionKey(), s.getTopicKey(), s.getTopicTitle(), s.getSkillName(),
                s.getStatus(), turns(s), s.getMasteryScore(), s.getSummary(), s.getStartedAt(), s.getEndedAt());
    }

    private static ProfessorTurn turn(String role, String content, String level, String tip) {
        return new ProfessorTurn(UUID.randomUUID().toString(), role, content, LocalDateTime.now(), level, tip);
    }

    private static String languageInstruction(String language) {
        if (language == null || language.isBlank()) {
            return "";
        }
        String trimmed = language.trim();
        if (trimmed.equalsIgnoreCase("en") || trimmed.equalsIgnoreCase("english")
                || trimmed.toLowerCase(Locale.ROOT).startsWith("en-")) {
            return "";
        }
        return "\nIMPORTANT: Reply in " + trimmed
                + " using natural spoken phrasing (keep standard technical/programming terms in English when helpful).\n";
    }

    private static String difficultyInstruction(String difficulty, String previousLevel) {
        String norm = difficulty == null ? "ADAPTIVE" : difficulty.trim().toUpperCase(Locale.ROOT);
        return switch (norm) {
            case "BEGINNER" -> "\nDIFFICULTY LEVEL: BEGINNER — use very simple analogies, short jargon-free explanations, and foundational conceptual questions.\n";
            case "INTERMEDIATE" -> "\nDIFFICULTY LEVEL: INTERMEDIATE — cover practical usage, common mistakes, and real project scenarios.\n";
            case "ADVANCED" -> "\nDIFFICULTY LEVEL: ADVANCED — focus on trade-offs, edge cases, architecture, debugging, and production-level interview depth.\n";
            default -> previousLevel == null
                    ? "\nDIFFICULTY LEVEL: ADAPTIVE — start at an approachable intermediate level and adapt based on the candidate's answer.\n"
                    : "\nDIFFICULTY LEVEL: ADAPTIVE — previous understanding was " + previousLevel
                            + "; lower difficulty with simpler examples for NEEDS_REVIEW, maintain depth for DEVELOPING, and raise to harder applied questions for STRONG.\n";
        };
    }

    private static String normaliseLevel(String level) {
        String up = level.toUpperCase(Locale.ROOT).replace(' ', '_');
        return List.of("STRONG", "DEVELOPING", "NEEDS_REVIEW").contains(up) ? up : "DEVELOPING";
    }

    static int levelScore(String level) {
        return switch (level == null ? "" : level) {
            case "STRONG" -> 90;
            case "NEEDS_REVIEW" -> 30;
            default -> 60;
        };
    }
}
