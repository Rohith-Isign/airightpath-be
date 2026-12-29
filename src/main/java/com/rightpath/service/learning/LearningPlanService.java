package com.rightpath.service.learning;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rightpath.dto.learning.LearningDtos.CodeExample;
import com.rightpath.dto.learning.LearningDtos.Exercise;
import com.rightpath.dto.learning.LearningDtos.LessonSection;
import com.rightpath.dto.learning.LearningDtos.LessonView;
import com.rightpath.dto.learning.LearningDtos.PlanView;
import com.rightpath.dto.learning.LearningDtos.ProgressView;
import com.rightpath.dto.learning.LearningDtos.SkillGap;
import com.rightpath.dto.learning.LearningDtos.SkillGapReport;
import com.rightpath.dto.learning.LearningDtos.TopicView;
import com.rightpath.entity.learning.LearningPlan;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.entity.learning.LearningTopicTest;
import com.rightpath.enums.LearningTier;
import com.rightpath.enums.ResultLevel;
import com.rightpath.exceptions.AiServiceException;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.repository.learning.LearningTopicRepository;
import com.rightpath.repository.learning.LearningTopicTestRepository;

/**
 * The personalised learning plan: a topic roadmap built from a candidate's
 * validated skill gaps, and the W3Schools-style lesson behind each topic.
 *
 * <p>Business rules:</p>
 * <ul>
 *   <li><b>Grounded in gaps.</b> The model proposes topics, but a topic whose
 *       skill is not one of the candidate's gaps is dropped. Skills cannot be
 *       invented between the evidence and the plan.</li>
 *   <li><b>Learn or Grow opens the roadmap.</b> The plan is shared: Learn teaches
 *       its topics and Grow coaches on them, so either plan lets the candidate
 *       build and read it. Lessons, notes, practice and tests need Learn.</li>
 *   <li><b>Withheld results stay withheld.</b> The plan is built only from
 *       released results; if a level is withheld later, the plan's gaps from it
 *       are dropped and its topics' evidence and baseline score are blanked.</li>
 *   <li><b>Progress survives regeneration.</b> Regenerating keeps any topic with
 *       the same skill and title, with its status, lesson, notes and chat.</li>
 *   <li><b>Regeneration is bounded.</b> Only when newer evidence exists, or at
 *       most once every {@link #REGENERATE_COOLDOWN}, since each one costs a
 *       model call.</li>
 *   <li><b>Completion is earned.</b> A topic becomes COMPLETED only by passing
 *       its topic test (see {@link LearningTestService}); the status endpoint
 *       moves topics between not started and in progress, never to completed.</li>
 *   <li><b>No transaction around the model.</b> Model calls take seconds; a
 *       database connection is only held while saving.</li>
 * </ul>
 */
@Service
public class LearningPlanService {

    private static final Logger log = LoggerFactory.getLogger(LearningPlanService.class);

    /** Include every admin-entered job skill (up to 30) so no required skill is silently dropped. */
    static final int MAX_GAPS_IN_PLAN = 30;
    /** One topic per upskill stage: FOUNDATION, INTERMEDIATE, ADVANCED. */
    static final int MAX_TOPICS_PER_SKILL = 3;
    static final List<String> PROGRAM_STAGES = List.of("FOUNDATION", "INTERMEDIATE", "ADVANCED");
    static final Duration REGENERATE_COOLDOWN = Duration.ofMinutes(10);
    private static final int PLAN_TIMEOUT_SECONDS = 120;
    private static final int LESSON_TIMEOUT_SECONDS = 150;
    /** Bumped whenever the lesson prompt is meaningfully upgraded; older stored lessons auto-upgrade once. */
    static final int CURRENT_LESSON_VERSION = 2;

    private final LearningPlanRepository planRepository;
    private final LearningTopicRepository topicRepository;
    private final LearningTopicTestRepository testRepository;
    private final SkillGapAnalyzer analyzer;
    private final LearningEntitlementService entitlements;
    private final LearningAi ai;
    private final TransactionTemplate tx;

