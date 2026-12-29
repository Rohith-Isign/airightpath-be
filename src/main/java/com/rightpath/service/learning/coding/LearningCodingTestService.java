package com.rightpath.service.learning.coding;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rightpath.dto.CodeSubmissionResponseDTO;
import com.rightpath.dto.TestCaseDTO;
import com.rightpath.dto.learning.CodingTestDtos.Answer;
import com.rightpath.dto.learning.CodingTestDtos.AssignRequest;
import com.rightpath.dto.learning.CodingTestDtos.AssignedTest;
import com.rightpath.dto.learning.CodingTestDtos.AttemptView;
import com.rightpath.dto.learning.CodingTestDtos.PaperView;
import com.rightpath.dto.learning.CodingTestDtos.RunRequest;
import com.rightpath.dto.learning.CodingTestDtos.SubmitRequest;
import com.rightpath.dto.learning.CodingTestDtos.Summary;
import com.rightpath.entity.QuestionBankAssignment;
import com.rightpath.entity.QuestionBankItem;
import com.rightpath.entity.learning.LearningCodingAttempt;
import com.rightpath.enums.LearningTier;
import com.rightpath.enums.AssessmentType;
import com.rightpath.enums.ExecutionStatus;
import com.rightpath.repository.AssessmentRepository;
import com.rightpath.repository.QuestionBankAssignmentRepository;
import com.rightpath.repository.QuestionBankItemRepository;
import com.rightpath.repository.learning.LearningCodingAttemptRepository;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.repository.learning.LearningTopicRepository;
import com.rightpath.service.ExamSessionLock;
import com.rightpath.service.impl.CodeExecutionEngine;
import com.rightpath.service.impl.CodeExecutionEngine.CaseOutcome;
import com.rightpath.service.impl.CodeExecutionEngine.ExecutionReport;
import com.rightpath.service.impl.CodeExecutionEngine.RunCase;
import com.rightpath.service.learning.LearningEntitlementService;
import com.rightpath.service.learning.practice.CodingQuestionSupply;
import com.rightpath.util.BusinessSchedule;

/**
 * Proctored coding tests on the learning platform, sat in the L1 coding exam screen.
 *
 * <p>Papers come from the coding question bank: questions earlier L1 papers used for the job, topped up from other
 * jobs when there are too few. Questions the candidate has not seen are picked first, at random. Questions on an L1
 * paper they have been assigned but not yet taken are never used, or practice would show them their real exam.</p>
 *
 * <p>Runs are kept out of the L1 submissions table: L1 results read a candidate's latest run by job and question
 * number, so a learning run stored there would replace a real one. Grading runs the code here, against the stored
 * test cases; nothing the browser says about a score is used.</p>
 */
@Service
public class LearningCodingTestService {

    private static final Logger log = LoggerFactory.getLogger(LearningCodingTestService.class);

    /** The same line as topic tests and the gap report. */
    static final int PASS_PERCENT = 70;
    /** Time allowed past the deadline for the automatic submit to arrive. */
    static final Duration GRACE = Duration.ofMinutes(2);
    /** Tests a day that may have new questions written for them; after that, seen ones are asked again. */
    static final int WRITTEN_TESTS_PER_DAY = 5;
    static final String LOCK_KIND = "learning-coding";

    private final LearningCodingAttemptRepository attempts;
    private final QuestionBankItemRepository bank;
    private final QuestionBankAssignmentRepository assignments;
    private final AssessmentRepository assessments;
    private final LearningPlanRepository plans;
    private final LearningTopicRepository topics;
    private final CodingQuestionSupply supply;
    private final LearningEntitlementService entitlements;
    private final CodeExecutionEngine engine;
    private final ExamSessionLock sessionLock;
    private final BusinessSchedule schedule;
    private final ObjectMapper json;
    private final Random random;

    @Autowired
    public LearningCodingTestService(LearningCodingAttemptRepository attempts, QuestionBankItemRepository bank,
            QuestionBankAssignmentRepository assignments, AssessmentRepository assessments, LearningPlanRepository plans,
            LearningTopicRepository topics, CodingQuestionSupply supply, LearningEntitlementService entitlements, CodeExecutionEngine engine, ExamSessionLock sessionLock,
            BusinessSchedule schedule, ObjectMapper json) {
        this(attempts, bank, assignments, assessments, plans, topics, supply, entitlements, engine, sessionLock, schedule, json,
                new Random());
    }

