package com.rightpath.service.learning;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.rightpath.dto.learning.LearningDtos.FinalCodingView;
import com.rightpath.dto.learning.LearningDtos.TestQuestionView;
import com.rightpath.dto.learning.LearningDtos.TopicTestScore;
import com.rightpath.dto.learning.LearningDtos.TopicTestView;
import com.rightpath.entity.learning.LearningPlan;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.entity.learning.LearningTopicTest;
import com.rightpath.enums.LearningTier;
import com.rightpath.exceptions.AiServiceException;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.learning.LearningTopicTestRepository;
import com.rightpath.dto.learning.PracticeDtos.ItemSummary;
import com.rightpath.service.learning.practice.PracticeService;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Graded multiple-choice tests on the learning platform: the test at the end of
 * each topic, the re-test on a completed topic, and the final test across a
 * whole plan.
 *
 * <p>Business rules:</p>
 * <ul>
 *   <li><b>Completion is earned.</b> Passing a topic's test (at least
 *       {@value #PASS_MARK}%, the same line the skill gap report uses) is the only
 *       way a topic becomes COMPLETED. A failed test leaves the topic in
 *       progress; the candidate can study and take a new test.</li>
 *   <li><b>Re-test after completion.</b> Only a completed topic can be
 *       re-tested. It uses fresh questions and is compared with the topic test
 *       score, to show whether the learning stuck. A low re-test does not undo
 *       completion; it recommends revising.</li>
 *   <li><b>Final test after the whole plan.</b> Open only when every topic in
 *       the plan is completed. Questions come from every topic and the result is
 *       broken down per topic, so weak topics are named.</li>
 *   <li><b>No rerolling.</b> While a test is open (generated, not submitted),
 *       asking to start the same test returns it rather than writing a new one,
 *       so a candidate cannot skip hard questions by asking again.</li>
 *   <li><b>Answers stay on the server</b> until the test is submitted, and the
 *       first submission stands: submitting again returns the recorded result.</li>
 *   <li><b>Unanswered counts as wrong.</b> The score is out of every question
 *       asked, the same way the interview evaluation treats a skipped answer.</li>
 *   <li><b>Fair options.</b> The model tends to put the right answer first, so
 *       the options are shuffled on the server before they are stored.</li>
 *   <li><b>Fresh questions.</b> Earlier questions on a topic are sent to the
 *       model as "do not repeat", so a retake is a new test, not a memory
 *       exercise.</li>
 * </ul>
 * All of it needs the LEARN tier and is scoped to the caller's own plans.
 */
@Service
public class LearningTestService {

    private static final Logger log = LoggerFactory.getLogger(LearningTestService.class);

    /** Pass line, 0-100. Matches {@link SkillGapAnalyzer#TARGET_SCORE}. */
    static final int PASS_MARK = SkillGapAnalyzer.TARGET_SCORE;
    static final int TOPIC_TEST_SIZE = 10;
    /** Questions per topic in the final test; one each when the plan has many topics. */
    /** Questions per topic in a final test, so every topic is tested properly. */
    static final int FINAL_PER_TOPIC = 5;
    /** Upper bound on the whole test; with many topics each still gets at least 2. */
    static final int FINAL_MAX_QUESTIONS = 40;
    private static final int TEST_TIMEOUT_SECONDS = 150;
    /** How many earlier questions are listed as "do not repeat"; bounds the prompt. */
    private static final int AVOID_LIMIT = 40;

    private final LearningPlanService planService;
    private final LearningEntitlementService entitlements;
    private final LearningTopicTestRepository testRepository;
    private final LearningAi ai;
    private final TransactionTemplate tx;
    private final Random random = new Random();

    /** Up to this many coding problems in a final test, one per programming skill first. */
    static final int FINAL_CODING_MAX = 2;

    private final PracticeService practice;

    /** For tests that need no coding part. */
    public LearningTestService(LearningPlanService planService, LearningEntitlementService entitlements,
            LearningTopicTestRepository testRepository, LearningAi ai, TransactionTemplate tx) {
        this(planService, entitlements, testRepository, ai, tx, null);
    }

    @Autowired
    public LearningTestService(LearningPlanService planService, LearningEntitlementService entitlements,
            LearningTopicTestRepository testRepository, LearningAi ai, TransactionTemplate tx,
            PracticeService practice) {
        this.practice = practice;
        this.planService = planService;
        this.entitlements = entitlements;
        this.testRepository = testRepository;
        this.ai = ai;
        this.tx = tx;
    }

    /** A question as stored: answer and explanation included. Never sent to the client before submission. */
    record StoredQuestion(String id, String topicKey, String topicTitle, String prompt, List<String> options,
            int correctIndex, String explanation, String difficulty) {
    }

    // ── Reading ───────────────────────────────────────────────────────────

    /** A topic's tests, newest first: topic tests and re-tests. */
    @Transactional(readOnly = true)
    public List<TopicTestView> topicTests(String email, String topicId) {
        entitlements.require(email, LearningTier.LEARN);
        LearningTopic topic = planService.ownTopic(email, topicId);
        LearningPlan plan = planService.ownPlan(email, topic.getPlanId());
        List<LearningTopicTest> tests = testRepository.findByTopicKeyAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(
                topicId, email);
        return tests.stream().map(t -> toView(t, plan, topic.getTitle(), tests)).toList();
    }

    /** A plan's final tests, newest first. */
    @Transactional(readOnly = true)
    public List<TopicTestView> finalTests(String email, String jobPrefix) {
        entitlements.require(email, LearningTier.LEARN);
        LearningPlan plan = planService.ownPlan(email, jobPrefix);
        return testRepository.findByPlanIdAndKindAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(plan.getId(),
                LearningTopicTest.KIND_FINAL, email).stream()
                .map(t -> toView(t, plan, finalTitle(plan), List.of())).toList();
    }

    // ── Starting ──────────────────────────────────────────────────────────

    /** Starts (or resumes) a TOPIC test or a RETEST on one topic. */
    public TopicTestView startTopicTest(String email, String topicId, String kindRaw) {
        entitlements.require(email, LearningTier.LEARN);
        String kind = kindRaw == null ? "" : kindRaw.trim().toUpperCase(Locale.ROOT);
        if (!LearningTopicTest.KIND_TOPIC.equals(kind) && !LearningTopicTest.KIND_RETEST.equals(kind)) {
            throw new IllegalArgumentException("Test kind must be TOPIC or RETEST.");
        }
        record Ctx(LearningTopic topic, LearningPlan plan, List<LearningTopicTest> earlier, String outline) {
        }
        Ctx ctx = tx.execute(s -> {
            LearningTopic topic = planService.ownTopic(email, topicId);
            boolean completed = LearningTopic.COMPLETED.equals(topic.getStatus());
            if (LearningTopicTest.KIND_RETEST.equals(kind) && !completed) {
                throw new IllegalStateException("Pass the topic test first; the re-test is for completed topics.");
            }
            if (LearningTopicTest.KIND_TOPIC.equals(kind) && completed) {
                throw new IllegalStateException("You already passed this topic. Take the re-test to check it stuck.");
            }
            return new Ctx(topic, planService.ownPlan(email, topic.getPlanId()),
                    testRepository.findByTopicKeyAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(topicId, email),
                    planService.lessonOutline(topic));
        });

        LearningTopicTest open = openTest(ctx.earlier(), kind);
        if (open != null) {
            return toView(open, ctx.plan(), ctx.topic().getTitle(), ctx.earlier());
        }

        boolean retest = LearningTopicTest.KIND_RETEST.equals(kind);
        LearningTopic topic = ctx.topic();
        String prompt = """
                Write a %s of %d multiple-choice questions on the topic "%s" (skill: %s) for a job candidate.
                Objectives: %s
                %s
                What this candidate's interview showed they missed: %s

                %s
                Every question must be answerable from the topic as taught, unambiguous, factually correct, with
                exactly 4 options and exactly one correct option. Plausible wrong options, no "all of the above".
                Do not repeat or lightly reword any of these earlier questions:
                %s

                JSON shape:
                {"questions":[{"prompt":"<question; code in markdown fences if needed>","options":["a","b","c","d"],
                "correctIndex":<0-3>,"explanation":"<why the answer is right and the others are not>",
                "difficulty":"<FOUNDATIONAL|STANDARD|ADVANCED>"}]}
                """.formatted(retest ? "re-test" : "topic test", TOPIC_TEST_SIZE, topic.getTitle(),
                topic.getSkillName(), String.join("; ", planService.objectives(topic)), ctx.outline(),
                topic.getEvidence() == null ? "general gaps" : topic.getEvidence(),
                retest ? "This is a retention check after the candidate passed the topic: favour applying the ideas "
                        + "to new situations over recalling definitions. Mix: 2 FOUNDATIONAL, 5 STANDARD, 3 ADVANCED."
                        : "Mix: 3 FOUNDATIONAL, 5 STANDARD, 2 ADVANCED. Cover every objective at least once.",
                avoidList(ctx.earlier()));
        JsonNode root = ai.askJson(prompt, TEST_TIMEOUT_SECONDS);
        Map<Integer, LearningTopic> only = Map.of(0, topic);
        List<StoredQuestion> questions = parseQuestions(root, only, TOPIC_TEST_SIZE);

        return tx.execute(s -> {
            // Another tab may have opened one meanwhile; the first one stands.
            List<LearningTopicTest> now = testRepository.findByTopicKeyAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(
                    topicId, email);
            LearningTopicTest existing = openTest(now, kind);
            if (existing != null) {
                return toView(existing, ctx.plan(), topic.getTitle(), now);
            }
            LearningTopicTest saved = testRepository.save(newTest(email, ctx.plan().getId(), topicId, kind, questions));
            log.info("Started {} test {} on topic {} ({} questions) for {}", kind, saved.getTestKey(), topicId,
                    questions.size(), email);
            List<LearningTopicTest> all = new ArrayList<>(now);
            all.add(0, saved);
            return toView(saved, ctx.plan(), topic.getTitle(), all);
        });
    }

    /** Starts (or resumes) the final test across every topic of a plan. Needs every topic completed. */
    public TopicTestView startFinalTest(String email, String jobPrefix) {
        entitlements.require(email, LearningTier.LEARN);
        record Ctx(LearningPlan plan, List<LearningTopic> topics, List<LearningTopicTest> earlier,
                Map<String, String> outlines) {
        }
        Ctx ctx = tx.execute(s -> {
            LearningPlan plan = planService.ownPlan(email, jobPrefix);
            List<LearningTopic> topics = planService.planTopics(plan.getId());
            long left = topics.stream().filter(t -> !LearningTopic.COMPLETED.equals(t.getStatus())).count();
            if (topics.isEmpty() || left > 0) {
                throw new IllegalStateException("Complete every topic in your plan before the final test ("
                        + left + " of " + topics.size() + " still to pass).");
            }
            Map<String, String> outlines = new LinkedHashMap<>();
            topics.forEach(t -> outlines.put(t.getTopicKey(), planService.lessonOutline(t)));
            return new Ctx(plan, topics,
                    testRepository.findByPlanIdAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(plan.getId(), email),
                    outlines);
        });
        String title = finalTitle(ctx.plan());
        LearningTopicTest open = openTest(ctx.earlier(), LearningTopicTest.KIND_FINAL);
        if (open != null) {
            return toView(open, ctx.plan(), title, List.of());
        }

        int perTopic = finalPerTopic(ctx.topics().size());
        // Every topic of the plan is covered; none is dropped.
        List<LearningTopic> covered = ctx.topics();
        Map<Integer, LearningTopic> byIndex = new LinkedHashMap<>();
        StringBuilder topicList = new StringBuilder();
        for (int i = 0; i < covered.size(); i++) {
            LearningTopic t = covered.get(i);
            byIndex.put(i, t);
            topicList.append(i).append(". \"").append(t.getTitle()).append("\" (skill: ").append(t.getSkillName())
                    .append(")\n").append(LearnTutorService.abbreviate(ctx.outlines().get(t.getTopicKey()), 600))
                    .append('\n');
        }
        int size = covered.size() * perTopic;
        String prompt = """
                Write a final test of %d multiple-choice questions for a candidate who has completed every topic of
                their learning plan for the job "%s". Write exactly %d question(s) per topic, for these topics:
                %s
                Favour applying the ideas over recalling definitions; mostly STANDARD with some ADVANCED.
                Every question must be unambiguous, factually correct, with exactly 4 options and exactly one correct.
                Do not repeat or lightly reword any of these earlier questions:
                %s

                JSON shape:
                {"questions":[{"topicIndex":<the topic number above>,"prompt":"<question>","options":["a","b","c","d"],
                "correctIndex":<0-3>,"explanation":"<why>","difficulty":"<FOUNDATIONAL|STANDARD|ADVANCED>"}]}
                """.formatted(size, ctx.plan().getJobTitle(), perTopic, topicList, avoidList(ctx.earlier()));
        JsonNode root = ai.askJson(prompt, TEST_TIMEOUT_SECONDS);
        List<StoredQuestion> questions = parseQuestions(root, byIndex, size);
        List<CodingTask> coding = pickCoding(email, ctx.topics());

        return tx.execute(s -> {
            List<LearningTopicTest> now = testRepository.findByPlanIdAndKindAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(
                    ctx.plan().getId(), LearningTopicTest.KIND_FINAL, email);
            LearningTopicTest existing = openTest(now, LearningTopicTest.KIND_FINAL);
            if (existing != null) {
                return toView(existing, ctx.plan(), title, List.of());
            }
            LearningTopicTest fresh = newTest(email, ctx.plan().getId(), null, LearningTopicTest.KIND_FINAL, questions);
            if (!coding.isEmpty()) {
                fresh.setCodingJson(ai.toJson(coding));
            }
            LearningTopicTest saved = testRepository.save(fresh);
            log.info("Started final test {} on plan {} ({} questions) for {}", saved.getTestKey(), jobPrefix,
                    questions.size(), email);
            return toView(saved, ctx.plan(), title, List.of());
        });
    }

    // ── Submitting ────────────────────────────────────────────────────────

    /**
     * Marks a test. The first submission stands; a second returns it unchanged.
     * Passing a TOPIC test completes the topic.
     */
    @Transactional
    public TopicTestView submit(String email, String testId, Map<String, Integer> answers) {
        return submit(email, testId, answers, null, null);
    }

    /** {@code warnings} and {@code endReason} come from the proctored exam screen; null on tests without one. */
    @Transactional
    public TopicTestView submit(String email, String testId, Map<String, Integer> answers, Integer warnings,
            String endReason) {
        entitlements.require(email, LearningTier.LEARN);
        LearningTopicTest test = testRepository.findByTestKeyAndCandidateEmailIgnoreCase(testId, email)
                .orElseThrow(() -> new ResourceNotFoundException("Test not found"));
        LearningPlan plan = planService.ownPlan(email, test.getPlanId());

        if (!LearningTopicTest.SUBMITTED.equals(test.getStatus())) {
            List<StoredQuestion> questions = questions(test);
            Map<String, Integer> clean = validAnswers(questions, answers == null ? Map.of() : answers);
            Marked marked = mark(questions, clean);
            test.setAnswersJson(ai.toJson(clean));
            test.setCorrectCount(marked.correct());
            test.setScore(marked.score());
            List<FinalCodingView> codingNow = codingViews(email, test);
            test.setPassed(finalPassed(marked.score(), solvedCount(codingNow), codingNow.size()));
            test.setWarnings(warnings);
            test.setEndReason(endReason == null || endReason.isBlank() ? null : endReason.trim());
            test.setStatus(LearningTopicTest.SUBMITTED);
            test.setSubmittedAt(LocalDateTime.now());
            testRepository.save(test);
            if (LearningTopicTest.KIND_TOPIC.equals(test.getKind()) && Boolean.TRUE.equals(test.getPassed())) {
                planService.completeByTest(planService.ownTopic(email, test.getTopicKey()));
            }
            log.info("Submitted {} test {}: {}/{} ({}%) for {}", test.getKind(), testId, marked.correct(),
                    questions.size(), marked.score(), email);
        }

        if (LearningTopicTest.KIND_FINAL.equals(test.getKind())) {
            return toView(test, plan, finalTitle(plan), List.of());
        }
        LearningTopic topic = planService.ownTopic(email, test.getTopicKey());
        return toView(test, plan, topic.getTitle(),
                testRepository.findByTopicKeyAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(topic.getTopicKey(), email));
    }

    // ── Final test: coding part ───────────────────────────────────────────

    /** A coding problem as stored on a final test. */
    record CodingTask(String itemId, String title, String skill, String subjectTitle, String difficulty) {
    }

    /**
     * One coding problem per programming skill in the plan, up to {@link #FINAL_CODING_MAX}.
     * A plan with no programming skill (aptitude, communication) has no coding part.
     * Picking never fails the test: a problem that cannot be written is skipped.
     */
    private List<CodingTask> pickCoding(String email, List<LearningTopic> topics) {
        if (practice == null) {
            return List.of();
        }
        List<String> skills = topics.stream().map(LearningTopic::getSkillName).distinct().toList();
        List<CodingTask> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int round = 0; round < FINAL_CODING_MAX && out.size() < FINAL_CODING_MAX; round++) {
            for (String skill : skills) {
                if (out.size() >= FINAL_CODING_MAX) {
                    break;
                }
                try {
                    for (ItemSummary i : practice.finalCoding(email, skill, round + 1)) {
                        if (seen.add(i.id())) {
                            out.add(new CodingTask(i.id(), i.title(), skill, PracticeService.subjectTitle(skill),
                                    i.difficulty()));
                            break;
                        }
                    }
                } catch (RuntimeException e) {
                    log.warn("No coding problem for final test skill {} ({}): {}", skill, email, e.getMessage());
                }
            }
            if (out.isEmpty()) {
                break;
            }
        }
        return out;
    }

    private List<FinalCodingView> codingViews(String email, LearningTopicTest t) {
        if (t.getCodingJson() == null || t.getCodingJson().isBlank()) {
            return List.of();
        }
        List<CodingTask> tasks = ai.fromJson(t.getCodingJson(), new TypeReference<List<CodingTask>>() {
        });
        Map<String, String> status = practice == null ? Map.of()
                : practice.statuses(email, tasks.stream().map(CodingTask::itemId).toList());
        return tasks.stream().map(c -> new FinalCodingView(c.itemId(), c.title(), c.skill(), c.subjectTitle(),
                c.difficulty(), status.getOrDefault(c.itemId(), "NOT_STARTED"))).toList();
    }

    private static int solvedCount(List<FinalCodingView> coding) {
        return (int) coding.stream().filter(c -> "SOLVED".equals(c.status())).count();
    }

    /** Questions per topic: 5, fewer for a long plan, never under 2 so no topic is skipped. */
    static int finalPerTopic(int topics) {
        if (topics <= 0) {
            return FINAL_PER_TOPIC;
        }
        return Math.max(2, Math.min(FINAL_PER_TOPIC, FINAL_MAX_QUESTIONS / topics));
    }

    /** At least half the coding problems, rounded up. */
    static int codingToPass(int codingTotal) {
        return (codingTotal + 1) / 2;
    }

    /** A final test passes with the MCQ pass mark and enough coding problems solved. */
    static boolean finalPassed(int mcqScore, int codingSolved, int codingTotal) {
        return mcqScore >= PASS_MARK && codingSolved >= codingToPass(codingTotal);
    }

    // ── Rules, kept pure so they can be tested without a database ────────

    record Marked(int correct, int score, List<TopicTestScore> perTopic) {
    }

    /** Scores a test. Unanswered questions count as wrong; the score is out of every question asked. */
    static Marked mark(List<StoredQuestion> questions, Map<String, Integer> answers) {
        int correct = 0;
        Map<String, int[]> byTopic = new LinkedHashMap<>();
        Map<String, String> titles = new LinkedHashMap<>();
        for (StoredQuestion q : questions) {
            boolean right = Integer.valueOf(q.correctIndex()).equals(answers.get(q.id()));
            if (right) {
                correct++;
            }
            int[] tally = byTopic.computeIfAbsent(q.topicKey(), k -> new int[2]);
            tally[0] += right ? 1 : 0;
            tally[1]++;
            titles.putIfAbsent(q.topicKey(), q.topicTitle());
        }
        List<TopicTestScore> perTopic = new ArrayList<>();
        byTopic.forEach((key, t) -> {
            int s = percent(t[0], t[1]);
            perTopic.add(new TopicTestScore(key, titles.get(key), t[0], t[1], s, s >= PASS_MARK));
        });
        return new Marked(correct, percent(correct, questions.size()), perTopic);
    }

    static int percent(int correct, int total) {
        return total == 0 ? 0 : Math.round(correct * 100f / total);
    }

    /** Keeps answers to questions in this test with an option that exists; anything else is refused. */
    static Map<String, Integer> validAnswers(List<StoredQuestion> questions, Map<String, Integer> answers) {
        Map<String, StoredQuestion> byId = questions.stream()
                .collect(Collectors.toMap(StoredQuestion::id, q -> q));
        Map<String, Integer> clean = new LinkedHashMap<>();
        answers.forEach((id, index) -> {
            StoredQuestion q = byId.get(id);
            if (q == null) {
                throw new IllegalArgumentException("That question is not part of this test.");
            }
            if (index != null) {
                if (index < 0 || index >= q.options().size()) {
                    throw new IllegalArgumentException("That option does not exist.");
                }
                clean.put(id, index);
            }
        });
        return clean;
    }

    /** The open (generated, not submitted) test of this kind, newest first, if any. */
    static LearningTopicTest openTest(List<LearningTopicTest> tests, String kind) {
        return tests.stream()
                .filter(t -> kind.equals(t.getKind()) && LearningTopicTest.GENERATED.equals(t.getStatus()))
                .findFirst().orElse(null);
    }

    /**
     * Reads the model's questions. A structurally broken question is dropped
     * rather than shown, duplicates are dropped, and options are shuffled so the
     * correct answer is not always in the same place. Fewer than half the
     * questions asked for is treated as a failed generation.
     */
    List<StoredQuestion> parseQuestions(JsonNode root, Map<Integer, LearningTopic> topics, int wanted) {
        List<StoredQuestion> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        LearningTopic single = topics.size() == 1 ? topics.values().iterator().next() : null;
        for (JsonNode q : root.path("questions")) {
            String text = LearningAi.text(q, "prompt", null);
            List<String> options = new ArrayList<>(LearningAi.strings(q, "options"));
            int correct = q.path("correctIndex").asInt(-1);
            LearningTopic topic = single != null ? single : topics.get(q.path("topicIndex").asInt(-1));
            if (text == null || topic == null || options.size() < 2 || options.size() > 6 || correct < 0
                    || correct >= options.size() || !seen.add(SkillGapAnalyzer.key(text))) {
                continue;
            }
            String answer = options.get(correct);
            Collections.shuffle(options, random);
            out.add(new StoredQuestion(UUID.randomUUID().toString(), topic.getTopicKey(), topic.getTitle(), text,
                    options, options.indexOf(answer), LearningAi.text(q, "explanation", null),
                    difficulty(LearningAi.text(q, "difficulty", "STANDARD"))));
            if (out.size() >= wanted) {
                break;
            }
        }
        if (out.size() < Math.max(1, wanted / 2)) {
            throw new AiServiceException("Could not write the test right now, please try again");
        }
        return out;
    }

    // ── mapping ───────────────────────────────────────────────────────────

    private LearningTopicTest newTest(String email, Long planId, String topicKey, String kind,
            List<StoredQuestion> questions) {
        LearningTopicTest t = new LearningTopicTest();
        t.setTestKey(UUID.randomUUID().toString());
        t.setCandidateEmail(email);
        t.setPlanId(planId);
        t.setTopicKey(topicKey);
        t.setKind(kind);
        t.setStatus(LearningTopicTest.GENERATED);
        t.setQuestionsJson(ai.toJson(questions));
        t.setTotalQuestions(questions.size());
        t.setCreatedAt(LocalDateTime.now());
        return t;
    }

    private List<StoredQuestion> questions(LearningTopicTest t) {
        List<StoredQuestion> list = ai.fromJson(t.getQuestionsJson(), new TypeReference<List<StoredQuestion>>() {
        });
        return list == null ? List.of() : list;
    }

    private Map<String, Integer> answers(LearningTopicTest t) {
        Map<String, Integer> map = t.getAnswersJson() == null ? null
                : ai.fromJson(t.getAnswersJson(), new TypeReference<Map<String, Integer>>() {
                });
        return map == null ? Map.of() : map;
    }

    /**
     * @param topicTests the topic's tests, used to find the topic-test score a
     *                   re-test is compared with
     */
    private TopicTestView toView(LearningTopicTest t, LearningPlan plan, String title,
            List<LearningTopicTest> topicTests) {
        boolean submitted = LearningTopicTest.SUBMITTED.equals(t.getStatus());
        List<StoredQuestion> questions = questions(t);
        Map<String, Integer> answers = answers(t);
        List<TestQuestionView> views = questions.stream().map(q -> {
            Integer selected = answers.get(q.id());
            return new TestQuestionView(q.id(), q.topicKey(), q.topicTitle(), q.prompt(), q.options(), q.difficulty(),
                    selected,
                    submitted ? q.correctIndex() : null,
                    submitted ? Integer.valueOf(q.correctIndex()).equals(selected) : null,
                    submitted ? q.explanation() : null);
        }).toList();
        Integer previous = null;
        if (LearningTopicTest.KIND_RETEST.equals(t.getKind())) {
            previous = topicTests.stream()
                    .filter(x -> LearningTopicTest.KIND_TOPIC.equals(x.getKind()) && x.getScore() != null)
                    .map(LearningTopicTest::getScore).max(Integer::compare).orElse(null);
        }
        List<TopicTestScore> perTopic = submitted ? mark(questions, answers).perTopic() : List.of();
        List<FinalCodingView> coding = codingViews(t.getCandidateEmail(), t);
        return new TopicTestView(t.getTestKey(), t.getKind(), plan.getJobPrefix(), t.getTopicKey(), title,
                t.getStatus(), PASS_MARK, views, t.getScore(), t.getCorrectCount(), t.getTotalQuestions(),
                t.getPassed(), previous, perTopic, t.getCreatedAt(), t.getSubmittedAt(), coding,
                codingToPass(coding.size()));
    }

    private List<String> avoidPrompts(List<LearningTopicTest> earlier) {
        List<String> prompts = new ArrayList<>();
        for (LearningTopicTest t : earlier) {
            for (StoredQuestion q : questions(t)) {
                prompts.add(q.prompt());
                if (prompts.size() >= AVOID_LIMIT) {
                    return prompts;
                }
            }
        }
        return prompts;
    }

    private String avoidList(List<LearningTopicTest> earlier) {
        List<String> prompts = avoidPrompts(earlier);
        return prompts.isEmpty() ? "(none yet)"
                : prompts.stream().map(p -> "- " + LearnTutorService.abbreviate(p, 160)).collect(Collectors.joining("\n"));
    }

    private static String finalTitle(LearningPlan plan) {
        return "Final test: " + (plan.getJobTitle() == null ? plan.getJobPrefix() : plan.getJobTitle());
    }

    private static String difficulty(String d) {
        String up = d.toUpperCase(Locale.ROOT);
        return List.of("FOUNDATIONAL", "STANDARD", "ADVANCED").contains(up) ? up : "STANDARD";
    }
}