    public LearningPlanService(LearningPlanRepository planRepository, LearningTopicRepository topicRepository,
            LearningTopicTestRepository testRepository, SkillGapAnalyzer analyzer,
            LearningEntitlementService entitlements, LearningAi ai, TransactionTemplate tx) {
        this.planRepository = planRepository;
        this.topicRepository = topicRepository;
        this.testRepository = testRepository;
        this.analyzer = analyzer;
        this.entitlements = entitlements;
        this.ai = ai;
        this.tx = tx;
    }

    // ── Plan ──────────────────────────────────────────────────────────────

    /** The candidate's plan for a job, or 404 when none has been generated yet or admin has not released access. */
    @Transactional(readOnly = true)
    public PlanView getPlan(String email, String jobPrefix) {
        entitlements.requireAny(email, LearningTier.LEARN, LearningTier.GROW);
        if (entitlements.visibleLevels(email, jobPrefix).isEmpty()) {
            throw new ResourceNotFoundException(
                    "Results and roadmap access for " + jobPrefix + " have not been enabled by the administrator yet.");
        }
        LearningPlan plan = planRepository.findByCandidateEmailIgnoreCaseAndJobPrefix(email, jobPrefix)
                .orElseThrow(() -> new ResourceNotFoundException("No learning plan yet for " + jobPrefix));
        return toView(plan, latestEvidence(email, jobPrefix));
    }

    /**
     * Builds the plan from the current gap report, or rebuilds it.
     *
     * <p>Without {@code regenerate}, an existing plan is returned as is: opening
     * the page twice must not cost two model calls.</p>
     */
    public PlanView generatePlan(String email, String jobPrefix, boolean regenerate) {
        entitlements.requireAny(email, LearningTier.LEARN, LearningTier.GROW);
        if (entitlements.visibleLevels(email, jobPrefix).isEmpty()) {
            throw new ResourceNotFoundException(
                    "Results and roadmap access for " + jobPrefix + " have not been enabled by the administrator yet.");
        }
        var existing = planRepository.findByCandidateEmailIgnoreCaseAndJobPrefix(email, jobPrefix);
        SkillGapReport report = analyzer.analyze(email, jobPrefix);

        if (existing.isPresent()) {
            LearningPlan plan = existing.get();
            // Once built, a candidate's roadmap is saved permanently — never regenerate unless explicitly asked.
            if (!regenerate) {
                return tx.execute(s -> toView(plan, report.evidenceAsOf()));
            }
            boolean newerEvidence = report.evidenceAsOf() != null
                    && (plan.getEvidenceAsOf() == null || report.evidenceAsOf().isAfter(plan.getEvidenceAsOf()));
            boolean coolingDown = plan.getUpdatedAt() != null
                    && plan.getUpdatedAt().isAfter(LocalDateTime.now().minus(REGENERATE_COOLDOWN));
            if (!newerEvidence && coolingDown) {
                return tx.execute(s -> toView(plan, report.evidenceAsOf()));
            }
        }

        if (report.sources().isEmpty()) {
            throw new ResourceNotFoundException(
                    "There are no released results for " + jobPrefix + " yet. Once the administrator releases your results, you can build your roadmap.");
        }

        List<SkillGap> gaps = report.gaps().stream().limit(MAX_GAPS_IN_PLAN).toList();
        // Also ensure strong skills from the job posting are tracked in the gap list metadata if needed.
        List<ProposedTopic> proposed = gaps.isEmpty() ? List.of() : proposeTopics(report, gaps);

        PlanView saved = tx.execute(status -> savePlan(email, jobPrefix, report, gaps, proposed));
        log.info("Learning plan for {} / {} {}: {} gaps, {} topics", email, jobPrefix,
                existing.isPresent() ? "regenerated" : "generated", gaps.size(), proposed.size());
        return saved;
    }