    LearningCodingTestService(LearningCodingAttemptRepository attempts, QuestionBankItemRepository bank,
            QuestionBankAssignmentRepository assignments, AssessmentRepository assessments, LearningPlanRepository plans,
            LearningTopicRepository topics, CodingQuestionSupply supply, LearningEntitlementService entitlements, CodeExecutionEngine engine, ExamSessionLock sessionLock,
            BusinessSchedule schedule, ObjectMapper json, Random random) {
        this.attempts = attempts;
        this.bank = bank;
        this.assignments = assignments;
        this.assessments = assessments;
        this.plans = plans;
        this.topics = topics;
        this.supply = supply;
        this.entitlements = entitlements;
        this.engine = engine;
        this.sessionLock = sessionLock;
        this.schedule = schedule;
        this.json = json;
        this.random = random;
    }

    // ── Rules ─────────────────────────────────────────────────────────────

    static final int PRACTICE_QUESTIONS = 2;
    /** Questions on a weekly or final test, as on an L1 coding paper. */
    static final int ASSIGNED_QUESTIONS = 6;

    /** 25 minutes a question, the L1 default. */
    static int durationMinutes(int questions) {
        return questions * 25;
    }

    static String kindOf(String raw) {
        String kind = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!Set.of(LearningCodingAttempt.KIND_PRACTICE, LearningCodingAttempt.KIND_WEEKLY,
                LearningCodingAttempt.KIND_FINAL).contains(kind)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown test type.");
        }
        return kind;
    }

    // ── Starting ──────────────────────────────────────────────────────────

    /**
     * Practice: picks a paper, or hands back the unfinished one. Weekly and final: the test the admin assigned.
     * The questions are sent by {@link #begin}.
     */
    public AttemptView start(String email, String jobPrefix, String rawKind) {
        String kind = kindOf(rawKind);
        if (!LearningCodingAttempt.KIND_PRACTICE.equals(kind)) {
            entitlements.require(email, LearningTier.LEARN);
            LearningCodingAttempt open = open(history(email, jobPrefix.trim()), kind);
            if (open == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "This test has not been assigned to you yet. Your administrator assigns it.");
            }
            requireOpened(open);
            return view(open);
        }
        String job = requireJob(email, jobPrefix);
        List<LearningCodingAttempt> history = history(email, job);
        // Handed back, not redrawn, so leaving the page cannot be used to fish for easier questions.
        for (LearningCodingAttempt a : history) {
            if (a.getKind().equals(kind) && LearningCodingAttempt.STARTED.equals(a.getStatus())) {
                return view(a);
            }
        }

        List<QuestionBankItem> picked = pickOrSupply(email, job, PRACTICE_QUESTIONS);
        if (picked.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "We could not prepare coding questions just now. Please try again in a minute.");
        }
        ArrayNode paper = json.createArrayNode();
        for (QuestionBankItem item : picked) {
            ObjectNode question = (ObjectNode) parse(item.getContent());
            question.put("id", paper.size() + 1);
            paper.add(question);
        }

        LearningCodingAttempt a = new LearningCodingAttempt();
        a.setAttemptKey(UUID.randomUUID().toString());
        a.setCandidateEmail(email);
        a.setJobPrefix(job);
        a.setKind(kind);
        a.setQuestionsJson(paper.toString());
        a.setBankIdsJson(write(picked.stream().map(QuestionBankItem::getId).toList()));
        a.setDurationMinutes(durationMinutes(paper.size()));
        a.setCreatedAt(schedule.now());
        return view(attempts.save(a));
    }

    /** Opens the paper. The clock starts on the first call only, so a reload does not add time. */
    public PaperView begin(String email, String key) {
        LearningCodingAttempt a = own(email, key);
        if (a.getStartedAt() == null) {
            requireOpened(a);
            if (missed(a)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "The last date for this test has passed. Ask your administrator to assign it again.");
            }
            a.setStartedAt(schedule.now());
            a = attempts.save(a);
        }
        if (closeIfExpired(a) || LearningCodingAttempt.SUBMITTED.equals(a.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This test has already ended.");
        }
        long left = Math.max(0, Duration.between(schedule.now(), deadline(a)).toSeconds());
        return new PaperView(view(a), a.getQuestionsJson(), left);
    }

    private void requireOpened(LearningCodingAttempt a) {
        if (a.getStartedAt() == null && a.getOpensAt() != null && schedule.now().isBefore(a.getOpensAt())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This test opens on " + schedule.format(a.getOpensAt()) + ".");
        }
    }

    /** Assigned, never opened, and its last date is gone. A test already running keeps its full time. */
    private boolean missed(LearningCodingAttempt a) {
        return LearningCodingAttempt.STARTED.equals(a.getStatus()) && a.getStartedAt() == null && a.getDueAt() != null
                && schedule.now().isAfter(a.getDueAt());
    }

    /** The assigned test of this kind still to be taken or in progress; null when there is none. */
    private LearningCodingAttempt open(List<LearningCodingAttempt> history, String kind) {
        return history.stream().filter(a -> kind.equals(a.getKind())
                && LearningCodingAttempt.STARTED.equals(a.getStatus()) && !missed(a)).findFirst().orElse(null);
    }

    /** A paper from the bank; when it would be short or repeat questions, the bank is topped up first. */
    private List<QuestionBankItem> pickOrSupply(String email, String job, int count) {
        Picked picked = pickCounted(email, job, count);
        if (picked.unseen() >= count) {
            return picked.items();
        }
        List<String> skills = plans.findByCandidateEmailIgnoreCaseAndJobPrefix(email, job)
                .map(p -> topics.findByPlanIdOrderByPositionAsc(p.getId()).stream().map(t -> t.getSkillName())
                        .filter(java.util.Objects::nonNull).distinct().toList())
                .orElse(List.of());
        supply.reuse(email, job, skills);
        picked = pickCounted(email, job, count);

        long today = attempts.findByCandidateEmailIgnoreCase(email).stream()
                .filter(a -> a.getCreatedAt().isAfter(schedule.now().minusDays(1))).count();
        if (picked.unseen() < count && (picked.items().size() < count || today < WRITTEN_TESTS_PER_DAY)) {
            List<String> titles = bank.findByAssessmentType(AssessmentType.CODING).stream()
                    .filter(i -> job.equalsIgnoreCase(i.getJobPrefix()))
                    .map(i -> parse(i.getContent()).path("title").asText("")).filter(t -> !t.isBlank()).toList();
            supply.write(job, skills, count - picked.unseen(), titles);
            picked = pickCounted(email, job, count);
        }
        return picked.items();
    }

    /** {@code unseen}: how many of the items the candidate has never been asked. */
    private record Picked(List<QuestionBankItem> items, int unseen) {
    }

    List<QuestionBankItem> pick(String email, String job, int count) {
        return pickCounted(email, job, count).items();
    }

    /** Unseen questions first, then the least recently seen; real papers' before supplied ones, the job's own before other jobs'. */
    private Picked pickCounted(String email, String job, int count) {
        Map<Long, LocalDateTime> seenAt = new HashMap<>();
        // Assigned papers carry no bank ids, so their questions are matched by wording.
        Map<String, LocalDateTime> assignedAt = new HashMap<>();
        Set<String> assignedPending = new HashSet<>();
        for (LearningCodingAttempt a : attempts.findByCandidateEmailIgnoreCase(email)) {
            if (a.getAssignedBy() != null) {
                for (JsonNode q : parse(a.getQuestionsJson())) {
                    assignedAt.merge(wording(q), a.getCreatedAt(), LearningCodingTestService::later);
                    if (LearningCodingAttempt.STARTED.equals(a.getStatus())) {
                        assignedPending.add(wording(q));
                    }
                }
            }
            readIds(a.getBankIdsJson()).forEach(id -> seenAt.merge(id, a.getCreatedAt(), LearningCodingTestService::later));
        }
        Set<Long> pending = new HashSet<>();
        for (QuestionBankAssignment given : assignments.findByCandidateEmailIgnoreCase(email)) {
            boolean taken = assessments.findById(given.getAssessmentId()).map(x -> x.isExamAttended()).orElse(true);
            if (taken) {
                LocalDateTime at = given.getAssignedAt() == null ? LocalDateTime.MIN : given.getAssignedAt();
                seenAt.merge(given.getItemId(), at, LearningCodingTestService::later);
            } else {
                pending.add(given.getItemId());
            }
        }

        List<QuestionBankItem> all = new ArrayList<>(bank.findByAssessmentType(AssessmentType.CODING));
        if (!assignedAt.isEmpty()) {
            for (QuestionBankItem i : all) {
                String wording = wording(parse(i.getContent()));
                if (assignedPending.contains(wording)) {
                    pending.add(i.getId());
                }
                if (assignedAt.containsKey(wording)) {
                    seenAt.merge(i.getId(), assignedAt.get(wording), LearningCodingTestService::later);
                }
            }
        }
        // The same question can be kept under two jobs: hide both copies of a pending one, and use only one otherwise.
        Set<String> used = new HashSet<>();
        all.stream().filter(i -> pending.contains(i.getId())).forEach(i -> used.add(i.getContentHash()));

        Collections.shuffle(all, random);
        all.sort(Comparator
                .comparing((QuestionBankItem i) -> seenAt.containsKey(i.getId()))
                .thenComparing(i -> CodingQuestionSupply.ACTOR.equals(i.getCreatedBy()))
                .thenComparing(i -> !job.equalsIgnoreCase(i.getJobPrefix()))
                .thenComparing(i -> seenAt.getOrDefault(i.getId(), LocalDateTime.MIN)));

        List<QuestionBankItem> picked = new ArrayList<>();
        for (QuestionBankItem i : all) {
            if (picked.size() == count) {
                break;
            }
            JsonNode question = parse(i.getContent());
            if (question instanceof ObjectNode && !cases(question).isEmpty() && used.add(i.getContentHash())) {
                picked.add(i);
            }
        }
        return new Picked(picked, (int) picked.stream().filter(i -> !seenAt.containsKey(i.getId())).count());
    }

    /** What makes two questions the same: title and problem text, as in the question bank. */
    private static String wording(JsonNode q) {
        String title = q.path("title").asText(q.path("question").asText(""));
        return (title + "|" + q.path("description").asText("")).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    private static LocalDateTime later(LocalDateTime a, LocalDateTime b) {
        return a.isAfter(b) ? a : b;
    }

    // ── During the test ───────────────────────────────────────────────────

    public CodeSubmissionResponseDTO run(String email, String key, RunRequest req) {
        LearningCodingAttempt a = own(email, key);
        if (LearningCodingAttempt.SUBMITTED.equals(a.getStatus()) || a.getStartedAt() == null || late(a)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This test is not running.");
        }
        JsonNode question = question(a, req.questionId());
        String mode = req.mode() == null ? "RUN" : req.mode().toUpperCase(Locale.ROOT);

        if (!"RUN".equals(mode)) {
            Map<Integer, Answer> answers = readAnswers(a);
            answers.put(req.questionId(), new Answer(req.questionId(), req.language(), req.code()));
            a.setAnswersJson(write(answers.values()));
            attempts.save(a);
        }
        CodeSubmissionResponseDTO out = new CodeSubmissionResponseDTO();
        out.setLanguage(req.language());
        out.setScript(req.code());
        out.setQuestionId(String.valueOf(req.questionId()));
        out.setCreatedAt(LocalDateTime.now());
        out.setTestResults(List.of());
        if ("SAVE".equals(mode)) {
            return out;
        }

        boolean graded = "SUBMIT".equals(mode) || req.customInput() == null;
        List<RunCase> cases = graded ? cases(question) : List.of(RunCase.freeRun(req.customInput()));
        ExecutionReport report = engine.execute(req.code(), req.language(), cases);
        List<TestCaseDTO> results = new ArrayList<>();
        for (CaseOutcome o : report.outcomes()) {
            TestCaseDTO t = new TestCaseDTO();
            t.setInput(o.testCase().input());
            t.setExpectedOutput(o.testCase().expectedOutput());
            t.setActualOutput(o.output());
            t.setQuestionId(out.getQuestionId());
            t.setStatus(o.status());
            t.setExecutionTimeMs(o.durationMs());
            t.setPassed(graded ? o.passed() : null);
            t.setErrorInfo(o.error());
            results.add(t);
        }
        out.setTestResults(results);
        out.setStatus(report.status());
        out.setErrorInfo(report.compileError());
        out.setPassed(graded ? report.status() == ExecutionStatus.PASSED : null);
        out.setPassedCount((int) report.passedCount());
        out.setTotalCount(results.size());
        out.setExecutionTimeMs(report.totalMs());
        return out;
    }

    /** Holds the test for one browser tab, as the L1 exam does. */
    public boolean heartbeat(String email, String key, String sessionId) {
        return sessionLock.claim(LOCK_KIND, own(email, key).getId(), sessionId);
    }

    public void release(String email, String key, String sessionId) {
        sessionLock.release(LOCK_KIND, own(email, key).getId(), sessionId);
    }

    // ── Finishing ─────────────────────────────────────────────────────────

    public AttemptView submit(String email, String key, SubmitRequest req) {
        LearningCodingAttempt a = own(email, key);
        if (LearningCodingAttempt.SUBMITTED.equals(a.getStatus())) {
            return view(a);
        }
        if (a.getStartedAt() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This test has not been started.");
        }
        // Code that arrives after the deadline is not taken; what was saved in time still counts.
        if (!late(a) && req.answers() != null) {
            Map<Integer, Answer> answers = readAnswers(a);
            for (Answer answer : req.answers()) {
                if (answer != null && answer.code() != null && !answer.code().isBlank() && answer.language() != null) {
                    answers.put(answer.questionId(), answer);
                }
            }
            a.setAnswersJson(write(answers.values()));
        }
        a.setWarnings(req.warnings());
        String reason = req.endReason();
        return view(finish(a, reason == null || reason.isBlank() ? null : reason));
    }

    /** Grades the saved code against the stored test cases and closes the attempt. */
    private LearningCodingAttempt finish(LearningCodingAttempt a, String endReason) {
        Map<Integer, Answer> answers = readAnswers(a);
        List<Map<String, Object>> results = new ArrayList<>();
        List<double[]> marks = new ArrayList<>();
        int passed = 0;
        int total = 0;
        for (JsonNode q : parse(a.getQuestionsJson())) {
            List<RunCase> cases = cases(q);
            Answer answer = answers.get(q.path("id").asInt());
            int ok = answer == null ? 0
                    : (int) engine.execute(answer.code(), answer.language(), cases).passedCount();
            passed += ok;
            total += cases.size();
            marks.add(new double[] { ok, cases.size() });
            Map<String, Object> row = new HashMap<>();
            row.put("questionId", q.path("id").asInt());
            row.put("title", q.path("title").asText(""));
            row.put("language", answer == null ? null : answer.language());
            row.put("code", answer == null ? null : answer.code());
            row.put("testsPassed", ok);
            row.put("testsTotal", cases.size());
            results.add(row);
        }
        a.setScore(score(marks));
        a.setTestsPassed(passed);
        a.setTestsTotal(total);
        a.setPassed(a.getScore() >= PASS_PERCENT);
        a.setResultsJson(write(results));
        a.setEndReason(endReason == null ? null : endReason.substring(0, Math.min(300, endReason.length())));
        a.setStatus(LearningCodingAttempt.SUBMITTED);
        a.setSubmittedAt(schedule.now());
        return attempts.save(a);
    }

    /** Every question weighs the same, with part marks for the test cases it passes. */
    static int score(List<double[]> passedOfTotal) {
        return passedOfTotal.isEmpty() ? 0
                : (int) Math.round(passedOfTotal.stream().mapToDouble(m -> m[1] == 0 ? 0 : m[0] / m[1]).average()
                        .orElse(0) * 100);
    }

    private static LocalDateTime deadline(LearningCodingAttempt a) {
        return a.getStartedAt().plusMinutes(a.getDurationMinutes());
    }

    private boolean late(LearningCodingAttempt a) {
        return a.getStartedAt() != null && schedule.now().isAfter(deadline(a).plus(GRACE));
    }

    /** A test the candidate walked away from is graded on the code they saved. */
    private boolean closeIfExpired(LearningCodingAttempt a) {
        if (!LearningCodingAttempt.STARTED.equals(a.getStatus()) || !late(a)) {
            return false;
        }
        finish(a, "Time ran out before the test was submitted");
        return true;
    }

    // ── Roadmap cards ─────────────────────────────────────────────────────

    public Summary summary(String email, String jobPrefix) {
        String job = requireJob(email, jobPrefix);
        List<LearningCodingAttempt> history = history(email, job);
        List<LearningCodingAttempt> practice = done(history, LearningCodingAttempt.KIND_PRACTICE);
        List<LearningCodingAttempt> weekly = done(history, LearningCodingAttempt.KIND_WEEKLY);
        return new Summary(job, PASS_PERCENT,
                practice.isEmpty() ? null : view(practice.get(0)),
                weekly.isEmpty() ? null : view(weekly.get(0)),
                done(history, LearningCodingAttempt.KIND_FINAL).stream()
                        .max(Comparator.comparingInt(LearningCodingAttempt::getScore)).map(this::view).orElse(null),
                viewOrNull(open(history, LearningCodingAttempt.KIND_WEEKLY)),
                viewOrNull(open(history, LearningCodingAttempt.KIND_FINAL)));
    }

    private static List<LearningCodingAttempt> done(List<LearningCodingAttempt> history, String kind) {
        return history.stream().filter(a -> kind.equals(a.getKind())
                && LearningCodingAttempt.SUBMITTED.equals(a.getStatus()) && a.getScore() != null).toList();
    }

    private AttemptView viewOrNull(LearningCodingAttempt a) {
        return a == null ? null : view(a);
    }

    // ── Admin: assigning weekly and final tests ───────────────────────────
    // The controller checks the admin permission; these take the candidate's email.

    /** Weekly and final tests assigned to a candidate, newest first, with their results. */
    public List<AssignedTest> assigned(String candidateEmail) {
        List<LearningCodingAttempt> rows = attempts.findByCandidateEmailIgnoreCase(candidateEmail).stream()
                .filter(a -> a.getAssignedBy() != null)
                .sorted(Comparator.comparing(LearningCodingAttempt::getCreatedAt).reversed()).toList();
        closeExpired(rows);
        return rows.stream().map(this::assignedView).toList();
    }

    public AssignedTest assign(String candidateEmail, AssignRequest req, String admin) {
        String kind = kindOf(req.kind());
        if (LearningCodingAttempt.KIND_PRACTICE.equals(kind)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Practice does not need to be assigned.");
        }
        String job = req.jobPrefix().trim();
        if (open(history(candidateEmail, job), kind) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This candidate already has an open test of this type for " + job
                            + ". Remove it first, or wait until it is submitted.");
        }
        if (req.dueAt() != null && (!req.dueAt().isAfter(schedule.now())
                || req.opensAt() != null && !req.dueAt().isAfter(req.opensAt()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The last date must be in the future and after the opening time.");
        }
        ArrayNode paper = json.createArrayNode();
        Set<String> wordings = new HashSet<>();
        for (JsonNode q : req.questions()) {
            if (!(q instanceof ObjectNode) || cases(q).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question " + (paper.size() + 1)
                        + " has no test cases, so it cannot be marked. Choose another one.");
            }
            if (!wordings.add(wording(q))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The same question was chosen twice.");
            }
            ObjectNode copy = q.deepCopy();
            copy.put("id", paper.size() + 1);
            paper.add(copy);
        }
        if (paper.size() != ASSIGNED_QUESTIONS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A coding test needs exactly " + ASSIGNED_QUESTIONS + " questions.");
        }
        LearningCodingAttempt a = new LearningCodingAttempt();
        a.setAttemptKey(UUID.randomUUID().toString());
        a.setCandidateEmail(candidateEmail);
        a.setJobPrefix(job);
        a.setKind(kind);
        a.setAssignedBy(admin);
        a.setOpensAt(req.opensAt());
        a.setDueAt(req.dueAt());
        a.setQuestionsJson(paper.toString());
        a.setDurationMinutes(paper.size() * req.minutesPerQuestion());
        a.setCreatedAt(schedule.now());
        return assignedView(attempts.save(a));
    }

    /** Takes back a test the candidate has not opened. One that was opened is a record and stays. */
    public void unassign(String key) {
        LearningCodingAttempt a = attempts.findByAttemptKey(key).filter(x -> x.getAssignedBy() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Test not found."));
        if (a.getStartedAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The candidate has already opened this test, so it cannot be removed.");
        }
        attempts.delete(a);
    }

    private AssignedTest assignedView(LearningCodingAttempt a) {
        List<String> titles = new ArrayList<>();
        parse(a.getQuestionsJson()).forEach(q -> titles.add(q.path("title").asText("")));
        String state = LearningCodingAttempt.SUBMITTED.equals(a.getStatus()) ? "SUBMITTED"
                : a.getStartedAt() != null ? "IN_PROGRESS"
                : missed(a) ? "MISSED"
                : a.getOpensAt() != null && schedule.now().isBefore(a.getOpensAt()) ? "SCHEDULED" : "OPEN";
        return new AssignedTest(view(a), state, a.getAssignedBy(), titles, a.getWarnings(), a.getEndReason());
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    /** The Learn plan, and a roadmap for this job: the job comes from the page address. */
    private String requireJob(String email, String jobPrefix) {
        entitlements.require(email, LearningTier.LEARN);
        String job = jobPrefix == null ? "" : jobPrefix.trim();
        return plans.findByCandidateEmailIgnoreCaseAndJobPrefix(email, job).map(p -> p.getJobPrefix())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Build the roadmap for this job first."));
    }

    private List<LearningCodingAttempt> history(String email, String job) {
        List<LearningCodingAttempt> history = attempts
                .findByCandidateEmailIgnoreCaseAndJobPrefixOrderByCreatedAtDesc(email, job);
        closeExpired(history);
        return history;
    }

    private void closeExpired(List<LearningCodingAttempt> rows) {
        for (LearningCodingAttempt a : rows) {
            try {
                closeIfExpired(a);
            } catch (RuntimeException e) {
                // The code runner is down: left open, graded on the next visit.
                log.warn("Could not grade expired coding test {}: {}", a.getAttemptKey(), e.getMessage());
            }
        }
    }

    private LearningCodingAttempt own(String email, String key) {
        entitlements.require(email, LearningTier.LEARN);
        return attempts.findByAttemptKeyAndCandidateEmailIgnoreCase(key, email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Test not found."));
    }

    private JsonNode question(LearningCodingAttempt a, int id) {
        for (JsonNode q : parse(a.getQuestionsJson())) {
            if (q.path("id").asInt() == id) {
                return q;
            }
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Question not found.");
    }

    /** The test cases, or the sample when a question has none. Empty means it cannot be graded. */
    static List<RunCase> cases(JsonNode question) {
        List<RunCase> out = new ArrayList<>();
        for (JsonNode t : question.path("testCases")) {
            if (t.hasNonNull("expectedOutput")) {
                out.add(new RunCase(text(t.path("input")), text(t.path("expectedOutput"))));
            }
        }
        if (out.isEmpty() && !text(question.path("sampleOutput")).isBlank()) {
            out.add(new RunCase(text(question.path("sampleInput")), text(question.path("sampleOutput"))));
        }
        return out;
    }

    private static String text(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? "" : node.isValueNode() ? node.asText() : node.toString();
    }

    private AttemptView view(LearningCodingAttempt a) {
        return new AttemptView(a.getAttemptKey(), a.getKind(), a.getJobPrefix(), a.getStatus(),
                parse(a.getQuestionsJson()).size(), a.getDurationMinutes(), a.getScore(), a.getTestsPassed(),
                a.getTestsTotal(), a.getPassed(), a.getCreatedAt(), a.getStartedAt(), a.getSubmittedAt(),
                a.getOpensAt(), a.getDueAt());
    }

    private Map<Integer, Answer> readAnswers(LearningCodingAttempt a) {
        Map<Integer, Answer> out = new HashMap<>();
        if (a.getAnswersJson() != null) {
            try {
                json.readValue(a.getAnswersJson(), new TypeReference<List<Answer>>() {
                }).forEach(x -> out.put(x.questionId(), x));
            } catch (Exception e) {
                throw new IllegalStateException("Unreadable answers on coding test " + a.getAttemptKey(), e);
            }
        }
        return out;
    }

    private List<Long> readIds(String raw) {
        List<Long> ids = new ArrayList<>();
        parse(raw).forEach(n -> ids.add(n.asLong()));
        return ids;
    }

    private JsonNode parse(String raw) {
        try {
            JsonNode node = raw == null ? null : json.readTree(raw);
            return node == null ? json.createArrayNode() : node;
        } catch (Exception e) {
            return json.createArrayNode();
        }
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
