package com.rightpath.service.learning;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.rightpath.dto.learning.LearningDtos.EvidenceSource;
import com.rightpath.dto.learning.LearningDtos.PlanView;
import com.rightpath.dto.learning.LearningDtos.SkillGapReport;
import com.rightpath.dto.learning.LearningDtos.ChatMessageView;
import com.rightpath.dto.learning.LearningDtos.NoteView;
import com.rightpath.dto.learning.LearningDtos.PracticeQuestionView;
import com.rightpath.dto.learning.LearningDtos.PracticeResult;
import com.rightpath.dto.learning.PracticeDtos.LessonView;
import com.rightpath.entity.learning.LearningChatMessage;
import com.rightpath.service.learning.practice.PracticeService;
import com.rightpath.entity.learning.LearningNote;
import com.rightpath.entity.learning.LearningPracticeQuestion;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.enums.LearningTier;
import com.rightpath.exceptions.AiServiceException;
import com.rightpath.exceptions.LearningQuotaException;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.learning.LearningChatMessageRepository;
import com.rightpath.repository.learning.LearningNoteRepository;
import com.rightpath.repository.learning.LearningPracticeQuestionRepository;
import com.rightpath.repository.learning.LearningTopicRepository;

/**
 * AI-guided Learn: the learning assistant in the corner of the page, the topic tutor chat, the candidate's notes, and practice
 * questions. All of it needs the LEARN tier, and all of it is scoped to the
 * caller's own topics.
 *
 * <p>Business rules:</p>
 * <ul>
 *   <li><b>Grounded chat.</b> The tutor answers from the topic, its lesson and
 *       the candidate's own gap evidence, and is told to say when a question is
 *       outside that rather than improvise. Only the last few turns are sent
 *       back, which keeps answers on the current thread and the prompt small.</li>
 *   <li><b>Daily allowance.</b> Chat messages are paid model calls, so each
 *       candidate gets {@value #FREE_DAILY_MESSAGES} a day with no plan enabled and
 *       {@value #PAID_DAILY_MESSAGES} with any plan enabled (tutor and assistant together).</li>
 *   <li><b>A conversation is saved only when it succeeds.</b> The candidate's
 *       message and the reply are written together after the model answers, so
 *       a failed call leaves no orphaned question in the history.</li>
 *   <li><b>Answers stay on the server.</b> A practice question's correct option
 *       and explanation are sent only once it has been answered.</li>
 *   <li><b>The first answer counts.</b> Re-submitting a practice question returns
 *       the result already recorded; accuracy cannot be inflated by retrying.</li>
 * </ul>
 */
@Service
public class LearnTutorService {

    private static final Logger log = LoggerFactory.getLogger(LearnTutorService.class);

    private static final int CHAT_CONTEXT_TURNS = 10;
    private static final int CHAT_TIMEOUT_SECONDS = 60;
    private static final int PRACTICE_TIMEOUT_SECONDS = 120;
    /** Chat messages a FREE candidate may send in 24 hours (assistant only; the tutor needs LEARN). */
    static final int FREE_DAILY_MESSAGES = 20;
    /** Chat messages a paid-tier candidate may send in 24 hours, tutor and assistant together. */
    static final int PAID_DAILY_MESSAGES = 100;
    static final int PRACTICE_SET_SIZE = 5;
    /** A topic's practice bank stops growing here; enough for real practice, bounded in cost. */
    static final int MAX_PRACTICE_PER_TOPIC = 25;

    private final LearningPlanService planService;
    private final LearningEntitlementService entitlements;
    private final LearningChatMessageRepository chatRepository;
    private final LearningNoteRepository noteRepository;
    private final LearningPracticeQuestionRepository practiceRepository;
    private final LearningTopicRepository topicRepository;
    private final SkillGapAnalyzer analyzer;
    private final LearningAi ai;
    private final LearningChatStreamer streamer;
    private final PracticeService practice;
    private final TransactionTemplate tx;