    private PlanView savePlan(String email, String jobPrefix, SkillGapReport report, List<SkillGap> gaps,
            List<ProposedTopic> proposed) {
        LocalDateTime now = LocalDateTime.now();
        LearningPlan plan = planRepository.findByCandidateEmailIgnoreCaseAndJobPrefix(email, jobPrefix)
                .orElseGet(() -> {
                    LearningPlan p = new LearningPlan();
                    p.setCandidateEmail(email);
                    p.setJobPrefix(jobPrefix);
                    p.setGeneratedAt(now);
                    return p;
                });
        plan.setJobTitle(report.jobTitle());
        plan.setSkillGapsJson(ai.toJson(gaps));
        plan.setEvidenceAsOf(report.evidenceAsOf());
        plan.setUpdatedAt(now);
        plan = planRepository.save(plan);

        // Keep what the candidate already did on a topic that survives the rebuild.
        Map<String, LearningTopic> previous = new HashMap<>();
        for (LearningTopic t : topicRepository.findByPlanIdOrderByPositionAsc(plan.getId())) {
            previous.put(topicIdentity(t.getSkillName(), t.getTitle()), t);
        }

        List<LearningTopic> topics = new ArrayList<>();
        int position = 0;
        for (ProposedTopic p : proposed) {
            LearningTopic topic = previous.remove(topicIdentity(p.gap.skillName(), p.title));
            if (topic == null) {
                topic = new LearningTopic();
                topic.setTopicKey(UUID.randomUUID().toString());
                topic.setPlanId(plan.getId());
                topic.setCandidateEmail(email);
            }
            topic.setPosition(position++);
            topic.setTitle(p.title);
            topic.setSkillName(p.gap.skillName());
            topic.setPriority(p.gap.priority());
            topic.setEstimatedMinutes(p.minutes);
            topic.setObjectivesJson(ai.toJson(p.objectives));
            topic.setConceptSummary(p.summary);
            topic.setEvidence(String.join(" ", p.gap.evidence().stream().limit(3).toList()));
            topic.setBaselineScore(p.gap.currentScore());
            topic.setSourceStage(p.gap.sourceStage());
            topic.setProgramStage(p.stage);
            topic.setUpdatedAt(now);
            topics.add(topic);
        }
        topicRepository.saveAll(topics);
        // Topics the new evidence no longer calls for. Their notes stay on the
        // candidate's notes list; only the roadmap entry goes.
        topicRepository.deleteAll(previous.values());
        return toView(plan, report.evidenceAsOf());
    }

