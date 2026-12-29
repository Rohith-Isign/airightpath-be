package com.rightpath.service.learning.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.dto.learning.PracticeDtos.BadgeView;
import com.rightpath.dto.learning.PracticeDtos.StreakView;
import com.rightpath.entity.learning.PracticeItem;
import com.rightpath.enums.ExecutionStatus;
import com.rightpath.service.impl.CodeExecutionEngine;
import com.rightpath.service.impl.CodeExecutionEngine.CaseOutcome;
import com.rightpath.service.impl.CodeExecutionEngine.ExecutionReport;
import com.rightpath.service.impl.CodeExecutionEngine.RunCase;
import com.rightpath.service.learning.LearningAi;

class PracticeRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 10);
    private final ObjectMapper mapper = new ObjectMapper();

    // ── Streak ────────────────────────────────────────────────────────────

    @Test
    void streakCountsBackFromTodayOrYesterday() {
        StreakView withToday = PracticeProgress.streak(
                List.of(TODAY, TODAY.minusDays(1), TODAY.minusDays(2), TODAY.minusDays(5)), TODAY);
        assertThat(withToday.current()).isEqualTo(3);
        assertThat(withToday.solvedToday()).isTrue();

        // Not practised yet today: yesterday's streak is still alive.
        StreakView notYet = PracticeProgress.streak(List.of(TODAY.minusDays(1), TODAY.minusDays(2)), TODAY);
        assertThat(notYet.current()).isEqualTo(2);
        assertThat(notYet.solvedToday()).isFalse();

        // A missed day breaks it.
        assertThat(PracticeProgress.streak(List.of(TODAY.minusDays(2)), TODAY).current()).isZero();
    }

    @Test
    void bestStreakAndWeekStrip() {
        StreakView s = PracticeProgress.streak(List.of(TODAY.minusDays(20), TODAY.minusDays(19),
                TODAY.minusDays(18), TODAY.minusDays(17), TODAY), TODAY);
        assertThat(s.best()).isEqualTo(4);
        assertThat(s.week()).hasSize(7);
        assertThat(s.week().get(6).today()).isTrue();
        assertThat(s.week().get(6).active()).isTrue();
        assertThat(s.week().get(5).active()).isFalse();
    }

    // ── Badges ────────────────────────────────────────────────────────────

    @Test
    void badgesFollowProgressAndNewlyEarnedIsTheDifference() {
        List<PracticeItem> items = new ArrayList<>();
        items.add(item("java", "java-loops", PracticeItem.MCQ, PracticeItem.SOLVED));
        items.add(item("java", "java-loops", PracticeItem.CODING, PracticeItem.ATTEMPTED));
        List<BadgeView> before = PracticeProgress.badges(items, 0);
        assertThat(earned(before)).containsExactly("first-solve");
        assertThat(PracticeProgress.next(before).key()).isEqualTo("streak-3");

        items.get(1).setStatus(PracticeItem.SOLVED);
        List<BadgeView> after = PracticeProgress.badges(items, 3);
        assertThat(PracticeProgress.newlyEarned(before, after)).extracting(BadgeView::key)
                .containsExactlyInAnyOrder("streak-3", "topic-master");
    }

    @Test
    void topicMasteredOnlyWhenEveryQuestionSolved() {
        // dsa-dp: half right, under the 70% bar; dsa-arrays: all right.
        List<PracticeItem> items = List.of(item("dsa", "dsa-dp", PracticeItem.MCQ, PracticeItem.SOLVED),
                item("dsa", "dsa-dp", PracticeItem.MCQ, PracticeItem.ATTEMPTED),
                item("dsa", "dsa-arrays", PracticeItem.MCQ, PracticeItem.SOLVED));
        assertThat(PracticeProgress.topicsMastered(items)).isEqualTo(1);
    }

    @Test
    void oneWrongMcqNoLongerBlocksMasteryWhenSeventyPercentAreRight() {
        List<PracticeItem> topic = new java.util.ArrayList<>();
        for (int i = 0; i < 9; i++) {
            topic.add(item("apt", "apt-ratio", PracticeItem.MCQ, PracticeItem.SOLVED));
        }
        topic.add(item("apt", "apt-ratio", PracticeItem.MCQ, PracticeItem.ATTEMPTED));
        assertThat(PracticeProgress.isMastered(topic)).isTrue();
    }

    @Test
    void anUnansweredQuestionKeepsTheTopicOpen() {
        List<PracticeItem> topic = List.of(item("apt", "apt-ratio", PracticeItem.MCQ, PracticeItem.SOLVED),
                item("apt", "apt-ratio", PracticeItem.MCQ, PracticeItem.NOT_STARTED));
        assertThat(PracticeProgress.isMastered(topic)).isFalse();
    }

    // ── Generation quality ────────────────────────────────────────────────

    @Test
    void mcqNeedsFourDistinctOptionsAndKeepsTheRightAnswerAfterShuffle() throws Exception {
        PracticeGenerator g = new PracticeGenerator(mock(LearningAi.class), mock(CodeExecutionEngine.class));
        JsonNode good = mapper.readTree("""
                {"title":"t","prompt":"2+2?","options":["4","3","5","22"],"correctIndex":0,"explanation":"sum"}""");
        PracticeGenerator.Draft d = g.mcq(good);
        PracticeGenerator.McqContent c = (PracticeGenerator.McqContent) d.content();
        PracticeGenerator.McqAnswer a = (PracticeGenerator.McqAnswer) d.answer();
        assertThat(c.options().get(a.correctIndex())).isEqualTo("4");

        JsonNode duplicate = mapper.readTree("""
                {"prompt":"x","options":["a","a","b","c"],"correctIndex":0}""");
        assertThat(g.mcq(duplicate)).isNull();
        JsonNode badIndex = mapper.readTree("""
                {"prompt":"x","options":["a","b","c","d"],"correctIndex":7}""");
        assertThat(g.mcq(badIndex)).isNull();
    }

    @Test
    void codingExpectedOutputsComeFromRunningTheReferenceSolution() throws Exception {
        CodeExecutionEngine engine = mock(CodeExecutionEngine.class);
        when(engine.execute(anyString(), anyString(), anyList())).thenAnswer(inv -> {
            List<RunCase> cases = inv.getArgument(2);
            List<CaseOutcome> out = new ArrayList<>();
            for (RunCase c : cases) {
                // The "reference solution" doubles the number.
                String v = String.valueOf(Integer.parseInt(c.input().trim()) * 2);
                out.add(new CaseOutcome(c, ExecutionStatus.PASSED, v, null, 1L));
            }
            return new ExecutionReport(ExecutionStatus.PASSED, null, out, 1L);
        });
        PracticeGenerator g = new PracticeGenerator(mock(LearningAi.class), engine);
        PracticeCatalog.Subject java = PracticeCatalog.subject("java").orElseThrow();

        JsonNode node = mapper.readTree("""
                {"title":"Double it","statement":"Print 2n","solution":"class Main{}",
                 "samples":[{"input":"2","output":"4"}],"tests":["5","0","-3","9"]}""");
        PracticeGenerator.Draft d = g.coding(node, java);
        assertThat(d).isNotNull();
        PracticeGenerator.CodingAnswer a = (PracticeGenerator.CodingAnswer) d.answer();
        // The model's own guesses are not used: outputs are what the solution printed.
        assertThat(a.tests()).extracting(PracticeGenerator.HiddenTest::output).containsExactly("10", "0", "-6", "18");

        // A sample the solution disagrees with makes the problem ambiguous: dropped.
        JsonNode wrongSample = mapper.readTree("""
                {"title":"Double it","statement":"Print 2n","solution":"class Main{}",
                 "samples":[{"input":"2","output":"5"}],"tests":["5","0","-3"]}""");
        assertThat(g.coding(wrongSample, java)).isNull();
    }

    @Test
    void codingWithABrokenReferenceSolutionIsDropped() throws Exception {
        CodeExecutionEngine engine = mock(CodeExecutionEngine.class);
        when(engine.execute(anyString(), anyString(), anyList())).thenAnswer(inv -> {
            List<RunCase> cases = inv.getArgument(2);
            List<CaseOutcome> out = cases.stream()
                    .map(c -> new CaseOutcome(c, ExecutionStatus.RUNTIME_ERROR, "", null, 1L)).toList();
            return new ExecutionReport(ExecutionStatus.RUNTIME_ERROR, null, out, 1L);
        });
        PracticeGenerator g = new PracticeGenerator(mock(LearningAi.class), engine);
        JsonNode node = mapper.readTree("""
                {"title":"Crash","statement":"s","solution":"x",
                 "samples":[{"input":"1","output":"1"}],"tests":["2","3","4"]}""");
        assertThat(g.coding(node, PracticeCatalog.subject("python").orElseThrow())).isNull();
    }

    @Test
    void catalogKeysAreUniqueAndOrderedBasicToAdvanced() {
        for (PracticeCatalog.Subject s : PracticeCatalog.SUBJECTS) {
            assertThat(s.topics()).extracting(PracticeCatalog.Topic::key).doesNotHaveDuplicates();
            List<PracticeCatalog.Level> levels = s.topics().stream().map(PracticeCatalog.Topic::level).toList();
            assertThat(levels).isSortedAccordingTo(Enum::compareTo);
        }
    }

    @Test
    void skillNamesMapToTheMostSpecificSubject() {
        assertThat(PracticeService.subjectFor("JavaScript").key()).isEqualTo("javascript");
        assertThat(PracticeService.subjectFor("Core Java").key()).isEqualTo("java");
        assertThat(PracticeService.subjectFor("SQL Joins").key()).isEqualTo("sql");
        assertThat(PracticeService.subjectFor("Quantitative Aptitude").key()).isEqualTo("aptitude");
        assertThat(PracticeService.subjectFor("Leadership")).isNull();
        // Full-stack skills have their own tutorials, not the language they are written in.
        assertThat(PracticeService.subjectFor("React.js").key()).isEqualTo("react");
        assertThat(PracticeService.subjectFor("Node.js").key()).isEqualTo("node");
        assertThat(PracticeService.subjectFor("Spring Boot").key()).isEqualTo("spring");
        assertThat(PracticeService.subjectFor("TypeScript").key()).isEqualTo("typescript");
        assertThat(PracticeService.subjectFor("MongoDB").key()).isEqualTo("mongodb");
        assertThat(PracticeService.subjectFor("Git").key()).isEqualTo("git");
        assertThat(PracticeService.subjectFor("Communication").key()).isEqualTo("hr");
        assertThat(PracticeService.subjectFor("HTML and CSS").key()).isEqualTo("web");
        assertThat(PracticeService.subjectFor("Java").key()).isEqualTo("java");
    }

    @Test
    void reactAndWebChaptersUseLivePreviewLanguages() {
        assertThat(PracticeGenerator.exampleLanguage(PracticeCatalog.subject("react").orElseThrow())).isEqualTo("jsx");
        assertThat(PracticeGenerator.exampleLanguage(PracticeCatalog.subject("web").orElseThrow())).isEqualTo("html");
        assertThat(PracticeCatalog.subject("react").orElseThrow().hasCoding()).isFalse();
        assertThat(PracticeCatalog.track("react")).isEqualTo("FRONTEND");
        assertThat(PracticeCatalog.track("java")).isEqualTo("LANGUAGE");
    }

    @Test
    void weakNeedsEnoughAttemptsAndLowAccuracy() {
        List<PracticeItem> list = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            PracticeItem item = item("sql", "sql-joins", PracticeItem.MCQ, i == 0 ? PracticeItem.SOLVED
                    : PracticeItem.ATTEMPTED);
            item.setAttempts(1);
            list.add(item);
        }
        list.add(item("sql", "sql-joins", PracticeItem.MCQ, PracticeItem.NOT_STARTED)); // not attempted: ignored
        assertThat(PracticeService.accuracy(list)).isEqualTo(25);
        assertThat(PracticeService.isWeak(list, 3)).isTrue();
        assertThat(PracticeService.isWeak(list, 5)).isFalse(); // too few attempts to judge
        assertThat(PracticeService.accuracy(List.of())).isNull();
    }

    @Test
    void conceptSubjectsHaveNoCoding() {
        assertThat(PracticeCatalog.subject("aptitude").orElseThrow().hasCoding()).isFalse();
        assertThat(PracticeCatalog.subject("java").orElseThrow().hasCoding()).isTrue();
    }

    @Test
    void lessonExamplesCarryTheirRealOutputOnlyWhenRunnable() throws Exception {
        LearningAi ai = mock(LearningAi.class);
        when(ai.askJson(anyString(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(mapper.readTree("""
                {"intro":"Loops repeat code.","sections":[
                  {"heading":"for loop","body":"Counts.","example":{"code":"class Main{}","explanation":"prints"}},
                  {"heading":"","body":"dropped: no heading"}],
                 "keyPoints":["k"],"commonMistakes":["m"],"interviewQuestions":[{"question":"q","answer":"a"}]}"""));
        CodeExecutionEngine engine = mock(CodeExecutionEngine.class);
        when(engine.execute(anyString(), anyString(), anyList())).thenAnswer(inv -> {
            List<RunCase> cases = inv.getArgument(2);
            return new ExecutionReport(ExecutionStatus.PASSED, null,
                    List.of(new CaseOutcome(cases.get(0), ExecutionStatus.PASSED, "0 1 2", null, 1L)), 1L);
        });
        PracticeGenerator g = new PracticeGenerator(ai, engine);

        PracticeGenerator.StoredLesson java = g.lesson(PracticeCatalog.subject("java").orElseThrow(),
                PracticeCatalog.subject("java").orElseThrow().topics().get(4));
        assertThat(java.sections()).hasSize(1);
        assertThat(java.sections().get(0).example().output()).isEqualTo("0 1 2");
        assertThat(java.interviewQuestions()).hasSize(1);

        // Concept subjects are not run: no output is shown, never an invented one.
        PracticeGenerator.StoredLesson sql = g.lesson(PracticeCatalog.subject("sql").orElseThrow(),
                PracticeCatalog.subject("sql").orElseThrow().topics().get(0));
        assertThat(sql.sections().get(0).example().output()).isNull();
        assertThat(sql.sections().get(0).example().language()).isEqualTo("sql");
    }

    @Test
    void roadmapTopicsPointToTheMatchingChaptersFirst() {
        PracticeCatalog.Subject java = PracticeCatalog.subject("java").orElseThrow();
        List<com.rightpath.dto.learning.PracticeDtos.ChapterTip> tips =
                PracticeService.chapterTips(java, List.of("Exception handling in Java", "Collections framework"), List.of());

        assertThat(tips).isNotEmpty().hasSizeLessThanOrEqualTo(PracticeService.MAX_CHAPTER_TIPS);
        assertThat(tips.get(0).source()).isEqualTo("INTERVIEW");
        assertThat(tips.get(0).title().toLowerCase()).contains("exception");
        assertThat(tips).extracting(t -> t.title().toLowerCase()).anyMatch(t -> t.contains("collection"));
        // Chapter keys are unique.
        assertThat(tips).extracting(com.rightpath.dto.learning.PracticeDtos.ChapterTip::topicKey).doesNotHaveDuplicates();
    }

    @Test
    void withNoRoadmapMatchTheNextChaptersAreSuggested() {
        PracticeCatalog.Subject java = PracticeCatalog.subject("java").orElseThrow();
        List<com.rightpath.dto.learning.PracticeDtos.ChapterTip> tips = PracticeService.chapterTips(java, List.of("zzz"), List.of());
        assertThat(tips).hasSize(2).allMatch(t -> t.source().equals("NEXT"));
        assertThat(tips.get(0).topicKey()).isEqualTo(java.topics().get(0).key());
    }

    @Test
    void warmerWritesEveryChapterOnceBasicsFirst() {
        List<Object[]> order = PracticeLessonWarmer.order();
        int total = PracticeCatalog.SUBJECTS.stream().mapToInt(s -> s.topics().size()).sum();
        assertThat(order).hasSize(total);
        List<PracticeCatalog.Level> levels = order.stream().map(p -> ((PracticeCatalog.Topic) p[1]).level()).toList();
        assertThat(levels).isSortedAccordingTo(Enum::compareTo);
        assertThat(((PracticeCatalog.Subject) order.get(0)[0]).essential()).isTrue();
    }

    private static List<String> earned(List<BadgeView> badges) {
        return badges.stream().filter(BadgeView::earned).map(BadgeView::key).toList();
    }

    private static PracticeItem item(String subject, String topic, String kind, String status) {
        PracticeItem i = new PracticeItem();
        i.setSubjectKey(subject);
        i.setTopicKey(topic);
        i.setKind(kind);
        i.setStatus(status);
        i.setCreatedAt(LocalDateTime.now());
        return i;
    }
}
