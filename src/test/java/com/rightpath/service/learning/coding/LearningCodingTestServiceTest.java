package com.rightpath.service.learning.coding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.dto.learning.CodingTestDtos.Answer;
import com.rightpath.dto.learning.CodingTestDtos.AssignRequest;
import com.rightpath.dto.learning.CodingTestDtos.SubmitRequest;
import com.rightpath.entity.Assessment;
import com.rightpath.entity.QuestionBankAssignment;
import com.rightpath.entity.QuestionBankItem;
import com.rightpath.entity.learning.LearningCodingAttempt;
import com.rightpath.entity.learning.LearningPlan;
import com.rightpath.enums.AssessmentType;
import com.rightpath.enums.ExecutionStatus;
import com.rightpath.repository.AssessmentRepository;
import com.rightpath.repository.QuestionBankAssignmentRepository;
import com.rightpath.repository.QuestionBankItemRepository;
import com.rightpath.repository.learning.LearningCodingAttemptRepository;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.repository.learning.LearningTopicRepository;
import com.rightpath.service.ExamSessionLock;
import com.rightpath.service.QuestionBankService;
import com.rightpath.service.impl.CodeExecutionEngine;
import com.rightpath.service.impl.CodeExecutionEngine.CaseOutcome;
import com.rightpath.service.impl.CodeExecutionEngine.ExecutionReport;
import com.rightpath.service.impl.CodeExecutionEngine.RunCase;
import com.rightpath.service.learning.LearningEntitlementService;
import com.rightpath.service.learning.practice.CodingQuestionSupply;
import com.rightpath.service.learning.practice.CodingTopic;
import com.rightpath.util.BusinessSchedule;

/** Which questions a learning coding test asks, when one may be taken, and how it is graded. */
class LearningCodingTestServiceTest {