    /**
     * Asks the model to turn the gaps into study topics, then keeps only the
     * topics that name one of those gaps. Falls back to one plain topic per gap
     * if the model is unavailable, so a plan never fails to appear because of
     * an upstream outage.
     */
    private List<ProposedTopic> proposeTopics(SkillGapReport report, List<SkillGap> gaps) {
        StringBuilder gapText = new StringBuilder();
        for (SkillGap g : gaps) {
            gapText.append("- skill: \"").append(g.skillName()).append("\"; status: ").append(g.status())
                    .append("; score: ").append(g.currentScore() == null ? "not assessed" : g.currentScore() + "/100")
                    .append("; priority: ").append(g.priority()).append("; evidence: ")
                    .append(String.join(" | ", g.evidence().stream().limit(4).toList()));
            if (g.recommendedAction() != null) {
                gapText.append("; evaluator's advice: ").append(g.recommendedAction());
            }
            gapText.append('\n');
        }
        String prompt = """
                Build a study roadmap for a candidate applying for the role "%s".
                Their skill gaps, found from their own interview and assessment answers, are:
                %s
                Each gap becomes a short upskill program of up to %d topics, one per stage, in this order:
                FOUNDATION (the core ideas), INTERMEDIATE (applying them), ADVANCED (what a strong candidate knows).
                Give all three stages for HIGH and MEDIUM priority gaps; FOUNDATION and INTERMEDIATE are enough for LOW.
                Order the gaps HIGH priority first. A topic must target exactly one of the skills above and its "skillName" must be copied
                exactly from the list. Do not add skills that are not in the list. For a skill that was "not assessed",
                write a topic that covers what the role expects, since there is no answer to correct.

                JSON shape:
                {"topics":[{"skillName":"<exactly as listed>","stage":"<FOUNDATION|INTERMEDIATE|ADVANCED>",
                "title":"<short lesson title like a W3Schools chapter>",
                "estimatedMinutes":<15-60>,"objectives":["<what they will be able to do>", "..."],
                "conceptSummary":"<2 sentences: what this topic covers and why it closes the gap>"}]}
                """.formatted(report.jobTitle(), gapText, MAX_TOPICS_PER_SKILL);

        Map<String, SkillGap> byKey = new LinkedHashMap<>();
        gaps.forEach(g -> byKey.put(SkillGapAnalyzer.key(g.skillName()), g));
        List<ProposedTopic> out = new ArrayList<>();
        try {
            JsonNode root = ai.askJson(prompt, PLAN_TIMEOUT_SECONDS);
            Map<String, Integer> perSkill = new HashMap<>();
            JsonNode topics = root.get("topics");
            if (topics != null && topics.isArray()) {
                for (JsonNode t : topics) {
                    SkillGap gap = byKey.get(SkillGapAnalyzer.key(LearningAi.text(t, "skillName", "")));
                    String title = LearningAi.text(t, "title", null);
                    if (gap == null || title == null) {
                        log.debug("Dropped a proposed topic not tied to a known gap: {}", t);
                        continue;
                    }
                    int count = perSkill.merge(SkillGapAnalyzer.key(gap.skillName()), 1, Integer::sum);
                    if (count > MAX_TOPICS_PER_SKILL) {
                        continue;
                    }
                    int minutes = Math.max(10, Math.min(90, t.path("estimatedMinutes").asInt(30)));
                    // The stage the model named, or the next one in order when it named none or an unknown one.
                    String stage = LearningAi.text(t, "stage", "").toUpperCase(java.util.Locale.ROOT);
                    if (!PROGRAM_STAGES.contains(stage)) {
                        stage = PROGRAM_STAGES.get(Math.min(count, PROGRAM_STAGES.size()) - 1);
                    }
                    out.add(new ProposedTopic(gap, truncate(title, 200), minutes,
                            LearningAi.strings(t, "objectives").stream().limit(5).toList(),
                            LearningAi.text(t, "conceptSummary", ""), stage));
                }
            }
        } catch (AiServiceException e) {
            log.warn("Plan topics fell back to one per gap: {}", e.getMessage());
        }
        // Any gap the model skipped still gets a structured 3-stage path: the plan must cover every listed job skill.
        for (SkillGap g : gaps) {
            boolean covered = out.stream().anyMatch(p -> p.gap == g);
            if (!covered) {
                String action = g.recommendedAction() != null ? g.recommendedAction()
                        : "Builds core proficiency in " + g.skillName() + " required for this role.";
                out.add(new ProposedTopic(g, g.skillName() + " Fundamentals", 30,
                        List.of("Explain the core ideas and terminology of " + g.skillName(),
                                "Set up and use " + g.skillName() + " for basic tasks"),
                        action, "FOUNDATION"));
                out.add(new ProposedTopic(g, "Practical " + g.skillName() + " Workflows", 40,
                        List.of("Apply " + g.skillName() + " in real-world project scenarios",
                                "Debug common issues and avoid beginner mistakes"),
                        "Strengthens hands-on usage of " + g.skillName() + " with guided examples and practice.",
                        "INTERMEDIATE"));
                out.add(new ProposedTopic(g, g.skillName() + " Best Practices & Interview Prep", 35,
                        List.of("Follow production best practices in " + g.skillName(),
                                "Answer technical interview questions with confidence"),
                        "Prepares you for deep technical rounds on " + g.skillName() + ".",
                        "ADVANCED"));
            }
        }
        // Keep the gap order (priority first) and, within a skill, foundation before intermediate before advanced.
        List<ProposedTopic> ordered = new ArrayList<>();
        for (SkillGap g : gaps) {
            out.stream().filter(p -> p.gap == g)
                    .sorted(java.util.Comparator.comparingInt(p -> PROGRAM_STAGES.indexOf(p.stage)))
                    .forEach(ordered::add);
        }
        return ordered;
    }

    // ── Topics and lessons ────────────────────────────────────────────────

