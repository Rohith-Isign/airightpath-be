package com.rightpath.service.learning.communication;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rightpath.dto.learning.CommunicationDtos.AttemptSummary;
import com.rightpath.dto.learning.CommunicationDtos.AttemptView;
import com.rightpath.dto.learning.CommunicationDtos.CommunicationHome;
import com.rightpath.dto.learning.CommunicationDtos.SkillProgress;
import com.rightpath.dto.learning.CommunicationDtos.StartRequest;
import com.rightpath.dto.learning.CommunicationDtos.SubmitRequest;
import com.rightpath.dto.learning.CommunicationDtos.TaskTypeView;
import com.rightpath.entity.learning.CommunicationAttempt;
import com.rightpath.enums.LearningTier;
import com.rightpath.exceptions.LearningQuotaException;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.learning.CommunicationAttemptRepository;
import com.rightpath.service.OpenAiStreamingService;
import com.rightpath.service.learning.LearningAi;
import com.rightpath.service.learning.LearningEntitlementService;
import com.rightpath.service.learning.communication.CommunicationCatalog.Level;
import com.rightpath.service.learning.communication.CommunicationCatalog.Skill;
import com.rightpath.service.learning.communication.CommunicationCatalog.TaskType;
import com.rightpath.util.BusinessSchedule;

/**
 * Learn → Communication skills: Listening, Speaking, Reading and Writing practice,
 * quick assessments and a full exam, with progress on the CEFR scale.
 *
 * <p>Business rules:</p>
 * <ul>
 *   <li>Part of the Grow plan; the server checks it on every call.</li>
 *   <li>Each attempt is the candidate's own: content written fresh (avoiding their
 *       recent titles), answers kept on the server, graded once. Submitting again
 *       returns the stored result, so a score cannot be farmed by resubmitting.</li>
 *   <li>Objective questions are graded on the server; speaking and writing are
 *       evaluated by the AI against named criteria, with metrics counted here.</li>
 *   <li>Progress uses the last five scores per skill (recent ability, not the
 *       first day's), exam sections included; the weakest skill is the focus.</li>
 *   <li>AI work runs outside database transactions; a daily cap bounds AI cost.</li>
 * </ul>
 */
@Service
public class CommunicationService {

    static final int DAILY_LIMIT = 40;
    static final int RECENT_SCORES = 5;
    private static final int MIN_SPOKEN_WORDS = 15;

    /** Exam section weights (percent): speaking matters most in interviews. */
    private static final Map<String, Integer> EXAM_WEIGHTS = Map.of("LISTENING", 20, "READING", 20, "GRAMMAR", 15,
            "WRITING", 20, "SPEAKING", 25);