    private static final String ME = "me@example.com";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 29, 10, 0);

    private final LearningCodingAttemptRepository attempts = mock(LearningCodingAttemptRepository.class);
    private final QuestionBankItemRepository bank = mock(QuestionBankItemRepository.class);
    private final QuestionBankAssignmentRepository assignments = mock(QuestionBankAssignmentRepository.class);
    private final AssessmentRepository assessments = mock(AssessmentRepository.class);
    private final LearningPlanRepository plans = mock(LearningPlanRepository.class);
    private final CodingQuestionSupply supply = mock(CodingQuestionSupply.class);
    private final QuestionBankService bankSync = mock(QuestionBankService.class);
    private final CodeExecutionEngine engine = mock(CodeExecutionEngine.class);
    private final BusinessSchedule schedule = mock(BusinessSchedule.class);
    private final List<LearningCodingAttempt> saved = new ArrayList<>();
    private LearningCodingTestService service;

    @BeforeEach
    void setUp() {
        service = new LearningCodingTestService(attempts, bank, assignments, assessments, plans,
                mock(LearningTopicRepository.class), supply, bankSync, mock(LearningEntitlementService.class), engine, mock(ExamSessionLock.class), schedule,
                new ObjectMapper(), new Random(7));
        LearningPlan plan = new LearningPlan();
        plan.setJobPrefix("JOB");
        lenient().when(plans.findByCandidateEmailIgnoreCaseAndJobPrefix(ME, "JOB")).thenReturn(Optional.of(plan));
        lenient().when(schedule.now()).thenReturn(NOW);
        lenient().when(attempts.findByCandidateEmailIgnoreCase(ME)).thenReturn(saved);
        lenient().when(attempts.findByCandidateEmailIgnoreCaseAndJobPrefixOrderByCreatedAtDesc(ME, "JOB"))
                .thenReturn(saved);
        lenient().when(attempts.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static QuestionBankItem item(long id, String job) {
        return QuestionBankItem.builder().id(id).jobPrefix(job).assessmentType(AssessmentType.CODING)
                .contentHash("h" + id)
                .content("{\"id\":\"q\",\"title\":\"P" + id
                        + "\",\"testCases\":[{\"input\":\"1\",\"expectedOutput\":\"1\"},{\"input\":\"2\",\"expectedOutput\":\"2\"}]}")
                .build();
    }

    private void bankHas(QuestionBankItem... items) {
        when(bank.findByAssessmentType(AssessmentType.CODING)).thenReturn(List.of(items));
        Set<Long> taken = new HashSet<>();
        for (QuestionBankItem i : items) {
            taken.add(i.getId());
        }
        when(assignments.findItemIdsTakenByOthers(ME)).thenReturn(taken);
    }

    private Set<Long> ids(int count) {
        Set<Long> out = new HashSet<>();
        service.pick(ME, "JOB", count, null).forEach(i -> out.add(i.getId()));
        return out;
    }

    private LearningCodingAttempt attempt(String kind, String status, LocalDateTime startedAt) {
        LearningCodingAttempt a = new LearningCodingAttempt();
        a.setAttemptKey("k");
        a.setCandidateEmail(ME);
        a.setJobPrefix("JOB");
        a.setKind(kind);
        a.setStatus(status);
        a.setCreatedAt(NOW.minusDays(1));
        a.setStartedAt(startedAt);
        a.setDurationMinutes(50);
        a.setBankIdsJson("[1,2]");
        a.setQuestionsJson("[" + item(1, "JOB").getContent().replace("\"q\"", "1") + ","
                + item(2, "JOB").getContent().replace("\"q\"", "2") + "]");
        lenient().when(attempts.findByAttemptKeyAndCandidateEmailIgnoreCase("k", ME)).thenReturn(Optional.of(a));
        return a;
    }

    private void runnerPasses(int ok) {
        org.mockito.Mockito.doAnswer(i -> {
            List<RunCase> cases = i.getArgument(2);
            List<CaseOutcome> out = new ArrayList<>();
            for (int n = 0; n < cases.size(); n++) {
                out.add(new CaseOutcome(cases.get(n),
                        n < ok ? ExecutionStatus.PASSED : ExecutionStatus.WRONG_ANSWER, "", null, 1));
            }
            return new ExecutionReport(out.get(out.size() - 1).status(), null, out, 1);
        }).when(engine).execute(anyString(), anyString(), any());
    }

    @Test
    void theNextPaperAsksDifferentQuestions() {
        bankHas(item(1, "JOB"), item(2, "JOB"), item(3, "JOB"), item(4, "JOB"));
        saved.add(attempt(LearningCodingAttempt.KIND_PRACTICE, LearningCodingAttempt.SUBMITTED, NOW));
        assertEquals(Set.of(3L, 4L), ids(2));
    }

    @Test
    void anL1PaperNotYetTakenIsNeverShown() {
        bankHas(item(1, "JOB"), item(2, "JOB"));
        when(assignments.findByCandidateEmailIgnoreCase(ME)).thenReturn(List.of(
                QuestionBankAssignment.builder().itemId(1L).assessmentId(9L).assignedAt(NOW).build()));
        when(assessments.findById(9L)).thenReturn(Optional.of(new Assessment()));
        assertEquals(Set.of(2L), ids(2));
    }

    @Test
    void questionsOthersHaveTakenComeBeforeUnusedOnes() {
        bankHas(item(1, "JOB"), item(2, "OTHER"), item(3, "JOB"));
        when(assignments.findItemIdsTakenByOthers(ME)).thenReturn(Set.of(2L));
        assertEquals(Set.of(2L), ids(1));
        assertEquals(3, ids(3).size());
    }

    @Test
    void anEmptyBankIsFilledSoPracticeCanStart() {
        List<QuestionBankItem> stored = new ArrayList<>();
        when(bank.findByAssessmentType(AssessmentType.CODING)).thenAnswer(i -> List.copyOf(stored));
        org.mockito.Mockito.doAnswer(i -> stored.addAll(List.of(item(1, "JOB"), item(2, "JOB"))))
                .when(supply).write(eq("JOB"), any(), eq(2), any(), any());
        assertEquals(2, service.start(ME, "JOB", "PRACTICE", null).questionCount());
    }

    @Test
    void theAiIsNotUsedWhileSavedQuestionsAreLeft() {
        bankHas(item(1, "JOB"), item(2, "OTHER"));
        service.start(ME, "JOB", "PRACTICE", null);
        org.mockito.Mockito.verifyNoInteractions(supply);
    }

    @Test
    void practiceEndsInsteadOfRepeating() {
        bankHas(item(1, "JOB"), item(2, "JOB"));
        LearningCodingAttempt a = attempt(LearningCodingAttempt.KIND_PRACTICE, LearningCodingAttempt.SUBMITTED, NOW);
        a.setScore(100);
        saved.add(a);
        var refused = assertThrows(ResponseStatusException.class, () -> service.start(ME, "JOB", "PRACTICE", null));
        assertTrue(refused.getReason().contains("completed every practice question"));
        var summary = service.summary(ME, "JOB");
        assertEquals(0, summary.practiceLeft());
        assertEquals(2, summary.practiceDone());
        verify(bankSync).startSync(anyString());
    }

    @Test
    void theJobsOwnQuestionsComeFirst() {
        bankHas(item(1, "OTHER"), item(2, "JOB"), item(3, "OTHER"), item(4, "JOB"));
        assertEquals(Set.of(2L, 4L), ids(2));
        assertEquals(3, ids(3).size(), "topped up from another job");
    }

    private AssignRequest request(String kind, int questions, LocalDateTime opensAt, LocalDateTime dueAt) {
        var paper = new ObjectMapper().createArrayNode();
        for (int n = 1; n <= questions; n++) {
            paper.addObject().put("title", "P" + n).putArray("testCases").addObject().put("input", "1")
                    .put("expectedOutput", "1");
        }
        return new AssignRequest("JOB", kind, paper, 25, opensAt, dueAt);
    }

    private void keepSaved() {
        when(attempts.save(any())).thenAnswer(i -> {
            if (!saved.contains(i.<LearningCodingAttempt>getArgument(0))) {
                saved.add(i.getArgument(0));
            }
            return i.getArgument(0);
        });
    }

    @Test
    void weeklyAndFinalTestsOpenOnlyWhenTheAdminAssignsThem() {
        keepSaved();
        assertThrows(ResponseStatusException.class, () -> service.start(ME, "JOB", "WEEKLY", null));
        service.assign(ME, request("WEEKLY", 6, null, null), "admin@x");
        var test = service.start(ME, "JOB", "WEEKLY", null);
        assertEquals(6, test.questionCount());
        assertEquals(150, test.durationMinutes());
        assertThrows(ResponseStatusException.class, () -> service.start(ME, "JOB", "FINAL", null));
    }

    @Test
    void anAssignedTestNeedsSixQuestionsAndOneOpenAtATime() {
        keepSaved();
        assertThrows(ResponseStatusException.class, () -> service.assign(ME, request("FINAL", 5, null, null), "a"));
        service.assign(ME, request("FINAL", 6, null, null), "a");
        assertThrows(ResponseStatusException.class, () -> service.assign(ME, request("FINAL", 6, null, null), "a"));
        service.assign(ME, request("WEEKLY", 6, null, null), "a");
    }

    @Test
    void theAdminCanAssignAFinishedTestAgain() {
        keepSaved();
        org.mockito.Mockito.doAnswer(i -> saved.remove(i.<LearningCodingAttempt>getArgument(0)))
                .when(attempts).delete(any(LearningCodingAttempt.class));
        LearningCodingAttempt old = attempt(LearningCodingAttempt.KIND_FINAL, LearningCodingAttempt.STARTED, null);
        old.setAssignedBy("admin@x");
        old.setDueAt(NOW.plusDays(1));
        saved.add(old);
        when(attempts.findByAttemptKey("k")).thenReturn(Optional.of(old));
        assertThrows(ResponseStatusException.class, () -> service.reassign("k", "boss@x"), "still to be taken");

        old.setStatus(LearningCodingAttempt.SUBMITTED);
        old.setScore(40);
        old.setTestsPassed(1);
        old.setTestsTotal(4);
        old.setAnswersJson("[{\"questionId\":1,\"language\":\"java\",\"code\":\"old\"}]");
        String retake = service.retry(ME, "k").id();
        String again = service.reassign("k", "boss@x").test().id();
        assertEquals(List.of("k", again), saved.stream().map(LearningCodingAttempt::getAttemptKey).toList(),
                "the retake that was not opened gives way: " + retake);
        LearningCodingAttempt fresh = saved.get(1);
        assertEquals(old.getQuestionsJson(), fresh.getQuestionsJson());
        assertEquals(null, fresh.getAnswersJson());
        assertEquals(null, fresh.getDueAt());
        assertEquals("boss@x", fresh.getAssignedBy());
        assertEquals(again, service.start(ME, "JOB", "FINAL", null).id());

        fresh.setStatus(LearningCodingAttempt.SUBMITTED);
        String running = service.retry(ME, "k").id();
        saved.get(2).setStartedAt(NOW);
        assertThrows(ResponseStatusException.class, () -> service.reassign("k", "boss@x"), "in progress: " + running);
    }

    @Test
    void anAssignedTestKeepsToItsWindow() {
        keepSaved();
        service.assign(ME, request("WEEKLY", 6, NOW.plusHours(1), NOW.plusDays(1)), "a");
        assertEquals("SCHEDULED", service.assigned(ME).get(0).state());
        assertThrows(ResponseStatusException.class, () -> service.start(ME, "JOB", "WEEKLY", null));
        when(schedule.now()).thenReturn(NOW.plusHours(2));
        assertEquals("STARTED", service.start(ME, "JOB", "WEEKLY", null).status());
        when(schedule.now()).thenReturn(NOW.plusDays(2));
        assertEquals("MISSED", service.assigned(ME).get(0).state());
        assertThrows(ResponseStatusException.class, () -> service.start(ME, "JOB", "WEEKLY", null));
    }

    @Test
    void practiceDoesNotShowQuestionsFromAnAssignedTest() {
        LearningCodingAttempt a = attempt(LearningCodingAttempt.KIND_WEEKLY, LearningCodingAttempt.STARTED, null);
        a.setBankIdsJson(null);
        a.setAssignedBy("admin@x");
        saved.add(a);
        bankHas(item(1, "JOB"), item(2, "JOB"), item(3, "JOB"));
        assertEquals(Set.of(3L), ids(2));
    }

    @Test
    void anUnfinishedPaperIsHandedBackNotRedrawn() {
        saved.add(attempt(LearningCodingAttempt.KIND_PRACTICE, LearningCodingAttempt.STARTED, null));
        assertEquals("k", service.start(ME, "JOB", "PRACTICE", null).id());
        verify(bank, never()).findByAssessmentType(any());
    }

    @Test
    void reloadingDoesNotAddTime() {
        attempt(LearningCodingAttempt.KIND_PRACTICE, LearningCodingAttempt.STARTED, NOW.minusMinutes(20));
        assertEquals(30 * 60, service.begin(ME, "k").secondsLeft());
    }

    @Test
    void unansweredQuestionsScoreNothingAndTheServerRunsTheRest() {
        attempt(LearningCodingAttempt.KIND_PRACTICE, LearningCodingAttempt.STARTED, NOW.minusMinutes(5));
        runnerPasses(2);
        var result = service.submit(ME, "k", new SubmitRequest(List.of(new Answer(1, "java", "code")), null, 0));
        assertEquals(50, result.score());
        assertEquals(2, result.testsPassed());
        assertEquals(4, result.testsTotal());
        assertFalse(result.passed());
    }

    @Test
    void theResultShowsTheCodeWrittenAndTheMarks() {
        saved.add(attempt(LearningCodingAttempt.KIND_PRACTICE, LearningCodingAttempt.STARTED, NOW.minusMinutes(5)));
        assertThrows(ResponseStatusException.class, () -> service.result(ME, "k"));
        assertTrue(service.results(ME).isEmpty());
        runnerPasses(1);
        service.submit(ME, "k", new SubmitRequest(List.of(new Answer(1, "java", "my code")), null, 3));

        assertEquals(1, service.results(ME).size());
        var result = service.result(ME, "k");
        assertEquals(3, result.warnings());
        assertEquals("my code", result.questions().get(0).code());
        assertEquals(1, result.questions().get(0).testsPassed());
        assertEquals(null, result.questions().get(1).code());
        assertThrows(ResponseStatusException.class, () -> service.result("other@example.com", "k"));
    }

    @Test
    void practiceIsTakenAgainWithItsCodeUntilEveryTestCasePasses() {
        keepSaved();
        saved.add(attempt(LearningCodingAttempt.KIND_PRACTICE, LearningCodingAttempt.STARTED, NOW.minusMinutes(5)));
        runnerPasses(1);
        service.submit(ME, "k", new SubmitRequest(
                List.of(new Answer(1, "java", "half"), new Answer(2, "java", "half")), null, 0));
        assertTrue(service.result(ME, "k").canRetry());
        assertEquals(1, service.summary(ME, "JOB").toRetry().size());

        var again = service.retry(ME, "k");
        assertEquals(2, again.tryNo());
        assertEquals(again.id(), service.retry(ME, "k").id(), "an open retry is handed back");
        LearningCodingAttempt second = saved.get(1);
        when(attempts.findByAttemptKeyAndCandidateEmailIgnoreCase(again.id(), ME)).thenReturn(Optional.of(second));
        assertEquals("half", service.begin(ME, again.id()).answers().get(0).code());
        runnerPasses(2);
        assertTrue(service.submit(ME, again.id(), new SubmitRequest(List.of(), null, 0)).complete());

        var result = service.result(ME, again.id());
        assertEquals(List.of(50, 100), result.tries().stream().map(x -> x.score()).toList());
        assertFalse(result.canRetry());
        assertThrows(ResponseStatusException.class, () -> service.retry(ME, "k"));
        var summary = service.summary(ME, "JOB");
        assertTrue(summary.toRetry().isEmpty());
        assertEquals(1, summary.practice().get(0).completed());
        assertEquals(50, summary.practice().get(0).firstScore());
        assertEquals(100, summary.practice().get(0).bestScore());
        assertEquals(2, summary.practiceDone(), "a retry is not two more questions");
    }

    @Test
    void anAssignedTestIsTakenAgainUntilEveryTestCasePasses() {
        keepSaved();
        LearningCodingAttempt first = attempt(LearningCodingAttempt.KIND_WEEKLY, LearningCodingAttempt.STARTED,
                NOW.minusMinutes(5));
        first.setAssignedBy("admin@x");
        first.setDueAt(NOW.minusMinutes(1));
        saved.add(first);
        runnerPasses(1);
        service.submit(ME, "k", new SubmitRequest(
                List.of(new Answer(1, "java", "half"), new Answer(2, "java", "half")), null, 0));
        assertTrue(service.result(ME, "k").canRetry());

        var again = service.retry(ME, "k");
        assertEquals("WEEKLY", again.kind());
        assertEquals(2, again.tryNo());
        assertEquals("admin@x", saved.get(1).getAssignedBy(), "the admin still sees it with the assigned tests");
        assertEquals(null, again.dueAt(), "the old last date does not block the retake");
        assertEquals(again.id(), service.summary(ME, "JOB").openWeekly().id());

        when(attempts.findByAttemptKeyAndCandidateEmailIgnoreCase(again.id(), ME)).thenReturn(Optional.of(saved.get(1)));
        service.begin(ME, again.id());
        runnerPasses(2);
        assertTrue(service.submit(ME, again.id(), new SubmitRequest(List.of(), null, 0)).complete());
        assertEquals(List.of(50, 100), service.result(ME, "k").tries().stream().map(x -> x.score()).toList());
        assertThrows(ResponseStatusException.class, () -> service.retry(ME, "k"));
    }

    @Test
    void practiceOnATopicAsksOnlyThatTopic() {
        QuestionBankItem loops = item(1, "JOB");
        loops.setContent(loops.getContent().replace("P1", "Factorial of N"));
        QuestionBankItem strings = item(2, "JOB");
        strings.setContent(strings.getContent().replace("P2", "Count vowels in a string"));
        bankHas(loops, strings, item(3, "JOB"));
        assertEquals(List.of(1L), service.pick(ME, "JOB", 5, CodingTopic.LOOPS).stream().map(i -> i.getId()).toList());
        assertEquals("Loops", service.start(ME, "JOB", "PRACTICE", "LOOPS").topic());
        assertThrows(ResponseStatusException.class, () -> service.start(ME, "JOB", "PRACTICE", "NOPE"));
    }

    @Test
    void topicsAreReadFromTheWording() {
        assertEquals(CodingTopic.IF_ELSE, CodingTopic.of(null, "Leap Year Check", ""));
        assertEquals(CodingTopic.IF_ELSE, CodingTopic.of(null, "Largest of three numbers", ""));
        assertEquals(CodingTopic.LOOPS, CodingTopic.of(null, "Palindrome Number", ""));
        assertEquals(CodingTopic.ARRAYS, CodingTopic.of(null, "Second Largest", "Given an array of N integers, print an element of the array or the string NONE"));
        assertEquals(CodingTopic.STRINGS, CodingTopic.of("STRINGS", "Array of names", ""));
        assertEquals(CodingTopic.COLLECTIONS, CodingTopic.of(null, "Valid Parentheses", "Given a string"));
        assertEquals(null, CodingTopic.of(null, "P1", ""));
    }

    @Test
    void codeSentAfterTheDeadlineIsNotGraded() {
        LearningCodingAttempt a = attempt(LearningCodingAttempt.KIND_PRACTICE, LearningCodingAttempt.STARTED,
                NOW.minusHours(2));
        a.setAnswersJson("[{\"questionId\":1,\"language\":\"java\",\"code\":\"saved in time\"}]");
        runnerPasses(2);
        var result = service.submit(ME, "k", new SubmitRequest(List.of(new Answer(2, "java", "late")), null, 0));
        assertEquals(50, result.score());
        verify(engine, never()).execute(eq("late"), any(), any());
        assertTrue(a.getSubmittedAt() != null);
    }
}