    /**
     * Moves a topic between NOT_STARTED and IN_PROGRESS. Needs LEARN.
     *
     * <p>COMPLETED is refused here on purpose: a topic is completed by passing its
     * test, so "completed" on the roadmap always means the candidate showed they
     * learned it, not that they clicked a button.</p>
     */
    @Transactional
    public TopicView updateStatus(String email, String topicId, String status) {
        entitlements.require(email, LearningTier.LEARN);
        if (LearningTopic.COMPLETED.equals(status)) {
            throw new IllegalStateException("Pass the topic test to complete this topic.");
        }
        if (!List.of(LearningTopic.NOT_STARTED, LearningTopic.IN_PROGRESS).contains(status)) {
            throw new IllegalArgumentException("Unknown topic status: " + status);
        }
        LearningTopic topic = ownTopic(email, topicId);
        LocalDateTime now = LocalDateTime.now();
        if (LearningTopic.IN_PROGRESS.equals(status) && topic.getStartedAt() == null) {
            topic.setStartedAt(now);
        }
        topic.setCompletedAt(null);
        topic.setStatus(status);
        topic.setUpdatedAt(now);
        return toTopicView(topicRepository.save(topic));
    }

    /**
     * The lesson for a topic, written the first time it is opened and kept, so
     * the page reads the same on every visit and costs one model call per topic.
     * Legacy short lessons saved before {@link #CURRENT_LESSON_VERSION} are
     * automatically upgraded once on open (falling back safely to the stored
     * copy if the AI call fails), preserving all candidate progress and notes.
     * Opening a not-started topic marks it in progress. Needs LEARN.
     */
    public LessonView lesson(String email, String topicId) {
        entitlements.require(email, LearningTier.LEARN);
        LearningTopic topic = tx.execute(s -> ownTopic(email, topicId));
        boolean hasStored = topic.getLessonJson() != null && !topic.getLessonJson().isBlank();
        if (needsLessonUpgrade(topic.getLessonJson())) {
            try {
                JsonNode lesson = ai.askJson(lessonPrompt(topic), LESSON_TIMEOUT_SECONDS);
                if (lesson instanceof ObjectNode obj) {
                    obj.put("lessonVersion", CURRENT_LESSON_VERSION);
                }
                String json = lesson.toString();
                tx.executeWithoutResult(s -> {
                    LearningTopic fresh = ownTopic(email, topicId);
                    // A second tab may have upgraded it meanwhile; keep the first v2 copy.
                    if (needsLessonUpgrade(fresh.getLessonJson())) {
                        fresh.setLessonJson(json);
                        topicRepository.save(fresh);
                    }
                });
            } catch (Exception ex) {
                if (!hasStored) {
                    throw ex;
                }
                log.warn("Could not auto-upgrade lesson {} to v{}; serving existing stored copy: {}",
                        topicId, CURRENT_LESSON_VERSION, ex.getMessage());
            }
        }
        return tx.execute(s -> {
            LearningTopic t = ownTopic(email, topicId);
            if (LearningTopic.NOT_STARTED.equals(t.getStatus())) {
                t.setStatus(LearningTopic.IN_PROGRESS);
                t.setStartedAt(LocalDateTime.now());
                t.setUpdatedAt(LocalDateTime.now());
                topicRepository.save(t);
            }
            return toLessonView(t);
        });
    }

    private boolean needsLessonUpgrade(String lessonJson) {
        if (lessonJson == null || lessonJson.isBlank()) {
            return true;
        }
        JsonNode root = ai.parseObject(lessonJson);
        if (root == null) {
            return true;
        }
        return root.path("lessonVersion").asInt(1) < CURRENT_LESSON_VERSION;
    }