    private final CommunicationAttemptRepository attempts;
    private final CommunicationGenerator generator;
    private final LearningEntitlementService entitlements;
    private final LearningAi ai;
    private final BusinessSchedule schedule;
    private final TransactionTemplate tx;
    /** Optional so unit tests stay unchanged; powers real MP3 synthesis for Listening audio clips. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private OpenAiStreamingService openAiStreamingService;

    /** Small bounded cache so replaying a generated Listening MP3 does not re-call OpenAI TTS. */
    private static final int MAX_AUDIO_CACHE = 20;
    private final Map<String, byte[]> audioCache = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>(MAX_AUDIO_CACHE, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                    return size() > MAX_AUDIO_CACHE;
                }
            });

    public CommunicationService(CommunicationAttemptRepository attempts, CommunicationGenerator generator,
            LearningEntitlementService entitlements, LearningAi ai, BusinessSchedule schedule, TransactionTemplate tx) {
        this.attempts = attempts;
        this.generator = generator;
        this.entitlements = entitlements;
        this.ai = ai;
        this.schedule = schedule;
        this.tx = tx;
    }

    // ── Home / progress ───────────────────────────────────────────────────

    public CommunicationHome home(String email) {
        entitlements.require(email, LearningTier.GROW);
        List<CommunicationAttempt> all = attempts.findByCandidateEmailIgnoreCaseOrderByCreatedAtDesc(email);
        List<SkillProgress> skills = progress(all, this::sectionScores);

        List<SkillProgress> scored = skills.stream().filter(s -> s.averageScore() != null).toList();
        Integer overall = scored.isEmpty() ? null
                : (int) Math.round(scored.stream().mapToInt(SkillProgress::averageScore).average().orElse(0));
        SkillProgress untried = skills.stream().filter(s -> s.attempts() == 0).findFirst().orElse(null);
        SkillProgress weakest = scored.stream().min(Comparator.comparingInt(SkillProgress::averageScore)).orElse(null);
        String focusSkill;
        String focusMessage;
        if (scored.isEmpty()) {
            focusSkill = "SPEAKING";
            focusMessage = "Start with Speaking: \"Introduce yourself\" is the first question in every interview.";
        } else if (weakest != null && weakest.averageScore() < 65) {
            focusSkill = weakest.skill();
            focusMessage = weakest.title() + " is your weakest skill (" + weakest.averageScore() + "%, "
                    + weakest.cefr() + "). Practise it most to reach B2, the level most employers expect.";
        } else if (untried != null) {
            focusSkill = untried.skill();
            focusMessage = "You have not tried " + untried.title() + " yet. Take one exercise to see your level.";
        } else {
            focusSkill = weakest == null ? "EXAM" : weakest.skill();
            focusMessage = "Good progress. Take the full exam to confirm your level, then try Advanced exercises.";
        }

        LocalDate today = schedule.today();
        int practiceDays = (int) all.stream().filter(CommunicationAttempt::isSubmitted)
                .map(a -> a.getSubmittedAt().toLocalDate()).filter(d -> !d.isBefore(today.minusDays(6))).distinct()
                .count();
        int todayCount = (int) all.stream().filter(a -> !a.getCreatedAt().toLocalDate().isBefore(today)).count();

        List<AttemptSummary> recent = all.stream().limit(12).map(CommunicationService::summary).toList();
        List<TaskTypeView> catalog = CommunicationCatalog.TASKS.stream()
                .map(t -> new TaskTypeView(t.key(), t.skill().name(), t.levels().stream().map(Enum::name).toList(),
                        t.title(), t.description()))
                .toList();
        return new CommunicationHome(overall, CommunicationCatalog.cefr(overall), focusSkill, focusMessage, skills,
                recent, catalog, practiceDays, todayCount, DAILY_LIMIT);
    }

    /** Section scores of a submitted exam, by skill (LISTENING, READING, WRITING, SPEAKING). */
    private Map<String, Integer> sectionScores(CommunicationAttempt exam) {
        Map<String, Integer> out = new java.util.HashMap<>();
        if (exam.getResultJson() == null) {
            return out;
        }
        for (JsonNode s : ai.fromJson(exam.getResultJson(), JsonNode.class).path("sections")) {
            out.put(s.path("type").asText(), s.path("score").asInt());
        }
        return out;
    }

    /**
     * Per-skill standing from submitted attempts, newest first in {@code all}:
     * average and CEFR of the last five scores, best score, and the last ten as a trend.
     */
    static List<SkillProgress> progress(List<CommunicationAttempt> all,
            java.util.function.Function<CommunicationAttempt, Map<String, Integer>> examSections) {
        Map<Skill, List<Integer>> scores = new EnumMap<>(Skill.class); // newest first
        for (CommunicationAttempt a : all) {
            if (!a.isSubmitted() || a.getScore() == null) {
                continue;
            }
            if (Skill.EXAM.name().equals(a.getSkill())) {
                examSections.apply(a).forEach((type, score) -> CommunicationCatalog.skill(type)
                        .filter(Skill::isLsrw)
                        .ifPresent(s -> scores.computeIfAbsent(s, k -> new ArrayList<>()).add(score)));
            } else {
                CommunicationCatalog.skill(a.getSkill()).filter(Skill::isLsrw)
                        .ifPresent(s -> scores.computeIfAbsent(s, k -> new ArrayList<>()).add(a.getScore()));
            }
        }
        List<SkillProgress> out = new ArrayList<>();
        for (Skill s : List.of(Skill.LISTENING, Skill.SPEAKING, Skill.READING, Skill.WRITING)) {
            List<Integer> list = scores.getOrDefault(s, List.of());
            Integer avg = list.isEmpty() ? null
                    : (int) Math.round(list.stream().limit(RECENT_SCORES).mapToInt(Integer::intValue).average()
                            .orElse(0));
            Integer best = list.stream().max(Integer::compare).orElse(null);
            List<Integer> trend = new ArrayList<>(list.stream().limit(10).toList());
            java.util.Collections.reverse(trend);
            out.add(new SkillProgress(s.name(), s.title(), list.size(), avg, best, CommunicationCatalog.cefr(avg),
                    trend));
        }
        return out;
    }

    public List<AttemptSummary> history(String email, String skill) {
        entitlements.require(email, LearningTier.GROW);
        return attempts.findByCandidateEmailIgnoreCaseOrderByCreatedAtDesc(email).stream()
                .filter(a -> skill == null || skill.isBlank() || a.getSkill().equalsIgnoreCase(skill))
                .limit(50).map(CommunicationService::summary).toList();
    }

    /** Submitted exercises for the admin's candidate profile; the controller checks the permission. */
    public List<AttemptSummary> historyForAdmin(String email) {
        return attempts.findByCandidateEmailIgnoreCaseOrderByCreatedAtDesc(email).stream()
                .filter(a -> CommunicationAttempt.SUBMITTED.equals(a.getStatus()))
                .limit(200).map(CommunicationService::summary).toList();
    }

    public AttemptView attemptForAdmin(String email, String id) {
        return view(find(email, id));
    }

    // ── Start an exercise ─────────────────────────────────────────────────

    public AttemptView start(String email, StartRequest request) {
        entitlements.require(email, LearningTier.GROW);
        TaskType type = CommunicationCatalog.task(request.taskType())
                .orElseThrow(() -> new IllegalArgumentException("Unknown exercise"));
        Skill skill = CommunicationCatalog.skill(request.skill())
                .orElseThrow(() -> new IllegalArgumentException("Unknown skill"));
        Level level = CommunicationCatalog.level(request.level())
                .orElseThrow(() -> new IllegalArgumentException("Unknown level"));
        if (type.skill() != skill || !type.levels().contains(level)) {
            throw new IllegalArgumentException("This exercise is not offered at that level");
        }
        LocalDateTime dayStart = schedule.today().atStartOfDay();
        if (attempts.countByCandidateEmailIgnoreCaseAndCreatedAtAfter(email, dayStart) >= DAILY_LIMIT) {
            throw new LearningQuotaException("You have reached today's limit of " + DAILY_LIMIT
                    + " communication exercises. Come back tomorrow.");
        }
        List<String> avoid = attempts.findTop5ByCandidateEmailIgnoreCaseAndTaskTypeOrderByCreatedAtDesc(email,
                type.key()).stream().map(CommunicationAttempt::getTitle).toList();

        // AI outside any transaction.
        CommunicationGenerator.Generated g = generator.generate(type, level, avoid);

        CommunicationAttempt a = new CommunicationAttempt();
        a.setAttemptKey(UUID.randomUUID().toString());
        a.setCandidateEmail(email.toLowerCase(java.util.Locale.ROOT));
        a.setSkill(skill.name());
        a.setLevel(level.name());
        a.setTaskType(type.key());
        a.setTitle(truncate(g.title(), 200));
        a.setTaskJson(ai.toJson(g.task()));
        a.setAnswerJson(ai.toJson(g.answer()));
        a.setCreatedAt(schedule.now());
        return view(tx.execute(s -> attempts.save(a)));
    }

    public AttemptView attempt(String email, String id) {
        entitlements.require(email, LearningTier.GROW);
        return view(find(email, id));
    }

    /** Synthesizes (or returns cached) MP3 audio for a candidate's Listening attempt. */
    public byte[] audio(String email, String id) {
        entitlements.require(email, LearningTier.GROW);
        CommunicationAttempt a = find(email, id);
        if (!Skill.LISTENING.name().equals(a.getSkill())) {
            throw new IllegalArgumentException("Audio is only available for listening exercises");
        }
        byte[] cached = audioCache.get(a.getAttemptKey());
        if (cached != null && cached.length > 0) {
            return cached;
        }
        if (openAiStreamingService == null) {
            return new byte[0];
        }
        JsonNode task = ai.fromJson(a.getTaskJson(), JsonNode.class);
        String script = task.path("script").asText("").trim();
        if (script.isEmpty()) {
            return new byte[0];
        }
        byte[] mp3 = openAiStreamingService.textToSpeech(script);
        if (mp3 != null && mp3.length > 0) {
            audioCache.put(a.getAttemptKey(), mp3);
            return mp3;
        }
        return new byte[0];
    }

    // ── Submit ────────────────────────────────────────────────────────────

    public AttemptView submit(String email, String id, SubmitRequest request) {
        entitlements.require(email, LearningTier.GROW);
        CommunicationAttempt a = find(email, id);
        if (a.isSubmitted()) {
            return view(a); // graded once
        }
        JsonNode task = ai.fromJson(a.getTaskJson(), JsonNode.class);
        JsonNode key = ai.fromJson(a.getAnswerJson() == null ? "{}" : a.getAnswerJson(), JsonNode.class);
        Level level = CommunicationCatalog.level(a.getLevel()).orElse(Level.BEGINNER);

        // Grading (and any AI evaluation) outside a transaction.
        ObjectNode result = switch (a.getSkill()) {
            case "LISTENING", "READING", "ASSESSMENT" -> objective(task, key, request);
            case "SPEAKING" -> speaking(task.path("prompt").asText(), request, level);
            case "WRITING" -> writing(task.path("prompt").asText(), request, level, task.path("minWords").asInt(60),
                    task.path("maxWords").asInt(150));
            case "EXAM" -> exam(task, key, request, level);
            default -> throw new IllegalArgumentException("Unknown exercise");
        };
        if ("LISTENING".equals(a.getSkill())) {
            result.put("script", task.path("script").asText()); // shown after answering
        }

        a.setResponseJson(ai.toJson(request));
        a.setResultJson(ai.toJson(result));
        a.setScore(result.path("score").asInt());
        a.setStatus(CommunicationAttempt.SUBMITTED);
        a.setSubmittedAt(schedule.now());
        return view(tx.execute(s -> attempts.save(a)));
    }

    private ObjectNode objective(JsonNode task, JsonNode key, SubmitRequest request) {
        ObjectNode result = generator.gradeQuestions(task.path("questions"), key, request.answers(), 0);
        if (request.readingSeconds() != null && request.readingSeconds() > 0 && task.has("wordCount")) {
            result.put("readingWpm", Math.round(task.path("wordCount").asInt() * 60f / request.readingSeconds()));
        }
        return result;
    }

    private ObjectNode speaking(String prompt, SubmitRequest request, Level level) {
        String transcript = request.transcript() == null ? "" : request.transcript().trim();
        if (CommunicationGenerator.wordCount(transcript) < MIN_SPOKEN_WORDS) {
            throw new IllegalArgumentException("We could not hear enough. Speak for at least 30 seconds, then submit.");
        }
        int seconds = request.durationSeconds() == null ? 0 : request.durationSeconds();
        return generator.evaluateSpeaking(prompt, transcript, seconds, level);
    }

    private ObjectNode writing(String prompt, SubmitRequest request, Level level, int min, int max) {
        String text = request.text() == null ? "" : request.text().trim();
        int needed = Math.max(20, min / 2);
        if (CommunicationGenerator.wordCount(text) < needed) {
            throw new IllegalArgumentException("Write at least " + needed + " words before submitting.");
        }
        return generator.evaluateWriting(prompt, text, level, min, max);
    }

    /** Grades every section and combines them with {@link #EXAM_WEIGHTS}. */
    private ObjectNode exam(JsonNode task, JsonNode key, SubmitRequest request, Level level) {
        ObjectNode result = ai.mapper().createObjectNode();
        var sections = result.putArray("sections");
        int offset = 0;
        double weighted = 0;
        for (JsonNode s : task.path("sections")) {
            String type = s.path("type").asText();
            ObjectNode graded;
            if (s.has("questions")) {
                graded = generator.gradeQuestions(s.path("questions"), key, request.answers(), offset);
                offset += s.path("questions").size();
                if ("LISTENING".equals(type)) {
                    graded.put("script", s.path("script").asText());
                }
            } else if ("WRITING".equals(type)) {
                graded = writing(s.path("prompt").asText(), request, level, s.path("minWords").asInt(60),
                        s.path("maxWords").asInt(150));
            } else {
                graded = speaking(s.path("prompt").asText(), request, level);
            }
            graded.put("type", type);
            sections.add(graded);
            weighted += graded.path("score").asInt() * EXAM_WEIGHTS.getOrDefault(type, 0) / 100.0;
        }
        int score = (int) Math.round(weighted);
        result.put("score", score);
        result.put("cefr", CommunicationCatalog.cefr(score));
        return result;
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private CommunicationAttempt find(String email, String id) {
        return attempts.findByAttemptKeyAndCandidateEmailIgnoreCase(id, email)
                .orElseThrow(() -> new ResourceNotFoundException("Exercise not found"));
    }

    private AttemptView view(CommunicationAttempt a) {
        JsonNode task = ai.fromJson(a.getTaskJson(), JsonNode.class);
        JsonNode result = a.getResultJson() == null ? null : ai.fromJson(a.getResultJson(), JsonNode.class);
        return new AttemptView(a.getAttemptKey(), a.getSkill(), a.getLevel(), a.getTaskType(), a.getTitle(),
                a.getStatus(), task, result, a.getScore(), CommunicationCatalog.cefr(a.getScore()), a.getCreatedAt(),
                a.getSubmittedAt());
    }

    private static AttemptSummary summary(CommunicationAttempt a) {
        return new AttemptSummary(a.getAttemptKey(), a.getSkill(), a.getLevel(), a.getTaskType(), a.getTitle(),
                a.getStatus(), a.getScore(), CommunicationCatalog.cefr(a.getScore()), a.getCreatedAt());
    }

    private static String truncate(String s, int max) {
        return s == null ? "" : s.length() <= max ? s : s.substring(0, max);
    }
}