    public LearnTutorService(LearningPlanService planService, LearningEntitlementService entitlements,
            LearningChatMessageRepository chatRepository, LearningNoteRepository noteRepository,
            LearningPracticeQuestionRepository practiceRepository, LearningTopicRepository topicRepository,
            SkillGapAnalyzer analyzer, LearningAi ai, LearningChatStreamer streamer, PracticeService practice, TransactionTemplate tx) {
        this.planService = planService;
        this.entitlements = entitlements;
        this.chatRepository = chatRepository;
        this.noteRepository = noteRepository;
        this.practiceRepository = practiceRepository;
        this.topicRepository = topicRepository;
        this.analyzer = analyzer;
        this.ai = ai;
        this.streamer = streamer;
        this.practice = practice;
        this.tx = tx;
    }

    // ── Tutor chat ────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<ChatMessageView> chatHistory(String email, String topicId) {
        entitlements.require(email, LearningTier.LEARN);
        planService.ownTopic(email, topicId);
        return chatRepository.findByTopicKeyAndCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(topicId, email)
                .stream().map(LearnTutorService::toView).toList();
    }

    /** Sends a message to the topic tutor and returns its reply. Needs LEARN. */
    public ChatMessageView sendChat(String email, String topicId, String message) {
        return sendChat(email, topicId, message, null);
    }

    /**
     * Like {@link #sendChat(String, String, String)}, but hands the reply to {@code onToken} piece by piece
     * as the model writes it (null: wait for the whole reply). Checks run before the first piece.
     */
    public ChatMessageView sendChat(String email, String topicId, String message, Consumer<String> onToken) {
        entitlements.require(email, LearningTier.LEARN);
        String text = message.trim();
        record Context(LearningTopic topic, List<LearningChatMessage> history) {
        }
        Context ctx = tx.execute(s -> {
            checkDailyAllowance(email);
            LearningTopic topic = planService.ownTopic(email, topicId);
            List<LearningChatMessage> all = chatRepository
                    .findByTopicKeyAndCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(topicId, email);
            return new Context(topic, all.subList(Math.max(0, all.size() - CHAT_CONTEXT_TURNS), all.size()));
        });

        String transcript = transcript(ctx.history());
        String lessonGrounding = planService.lessonOutline(ctx.topic());
        String prompt = """
                You are a patient AI tutor on a learning platform, like a teacher beside a W3Schools lesson.
                Current topic: "%s" (skill: %s).
                Learning objectives: %s
                What the candidate's interview showed they need (their own evidence): %s
                %s
                Answer the candidate's latest message. Keep it focused on this topic and skill. Explain step by step,
                use a short example (code in markdown fences when it is technical), and end with one quick check
                question when it helps. If the question is unrelated to this topic or to their career learning, say
                briefly that you can only help with this topic and suggest how to ask it. If you are not sure, say so.
                Keep the reply under 250 words.

                Conversation so far:
                %s
                Latest message:
                %s
                """.formatted(ctx.topic().getTitle(), ctx.topic().getSkillName(),
                String.join("; ", planService.objectives(ctx.topic())),
                ctx.topic().getEvidence() == null ? "not recorded" : ctx.topic().getEvidence(), lessonGrounding,
                transcript, LearningAi.candidateInput(text));
        String reply = onToken == null ? ai.askText(prompt, CHAT_TIMEOUT_SECONDS)
                : streamer.stream(prompt, CHAT_TIMEOUT_SECONDS, onToken);
        return saveExchange(topicId, null, email, text, reply);
    }

    // ── Chapter tutor (Job-ready skills tutorial) ────────────────────────

    /** Stored with this topic key; the chapter ("subject/topic") goes in the job-prefix column. */
    static final String CHAPTER_KEY = "CHAPTER";

    private static String chapterRef(String subjectKey, String topicKey) {
        return subjectKey + "/" + topicKey;
    }

    /** The conversation about one tutorial chapter. Needs LEARN. */
    @Transactional(readOnly = true)
    public List<ChatMessageView> chapterHistory(String email, String subjectKey, String topicKey) {
        entitlements.require(email, LearningTier.LEARN);
        return chatRepository.findByTopicKeyAndJobPrefixAndCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(
                CHAPTER_KEY, chapterRef(subjectKey, topicKey), email).stream().map(LearnTutorService::toView).toList();
    }

    /**
     * Answers a question about one tutorial chapter, grounded in the chapter itself (its
     * sections, key points and common mistakes), streamed to {@code onToken} when given.
     * Works for every candidate on Learn, freshers without interview results included.
     */
    public ChatMessageView sendChapter(String email, String subjectKey, String topicKey, String message,
            Consumer<String> onToken) {
        String text = message.trim();
        LessonView lesson = practice.lesson(email, subjectKey, topicKey); // checks LEARN and the chapter exists
        String ref = chapterRef(subjectKey, topicKey);
        List<LearningChatMessage> history = tx.execute(s -> {
            checkDailyAllowance(email);
            List<LearningChatMessage> all = chatRepository
                    .findByTopicKeyAndJobPrefixAndCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(CHAPTER_KEY, ref,
                            email);
            return all.subList(Math.max(0, all.size() - CHAT_CONTEXT_TURNS), all.size());
        });
        StringBuilder outline = new StringBuilder();
        if (lesson.sections() != null) {
            lesson.sections().forEach(sec -> outline.append("- ").append(sec.heading()).append('\n'));
        }
        String prompt = """
                You are a friendly AI tutor beside a W3Schools-style tutorial for freshers preparing for IT jobs.
                Subject: %s. Chapter: "%s" (level %s).
                What the chapter covers:
                %s
                Key points: %s
                Common mistakes: %s

                Answer the candidate's latest message about this chapter, in simple English a fresher understands.
                Explain step by step, give one short example (code in markdown fences for code, in %s when it is a
                coding subject), and when useful end with one quick check question. If they ask for an interview
                answer, give a crisp one they could say aloud. If the question is unrelated to learning this subject,
                say briefly that you help with this tutorial. If you are not sure, say so. Keep it under 220 words.

                Conversation so far:
                %s
                Latest message:
                %s
                """.formatted(lesson.subjectTitle(), lesson.title(), lesson.level(), outline,
                lesson.keyPoints() == null ? "-" : String.join("; ", lesson.keyPoints()),
                lesson.commonMistakes() == null ? "-" : String.join("; ", lesson.commonMistakes()),
                lesson.language() == null ? "the subject's language" : lesson.language(), transcript(history),
                LearningAi.candidateInput(text));
        String reply = onToken == null ? ai.askText(prompt, CHAT_TIMEOUT_SECONDS)
                : streamer.stream(prompt, CHAT_TIMEOUT_SECONDS, onToken);
        return saveExchange(CHAPTER_KEY, ref, email, text, reply);
    }

    // ── Learning assistant (the chatbot in the corner) ────────────────────

    /** The assistant conversation for one job. Available on every tier. */
    @Transactional(readOnly = true)
    public List<ChatMessageView> assistantHistory(String email, String jobPrefix) {
        return chatRepository.findByTopicKeyAndJobPrefixAndCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(
                LearningChatMessage.ASSISTANT_KEY, jobPrefix, email).stream().map(LearnTutorService::toView).toList();
    }

    /**
     * Sends a message to the learning assistant.
     *
     * <p>Business rules:</p>
     * <ul>
     *   <li><b>Available on FREE.</b> It explains the candidate's own results and
     *       plan, which are free. Teaching a topic in depth is the topic tutor's
     *       job (LEARN), so the assistant points there rather than replacing it.</li>
     *   <li><b>Grounded in the candidate's evidence.</b> The prompt carries this
     *       job's results stage by stage, the gap report and the plan with its
     *       progress, and the model is told never to invent a score, stage or
     *       skill that is not in that data.</li>
     *   <li><b>Bounded.</b> Counts toward the same daily allowance as the tutor.</li>
     * </ul>
     */
    public ChatMessageView sendAssistant(String email, String jobPrefix, String message) {
        return sendAssistant(email, jobPrefix, message, null);
    }

    /** The assistant with the reply streamed to {@code onToken} (null: wait for the whole reply). */
    public ChatMessageView sendAssistant(String email, String jobPrefix, String message, Consumer<String> onToken) {
        String text = message.trim();
        record Context(List<LearningChatMessage> history, PlanView plan) {
        }
        Context ctx = tx.execute(s -> {
            checkDailyAllowance(email);
            List<LearningChatMessage> all = chatRepository
                    .findByTopicKeyAndJobPrefixAndCandidateEmailIgnoreCaseOrderByCreatedAtAscIdAsc(
                            LearningChatMessage.ASSISTANT_KEY, jobPrefix, email);
            PlanView plan = planService.findPlan(email, jobPrefix); // null is normal: no plan built yet
            return new Context(all.subList(Math.max(0, all.size() - CHAT_CONTEXT_TURNS), all.size()), plan);
        });
        SkillGapReport report = analyzer.analyze(email, jobPrefix);
        var access = entitlements.view(email);
        String plans = "Learn " + onOff(access.learnEnabled()) + ", Grow " + onOff(access.growEnabled()) + ", Career "
                + onOff(access.careerEnabled());

        String prompt = """
                You are the RightPath learning assistant, a friendly guide in the corner of the candidate's learning page.
                You help the candidate understand their own results for the job "%s", what they are weak in, what to
                study first and how to use the platform (Learn lessons, topic tests, AI Professor, Career support).
                Plans the administrator has enabled for them: %s. If they ask about a plan that is off, say the iSignTech
                team can enable it; do not describe its content as available.

                Their results, stage by stage (L1 = online assessment, L2 = technical interview, L3 = advanced
                technical interview, L4 = managerial interview); scores are 0-100:
                %s
                Their skill gaps, most urgent first (target %d):
                %s
                Their strengths:
                %s
                Their learning plan:
                %s

                Rules: use only the data above when talking about their results; never invent a score, a stage or a
                skill that is not listed. If a stage is not listed, they have not taken it or it is not scored yet.
                If they ask to be taught a topic in depth, give a short answer and suggest opening that topic in Learn,
                where the topic tutor and the topic test are. Never promise a job offer. Keep replies under 200 words,
                friendly and concrete.

                Conversation so far:
                %s
                Latest message:
                %s
                """.formatted(report.jobTitle(), plans, describeSources(report), SkillGapAnalyzer.TARGET_SCORE,
                describeGaps(report), describeStrengths(report), describePlan(ctx.plan()),
                transcript(ctx.history()), LearningAi.candidateInput(text));
        String reply = onToken == null ? ai.askText(prompt, CHAT_TIMEOUT_SECONDS)
                : streamer.stream(prompt, CHAT_TIMEOUT_SECONDS, onToken);
        return saveExchange(LearningChatMessage.ASSISTANT_KEY, jobPrefix, email, text, reply);
    }

    /**
     * Refuses a chat message once today's allowance for the candidate's tier is
     * used: {@value #FREE_DAILY_MESSAGES} with no plan enabled, {@value #PAID_DAILY_MESSAGES}
     * with any plan, counted over a rolling 24 hours across tutor and
     * assistant. Only messages that got a reply are stored, so a failed model
     * call does not use up the allowance.
     */
    private void checkDailyAllowance(String email) {
        int limit = entitlements.hasAnyPlan(email) ? PAID_DAILY_MESSAGES : FREE_DAILY_MESSAGES;
        long sent = chatRepository.countByCandidateEmailIgnoreCaseAndRoleAndCreatedAtAfter(email, "candidate",
                LocalDateTime.now().minusHours(24));
        if (sent >= limit) {
            throw new LearningQuotaException(limit);
        }
    }

    private static String onOff(boolean on) {
        return on ? "on" : "off";
    }

    private ChatMessageView saveExchange(String topicKey, String jobPrefix, String email, String text, String reply) {
        return tx.execute(s -> {
            LocalDateTime now = LocalDateTime.now();
            chatRepository.save(message(topicKey, jobPrefix, email, "candidate", text, now));
            // One millisecond later so the pair always sorts question-then-answer.
            LearningChatMessage saved = chatRepository.save(message(topicKey, jobPrefix, email, "assistant", reply,
                    now.plusNanos(1_000_000)));
            return toView(saved);
        });
    }

    private static String transcript(List<LearningChatMessage> history) {
        if (history.isEmpty()) {
            return "(none)";
        }
        StringBuilder b = new StringBuilder();
        for (LearningChatMessage m : history) {
            b.append("candidate".equals(m.getRole()) ? "Candidate: " : "Assistant: ").append(m.getContent())
                    .append('\n');
        }
        return b.toString();
    }

    static String describeSources(SkillGapReport report) {
        if (report.sources().isEmpty()) {
            return "- No scored results yet.\n";
        }
        StringBuilder b = new StringBuilder();
        for (EvidenceSource s : report.sources()) {
            b.append("- ").append(s.stage()).append(" (").append(s.label()).append("): ")
                    .append(s.overallScore() == null ? "not scored" : s.overallScore() + "/100");
            if (s.unansweredCount() > 0) {
                b.append(", ").append(s.unansweredCount()).append(" question(s) left unanswered");
            }
            b.append('\n');
        }
        return b.toString();
    }

    static String describeGaps(SkillGapReport report) {
        if (report.gaps().isEmpty()) {
            return "- None recorded.\n";
        }
        StringBuilder b = new StringBuilder();
        report.gaps().stream().limit(10).forEach(g -> b.append("- ").append(g.skillName()).append(": ")
                .append(g.currentScore() == null ? "not assessed" : g.currentScore() + "/100").append(", ")
                .append(g.priority()).append(" priority (from ").append(g.sourceStage()).append(")")
                .append(g.evidence().isEmpty() ? "" : " — " + abbreviate(String.join("; ", g.evidence()), 300))
                .append('\n'));
        return b.toString();
    }

    static String describeStrengths(SkillGapReport report) {
        if (report.strengths().isEmpty()) {
            return "- None recorded yet.\n";
        }
        StringBuilder b = new StringBuilder();
        report.strengths().stream().limit(8)
                .forEach(s -> b.append("- ").append(s.skillName()).append(": ").append(s.score()).append("/100\n"));
        return b.toString();
    }

    static String describePlan(PlanView plan) {
        if (plan == null) {
            return "- No plan built yet. They can build one with \"Build my plan\" on the Learn page.\n";
        }
        StringBuilder b = new StringBuilder();
        b.append(plan.progress().topicsCompleted()).append(" of ").append(plan.progress().topicsTotal())
                .append(" topics completed.\n");
        plan.topics().forEach(t -> b.append("- ").append(t.title()).append(" (").append(t.skillName()).append("): ")
                .append(t.status().replace('_', ' ').toLowerCase(Locale.ROOT))
                .append(t.testScore() == null ? "" : ", best test " + t.testScore() + "/100").append('\n'));
        return b.toString();
    }

    // ── Notes ─────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public NoteView note(String email, String topicId) {
        entitlements.require(email, LearningTier.LEARN);
        LearningTopic topic = planService.ownTopic(email, topicId);
        return noteRepository.findByTopicKeyAndCandidateEmailIgnoreCase(topicId, email)
                .map(n -> new NoteView(topicId, topic.getTitle(), n.getContent(), n.getUpdatedAt()))
                .orElse(new NoteView(topicId, topic.getTitle(), "", null));
    }

    @Transactional
    public NoteView saveNote(String email, String topicId, String content) {
        entitlements.require(email, LearningTier.LEARN);
        LearningTopic topic = planService.ownTopic(email, topicId);
        LearningNote note = noteRepository.findByTopicKeyAndCandidateEmailIgnoreCase(topicId, email)
                .orElseGet(() -> {
                    LearningNote n = new LearningNote();
                    n.setTopicKey(topicId);
                    n.setCandidateEmail(email);
                    return n;
                });
        note.setContent(content == null ? "" : content);
        note.setUpdatedAt(LocalDateTime.now());
        noteRepository.save(note);
        return new NoteView(topicId, topic.getTitle(), note.getContent(), note.getUpdatedAt());
    }

    /** Every note the candidate has written, newest first, for the dashboard. */
    @Transactional(readOnly = true)
    public List<NoteView> allNotes(String email) {
        Map<String, String> titles = topicRepository.findByCandidateEmailIgnoreCase(email).stream()
                .collect(Collectors.toMap(LearningTopic::getTopicKey, LearningTopic::getTitle, (a, b) -> a));
        return noteRepository.findByCandidateEmailIgnoreCaseOrderByUpdatedAtDesc(email).stream()
                .filter(n -> n.getContent() != null && !n.getContent().isBlank())
                .map(n -> new NoteView(n.getTopicKey(), titles.getOrDefault(n.getTopicKey(), "Archived topic"),
                        n.getContent(), n.getUpdatedAt()))
                .toList();
    }

    // ── Practice ──────────────────────────────────────────────────────────

    /** The topic's practice questions, writing the first set if there are none yet. */
    public List<PracticeQuestionView> practice(String email, String topicId) {
        entitlements.require(email, LearningTier.LEARN);
        List<LearningPracticeQuestion> existing = tx.execute(s -> {
            planService.ownTopic(email, topicId);
            return practiceRepository.findByTopicKeyAndCandidateEmailIgnoreCaseOrderByPositionAsc(topicId, email);
        });
        if (existing.isEmpty()) {
            return morePractice(email, topicId);
        }
        return existing.stream().map(this::toPracticeView).toList();
    }

    /**
     * Adds a fresh set of questions, asked not to repeat the ones already given.
     * Only once every current question is answered, so the bank cannot be
     * padded with unanswered sets.
     */
    public List<PracticeQuestionView> morePractice(String email, String topicId) {
        entitlements.require(email, LearningTier.LEARN);
        LearningTopic topic = tx.execute(s -> planService.ownTopic(email, topicId));
        List<LearningPracticeQuestion> existing = tx.execute(
                s -> practiceRepository.findByTopicKeyAndCandidateEmailIgnoreCaseOrderByPositionAsc(topicId, email));
        if (existing.stream().anyMatch(q -> q.getSelectedIndex() == null)) {
            throw new IllegalStateException("Answer the current questions before asking for more.");
        }
        if (existing.size() >= MAX_PRACTICE_PER_TOPIC) {
            throw new IllegalStateException("This topic's practice bank is full. Try the AI Professor or move on to the next topic.");
        }

        String already = existing.stream().map(LearningPracticeQuestion::getPrompt)
                .map(p -> "- " + abbreviate(p, 160)).collect(Collectors.joining("\n"));
        String prompt = """
                Write %d multiple-choice practice questions for the topic "%s" (skill: %s).
                Objectives: %s
                Focus on what this candidate's interview showed they missed: %s
                Mix difficulty: FOUNDATIONAL, STANDARD and ADVANCED. Exactly 4 options each, one correct.
                Questions must be unambiguous and factually correct; do not repeat these earlier questions:
                %s

                JSON shape:
                {"questions":[{"prompt":"<question; code in markdown fences if needed>","options":["a","b","c","d"],
                "correctIndex":<0-3>,"explanation":"<why the answer is right and the others are not>",
                "difficulty":"<FOUNDATIONAL|STANDARD|ADVANCED>"}]}
                """.formatted(PRACTICE_SET_SIZE, topic.getTitle(), topic.getSkillName(),
                String.join("; ", planService.objectives(topic)),
                topic.getEvidence() == null ? "general gaps" : topic.getEvidence(),
                already.isEmpty() ? "(none yet)" : already);
        JsonNode root = ai.askJson(prompt, PRACTICE_TIMEOUT_SECONDS);

        List<LearningPracticeQuestion> created = new ArrayList<>();
        int position = existing.size();
        LocalDateTime now = LocalDateTime.now();
        for (JsonNode q : root.path("questions")) {
            List<String> options = LearningAi.strings(q, "options");
            int correct = q.path("correctIndex").asInt(-1);
            String text = LearningAi.text(q, "prompt", null);
            // A question the model got structurally wrong is dropped rather than shown broken.
            if (text == null || options.size() < 2 || options.size() > 6 || correct < 0 || correct >= options.size()) {
                continue;
            }
            LearningPracticeQuestion entity = new LearningPracticeQuestion();
            entity.setQuestionKey(UUID.randomUUID().toString());
            entity.setTopicKey(topicId);
            entity.setCandidateEmail(email);
            entity.setPosition(position++);
            entity.setPrompt(text);
            entity.setOptionsJson(ai.toJson(options));
            entity.setCorrectIndex(correct);
            entity.setExplanation(LearningAi.text(q, "explanation", null));
            entity.setDifficulty(normaliseDifficulty(LearningAi.text(q, "difficulty", "STANDARD")));
            entity.setCreatedAt(now);
            created.add(entity);
        }
        if (created.isEmpty()) {
            throw new AiServiceException("Could not write practice questions right now, please try again");
        }
        tx.executeWithoutResult(s -> practiceRepository.saveAll(created));
        log.info("Wrote {} practice questions for topic {} ({})", created.size(), topicId, email);
        List<LearningPracticeQuestion> all = new ArrayList<>(existing);
        all.addAll(created);
        return all.stream().map(this::toPracticeView).toList();
    }

    @Transactional
    public PracticeResult submitPractice(String email, String questionId, int selectedIndex) {
        entitlements.require(email, LearningTier.LEARN);
        LearningPracticeQuestion q = practiceRepository.findByQuestionKeyAndCandidateEmailIgnoreCase(questionId, email)
                .orElseThrow(() -> new ResourceNotFoundException("Practice question not found"));
        if (q.getSelectedIndex() == null) {
            if (selectedIndex < 0 || selectedIndex >= options(q).size()) {
                throw new IllegalArgumentException("That option does not exist.");
            }
            q.setSelectedIndex(selectedIndex);
            q.setCorrect(selectedIndex == q.getCorrectIndex());
            q.setAnsweredAt(LocalDateTime.now());
            practiceRepository.save(q);
        }
        return new PracticeResult(q.getQuestionKey(), Boolean.TRUE.equals(q.getCorrect()), q.getCorrectIndex(),
                q.getExplanation());
    }

    /** Answered and correct counts across all of a candidate's practice. */
    @Transactional(readOnly = true)
    public int[] practiceStats(String email) {
        List<LearningPracticeQuestion> all = practiceRepository.findByCandidateEmailIgnoreCase(email);
        int answered = (int) all.stream().filter(q -> q.getSelectedIndex() != null).count();
        int correct = (int) all.stream().filter(q -> Boolean.TRUE.equals(q.getCorrect())).count();
        return new int[] { answered, correct };
    }

    // ── mapping ───────────────────────────────────────────────────────────

    private List<String> options(LearningPracticeQuestion q) {
        List<String> list = ai.fromJson(q.getOptionsJson(), new TypeReference<List<String>>() {
        });
        return list == null ? List.of() : list;
    }

    private PracticeQuestionView toPracticeView(LearningPracticeQuestion q) {
        boolean answered = q.getSelectedIndex() != null;
        List<String> options = options(q);
        return new PracticeQuestionView(q.getQuestionKey(), q.getTopicKey(), q.getPrompt(), options,
                q.getDifficulty(), q.getSelectedIndex(), answered ? q.getCorrect() : null,
                answered ? q.getCorrectIndex() : null, answered ? q.getExplanation() : null);
    }

    private static ChatMessageView toView(LearningChatMessage m) {
        return new ChatMessageView(String.valueOf(m.getId()), m.getTopicKey(), m.getRole(), m.getContent(),
                m.getCreatedAt());
    }

    private static LearningChatMessage message(String topicKey, String jobPrefix, String email, String role,
            String content, LocalDateTime at) {
        LearningChatMessage m = new LearningChatMessage();
        m.setTopicKey(topicKey);
        m.setJobPrefix(jobPrefix);
        m.setCandidateEmail(email);
        m.setRole(role);
        m.setContent(content);
        m.setCreatedAt(at);
        return m;
    }

    private static String normaliseDifficulty(String d) {
        String up = d.toUpperCase(Locale.ROOT);
        return List.of("FOUNDATIONAL", "STANDARD", "ADVANCED").contains(up) ? up : "STANDARD";
    }

    static String abbreviate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