    private String lessonPrompt(LearningTopic topic) {
        return """
                Write a comprehensive, deeply explained tutorial lesson for a job candidate preparing for
                technical interviews. Do NOT give brief 1–2 sentence summaries — every concept must be taught
                clearly, thoroughly, and deeply from first principles to interview mastery.

                Topic: "%s"
                Skill: "%s"
                Objectives: %s
                Why this candidate needs it (from their own interview answers): %s

                Rules:
                - Address the interview evidence directly where it says what was missed or weak.
                - Progress smoothly from Basics → Intermediate → Advanced (5 to 7 sections).
                - In every section's "body", write 3 to 5 clear paragraphs and bullet lists (~180–300 words) covering:
                  1) Plain-English definition and a relatable real-world analogy
                  2) How and why it works under the hood (internal mechanics, rules, and constraints)
                  3) Key syntax, properties, or design patterns (use **bold** and `backticks` for inline code)
                  4) Practical trade-offs (when to use it vs when not to)
                - In every section's "example":
                  * Use code examples where the skill is technical; for non-technical skills use a worked example
                    or model answer with "language": "text".
                  * Include clear inline comments RIGHT INSIDE the code snippet explaining each meaningful line
                    in plain English (use `#` comments for python, shell, yaml, and text; `--` for sql; `//` for
                    java, javascript, typescript, c, cpp, go, etc.). Prefix major steps like `// 1. ...` or `# 1. ...`
                    so beginners can trace the logic effortlessly. Keep code complete, correct, and readable (15–35 lines).
                  * In "explanation", write a guided line-by-line walkthrough explaining what the program accomplishes,
                    why each key line is written in execution order (referencing exact line statements with `backticks`),
                    the expected output, and what would break or change if a critical line were omitted.
                - Use `backticks` cleanly for class/method/keyword names inside tips, keyPoints, useCases, and commonMistakes.

                JSON shape:
                {"introduction":"<4-5 clear sentences: what it is, why interviewers test it, real-world relevance, and lesson flow>",
                 "sections":[{"heading":"<heading>","body":"<deep, multi-paragraph explanation with **bold**, `code`, and bullets>",
                   "example":{"language":"<e.g. java, javascript, python, sql, text>","snippet":"<complete example with # / // inline comments>",
                   "explanation":"<detailed line-by-line walkthrough, execution flow, and expected output>"} or null,
                   "tip":"<practical tip or interviewer insight using `backticks`, or null>"}],
                 "keyPoints":["<clear summary takeaway (1-2 sentences)>"],
                 "useCases":["<concrete real-world engineering scenario (1-2 sentences)>"],
                 "commonMistakes":["<mistake, WHY it happens, and HOW to fix it>"],
                 "exercises":[{"prompt":"<hands-on task>","hint":"<actionable hint>","solution":"<commented worked solution>"}]}
                Give 5 to 7 sections, 5 to 7 key points, 3 to 5 real-world use cases, 4 to 5 common mistakes, and
                2 to 3 exercises (practical coding tasks when the skill is technical).
                """.formatted(topic.getTitle(), topic.getSkillName(),
                String.join("; ", objectives(topic)),
                topic.getEvidence() == null ? "general gap in this skill" : topic.getEvidence());
    }

    private LessonView toLessonView(LearningTopic topic) {
        JsonNode root = ai.parseObject(topic.getLessonJson());
        List<LessonSection> sections = new ArrayList<>();
        List<Exercise> exercises = new ArrayList<>();
        if (root != null) {
            root.path("sections").forEach(s -> {
                JsonNode ex = s.get("example");
                CodeExample example = ex == null || ex.isNull() || LearningAi.text(ex, "snippet", null) == null ? null
                        : new CodeExample(LearningAi.text(ex, "language", "text"), LearningAi.text(ex, "snippet", ""),
                                LearningAi.text(ex, "explanation", null));
                sections.add(new LessonSection(LearningAi.text(s, "heading", ""), LearningAi.text(s, "body", ""),
                        example, LearningAi.text(s, "tip", null)));
            });
            root.path("exercises").forEach(e -> exercises.add(new Exercise(LearningAi.text(e, "prompt", ""),
                    LearningAi.text(e, "hint", null), LearningAi.text(e, "solution", null))));
        }
        // Previous / Next walk the roadmap in order, like the chapter links on a tutorial site.
        List<LearningTopic> siblings = topicRepository.findByPlanIdOrderByPositionAsc(topic.getPlanId());
        String prev = null;
        String next = null;
        for (int i = 0; i < siblings.size(); i++) {
            if (siblings.get(i).getId().equals(topic.getId())) {
                prev = i > 0 ? siblings.get(i - 1).getTopicKey() : null;
                next = i < siblings.size() - 1 ? siblings.get(i + 1).getTopicKey() : null;
            }
        }
        return new LessonView(topic.getTopicKey(), topic.getTitle(), topic.getSkillName(),
                LearningAi.text(root, "introduction", topic.getConceptSummary()), sections,
                LearningAi.strings(root, "keyPoints"), LearningAi.strings(root, "commonMistakes"),
                LearningAi.strings(root, "useCases"), exercises, prev,
                next);
    }

    // ── shared helpers ────────────────────────────────────────────────────

    /**
     * A topic, only if it belongs to the caller. Every topic read goes through
     * here; a topic id belonging to someone else is answered as not found, so it
     * says nothing about whether the id exists.
     */
    public LearningTopic ownTopic(String email, String topicId) {
        return topicRepository.findByTopicKeyAndCandidateEmailIgnoreCase(topicId, email)
                .orElseThrow(() -> new ResourceNotFoundException("Learning topic not found"));
    }

    public List<String> objectives(LearningTopic topic) {
        List<String> list = ai.fromJson(topic.getObjectivesJson(), new TypeReference<List<String>>() {
        });
        return list == null ? List.of() : list;
    }

    /**
     * Marks a topic completed because its test was passed. Called only by
     * {@link LearningTestService}, inside its transaction. The first completion
     * time is kept: re-passing later does not move it.
     */
    void completeByTest(LearningTopic topic) {
        LocalDateTime now = LocalDateTime.now();
        if (topic.getStartedAt() == null) {
            topic.setStartedAt(now);
        }
        if (!LearningTopic.COMPLETED.equals(topic.getStatus())) {
            topic.setStatus(LearningTopic.COMPLETED);
            topic.setCompletedAt(now);
        }
        topic.setUpdatedAt(now);
        topicRepository.save(topic);
    }

    /**
     * What the topic's lesson teaches, in a few lines: the grounding the tutor,
     * the assistant and the test writer are given so they stay on what the
     * candidate actually read. Falls back to the topic summary before the lesson
     * has been written.
     */
    public String lessonOutline(LearningTopic topic) {
        JsonNode lesson = ai.parseObject(topic.getLessonJson());
        if (lesson == null) {
            return "Topic summary: " + (topic.getConceptSummary() == null ? "" : topic.getConceptSummary());
        }
        StringBuilder b = new StringBuilder("The lesson the candidate read covers:\n");
        lesson.path("sections").forEach(s -> {
            String body = LearningAi.text(s, "body", "");
            b.append("- ").append(LearningAi.text(s, "heading", "")).append(": ")
                    .append(body.length() <= 300 ? body : body.substring(0, 300) + "…").append('\n');
        });
        List<String> keyPoints = LearningAi.strings(lesson, "keyPoints");
        if (!keyPoints.isEmpty()) {
            b.append("Key points: ").append(String.join("; ", keyPoints)).append('\n');
        }
        return b.toString();
    }

    /** The candidate's plan for a job, or null when none has been built or admin has not released results. FREE. */
    @Transactional(readOnly = true)
    public PlanView findPlan(String email, String jobPrefix) {
        if (entitlements.visibleLevels(email, jobPrefix).isEmpty()) {
            return null;
        }
        return planRepository.findByCandidateEmailIgnoreCaseAndJobPrefix(email, jobPrefix)
                .map(plan -> toView(plan, latestEvidence(email, jobPrefix))).orElse(null);
    }

    /** A plan by id, only if it belongs to the caller. */
    LearningPlan ownPlan(String email, Long planId) {
        return planRepository.findById(planId).filter(p -> p.getCandidateEmail().equalsIgnoreCase(email))
                .orElseThrow(() -> new ResourceNotFoundException("Learning plan not found"));
    }

    /** A plan by job, only if it belongs to the caller. */
    LearningPlan ownPlan(String email, String jobPrefix) {
        return planRepository.findByCandidateEmailIgnoreCaseAndJobPrefix(email, jobPrefix)
                .orElseThrow(() -> new ResourceNotFoundException("No learning plan yet for " + jobPrefix));
    }

    List<LearningTopic> planTopics(Long planId) {
        return topicRepository.findByPlanIdOrderByPositionAsc(planId);
    }

    public TopicView toTopicView(LearningTopic t) {
        return toTopicView(t, testRepository.findByTopicKeyAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(
                t.getTopicKey(), t.getCandidateEmail()), visibleFor(t.getCandidateEmail(), t.getPlanId()));
    }

    /**
     * @param tests   tests newest first; other topics' tests in the list are ignored
     * @param visible the result levels released to the candidate for this job
     */
    private TopicView toTopicView(LearningTopic t, List<LearningTopicTest> tests, Set<ResultLevel> visible) {
        // A topic whose gap came from a level that has since been withheld keeps its lesson, but not the
        // evidence or score from that result.
        boolean withheld = isWithheld(t.getSourceStage(), visible);
        // Best topic-test score: the one that decided completion.
        Integer testScore = tests.stream()
                .filter(x -> t.getTopicKey().equals(x.getTopicKey()) && x.getScore() != null
                        && LearningTopicTest.KIND_TOPIC.equals(x.getKind()))
                .map(LearningTopicTest::getScore).max(Integer::compare).orElse(null);
        // Latest re-test score: retention is about now, not the best day.
        Integer retestScore = tests.stream()
                .filter(x -> t.getTopicKey().equals(x.getTopicKey()) && x.getScore() != null
                        && LearningTopicTest.KIND_RETEST.equals(x.getKind()))
                .findFirst().map(LearningTopicTest::getScore).orElse(null);
        return new TopicView(t.getTopicKey(), t.getPosition(), t.getTitle(), t.getSkillName(), t.getPriority(),
                t.getEstimatedMinutes(), objectives(t), t.getConceptSummary(), withheld ? null : SkillGapAnalyzer.currentWording(t.getEvidence()),
                withheld ? null : t.getBaselineScore(),
                t.getStatus(), t.getLessonJson() != null, testScore, retestScore, t.getProgramStage());
    }

    private PlanView toView(LearningPlan plan, LocalDateTime latestEvidence) {
        Set<ResultLevel> visible = entitlements.visibleLevels(plan.getCandidateEmail(), plan.getJobPrefix());
        // One query for every test in the plan, rather than one per topic.
        List<LearningTopicTest> tests = testRepository.findByPlanIdAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(
                plan.getId(), plan.getCandidateEmail());
        List<TopicView> topics = topicRepository.findByPlanIdOrderByPositionAsc(plan.getId()).stream()
                .map(t -> toTopicView(t, tests, visible)).toList();
        List<SkillGap> stored = ai.fromJson(plan.getSkillGapsJson(), new TypeReference<List<SkillGap>>() {
        });
        List<SkillGap> gaps = stored == null ? List.of()
                : stored.stream().filter(g -> !isWithheld(g.sourceStage(), visible)).toList();
        boolean outdated = latestEvidence != null
                && (plan.getEvidenceAsOf() == null || latestEvidence.isAfter(plan.getEvidenceAsOf()));
        return new PlanView(plan.getId(), plan.getJobPrefix(), plan.getJobTitle(), plan.getGeneratedAt(),
                plan.getEvidenceAsOf(), outdated, gaps, topics, progress(topics));
    }

    /** True when the stage names a level that is not released. Unknown or missing stages are not withheld. */
    static boolean isWithheld(String stage, Set<ResultLevel> visible) {
        ResultLevel level = ResultLevel.ofStage(stage);
        return level != null && !visible.contains(level);
    }

    private Set<ResultLevel> visibleFor(String email, Long planId) {
        return planRepository.findById(planId).map(p -> entitlements.visibleLevels(email, p.getJobPrefix()))
                .orElse(Set.of());
    }

    static ProgressView progress(List<TopicView> topics) {
        int done = (int) topics.stream().filter(t -> LearningTopic.COMPLETED.equals(t.status())).count();
        int active = (int) topics.stream().filter(t -> LearningTopic.IN_PROGRESS.equals(t.status())).count();
        int pct = topics.isEmpty() ? 0 : Math.round(done * 100f / topics.size());
        return new ProgressView(topics.size(), done, active, pct);
    }

    private LocalDateTime latestEvidence(String email, String jobPrefix) {
        return analyzer.jobs(email).stream().filter(j -> j.jobPrefix().equals(jobPrefix)).findFirst()
                .map(j -> j.evidenceAsOf()).orElse(null);
    }

    private static String topicIdentity(String skill, String title) {
        return SkillGapAnalyzer.key(skill) + "|" + SkillGapAnalyzer.key(title);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private record ProposedTopic(SkillGap gap, String title, int minutes, List<String> objectives, String summary,
            String stage) {
    }
}
