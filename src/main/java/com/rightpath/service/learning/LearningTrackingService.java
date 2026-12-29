package com.rightpath.service.learning;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rightpath.dto.learning.LearningDtos.AdminCandidateLearningSummary;
import com.rightpath.dto.learning.LearningDtos.AdminDailyActivity;
import com.rightpath.dto.learning.LearningDtos.AdminSkillProgress;
import com.rightpath.dto.learning.LearningDtos.AdminTestAttempt;
import com.rightpath.dto.learning.LearningDtos.AdminTopicProgress;
import com.rightpath.entity.learning.CommunicationAttempt;
import com.rightpath.entity.learning.LearningCodingAttempt;
import com.rightpath.entity.learning.LearningPlan;
import com.rightpath.entity.learning.LearningPracticeQuestion;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.entity.learning.LearningTopicTest;
import com.rightpath.entity.learning.PracticeActivity;
import com.rightpath.entity.learning.PracticeItem;
import com.rightpath.entity.learning.ReassessmentAttempt;
import com.rightpath.repository.learning.CommunicationAttemptRepository;
import com.rightpath.repository.learning.LearningCodingAttemptRepository;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.repository.learning.LearningPracticeQuestionRepository;
import com.rightpath.repository.learning.LearningTopicRepository;
import com.rightpath.repository.learning.LearningTopicTestRepository;
import com.rightpath.repository.learning.PracticeActivityRepository;
import com.rightpath.repository.learning.PracticeItemRepository;
import com.rightpath.repository.learning.ReassessmentAttemptRepository;
import com.rightpath.service.learning.practice.CodingTopic;
import com.rightpath.service.learning.practice.PracticeCatalog;

/**
 * Shared read service (for both the candidate's full-screen tracker and Admin
 * User Details) that aggregates ALL learning progress and EVERY exam/assessment
 * taken inside the Learning module:
 * <ul>
 *   <li>Roadmap topic MCQ tests, re-tests, and final exams ({@code LearningTopicTest})</li>
 *   <li>Syllabus chapter MCQ &amp; coding exams ({@code PracticeItem})</li>
 *   <li>Career reassessment exams ({@code ReassessmentAttempt})</li>
 *   <li>Communication assessments/exams ({@code CommunicationAttempt})</li>
 *   <li>Inline topic practice MCQs ({@code LearningPracticeQuestion})</li>
 * </ul>
 */
@Service
public class LearningTrackingService {

    private static final int PASS_MARK = 70;

    private final LearningPlanRepository planRepository;
    private final LearningTopicRepository topicRepository;
    private final LearningTopicTestRepository testRepository;
    private final LearningPracticeQuestionRepository practiceRepository;
    private final PracticeActivityRepository activityRepository;
    private final PracticeItemRepository practiceItemRepository;
    private final ReassessmentAttemptRepository reassessmentRepository;
    private final CommunicationAttemptRepository communicationRepository;
    private final LearningCodingAttemptRepository codingTestRepository;
    private final SkillGapAnalyzer analyzer;

    public LearningTrackingService(LearningPlanRepository planRepository,
            LearningTopicRepository topicRepository,
            LearningTopicTestRepository testRepository,
            LearningPracticeQuestionRepository practiceRepository,
            PracticeActivityRepository activityRepository,
            PracticeItemRepository practiceItemRepository,
            ReassessmentAttemptRepository reassessmentRepository,
            CommunicationAttemptRepository communicationRepository,
            LearningCodingAttemptRepository codingTestRepository,
            SkillGapAnalyzer analyzer) {
        this.planRepository = planRepository;
        this.topicRepository = topicRepository;
        this.testRepository = testRepository;
        this.practiceRepository = practiceRepository;
        this.activityRepository = activityRepository;
        this.practiceItemRepository = practiceItemRepository;
        this.reassessmentRepository = reassessmentRepository;
        this.communicationRepository = communicationRepository;
        this.codingTestRepository = codingTestRepository;
        this.analyzer = analyzer;
    }

    /**
     * Returns learning progress, ALL exam attempts across Learning, and daily
     * activity logs for a candidate (optionally filtered to one jobPrefix).
     */
    @Transactional(readOnly = true)
    public List<AdminCandidateLearningSummary> candidateProgress(String email, String jobPrefix) {
        List<LearningPlan> plans;
        if (jobPrefix != null && !jobPrefix.isBlank()) {
            plans = planRepository.findByCandidateEmailIgnoreCaseAndJobPrefix(email, jobPrefix)
                    .map(List::of).orElseGet(List::of);
        } else {
            plans = planRepository.findByCandidateEmailIgnoreCaseOrderByGeneratedAtDesc(email);
        }

        List<PracticeActivity> dailyPractice = activityRepository.findByCandidateEmailIgnoreCaseOrderByActivityDateAsc(email);
        Map<LocalDate, PracticeActivity> practiceByDay = new LinkedHashMap<>();
        for (PracticeActivity pa : dailyPractice) {
            practiceByDay.put(pa.getActivityDate(), pa);
        }
        int streak = computeStreak(practiceByDay);

        // Inline topic practice MCQs
        List<LearningPracticeQuestion> allPractice = practiceRepository.findByCandidateEmailIgnoreCase(email);
        int inlineAnswered = (int) allPractice.stream().filter(q -> q.getSelectedIndex() != null).count();
        int inlineCorrect = (int) allPractice.stream().filter(q -> Boolean.TRUE.equals(q.getCorrect())).count();

        // Syllabus chapter MCQ & Coding exams
        List<PracticeItem> practiceItems = practiceItemRepository.findByCandidateEmailIgnoreCase(email);
        int hubAnswered = (int) practiceItems.stream()
                .filter(i -> !PracticeItem.NOT_STARTED.equals(i.getStatus())).count();
        int hubCorrect = (int) practiceItems.stream()
                .filter(PracticeItem::isSolved).count();
        List<AdminTestAttempt> practiceChapterExams = buildPracticeChapterExams(practiceItems);

        int totalPracticeAnswered = inlineAnswered + hubAnswered;
        int totalPracticeCorrect = inlineCorrect + hubCorrect;

        // Communication assessments & exams
        List<CommunicationAttempt> commAttempts = communicationRepository
                .findByCandidateEmailIgnoreCaseOrderByCreatedAtDesc(email).stream()
                .filter(c -> CommunicationAttempt.SUBMITTED.equals(c.getStatus()) && c.getScore() != null)
                .toList();
        List<AdminTestAttempt> commExams = commAttempts.stream()
                .map(c -> new AdminTestAttempt(
                        "comm-" + c.getAttemptKey(),
                        "COMMUNICATION",
                        c.getTitle(),
                        formatSkill(c.getSkill()),
                        c.getScore(),
                        null,
                        100,
                        c.getScore() >= PASS_MARK,
                        c.getSubmittedAt() != null ? c.getSubmittedAt() : c.getCreatedAt()))
                .toList();

        List<LearningCodingAttempt> codingTests = codingTestRepository.findByCandidateEmailIgnoreCase(email).stream()
                .filter(a -> LearningCodingAttempt.SUBMITTED.equals(a.getStatus()) && a.getScore() != null)
                .toList();

        if (plans.isEmpty()) {
            List<AdminTestAttempt> allNonPlan = new ArrayList<>();
            allNonPlan.addAll(codingTestExams(codingTests, jobPrefix));
            allNonPlan.addAll(practiceChapterExams);
            allNonPlan.addAll(commExams);
            if (jobPrefix != null && !jobPrefix.isBlank()) {
                allNonPlan.addAll(buildReassessments(email, jobPrefix));
            }
            allNonPlan.sort(bySubmittedDesc());

            List<AdminDailyActivity> emptyPlanDaily = buildDailyActivity(List.of(), allNonPlan, practiceByDay);
            if (emptyPlanDaily.isEmpty() && totalPracticeAnswered == 0 && allNonPlan.isEmpty()) {
                return List.of();
            }
            int taken = allNonPlan.size();
            int passed = (int) allNonPlan.stream().filter(t -> Boolean.TRUE.equals(t.passed())).count();
            Integer avg = allNonPlan.isEmpty() ? null
                    : (int) Math.round(allNonPlan.stream()
                            .filter(t -> t.score() != null)
                            .mapToInt(AdminTestAttempt::score)
                            .average().orElse(0));

            return List.of(new AdminCandidateLearningSummary(
                    email, jobPrefix == null ? "" : jobPrefix,
                    jobPrefix == null || jobPrefix.isBlank() ? "No roadmap yet" : analyzer.jobTitle(jobPrefix),
                    false, null, 0, 0, 0, 0, taken, passed, avg,
                    totalPracticeAnswered, totalPracticeCorrect, streak,
                    jobPrefix == null || jobPrefix.isBlank() ? List.of() : analyzer.jobKeySkills(jobPrefix),
                    List.of(), List.of(), emptyPlanDaily,
                    allNonPlan.stream().limit(50).toList()));
        }

        List<AdminCandidateLearningSummary> out = new ArrayList<>();
        for (LearningPlan plan : plans) {
            List<LearningTopic> topics = topicRepository.findByPlanIdOrderByPositionAsc(plan.getId());
            List<LearningTopicTest> tests = testRepository
                    .findByPlanIdAndCandidateEmailIgnoreCaseOrderByCreatedAtDesc(plan.getId(), email);
            List<LearningTopicTest> submitted = tests.stream()
                    .filter(t -> LearningTopicTest.SUBMITTED.equals(t.getStatus()) && t.getScore() != null)
                    .toList();

            Map<String, LearningTopic> topicByKey = new LinkedHashMap<>();
            for (LearningTopic t : topics) {
                topicByKey.put(t.getTopicKey(), t);
            }

            // Per-skill rollup
            Map<String, List<LearningTopic>> bySkill = new LinkedHashMap<>();
            for (LearningTopic t : topics) {
                bySkill.computeIfAbsent(t.getSkillName(), k -> new ArrayList<>()).add(t);
            }

            List<AdminSkillProgress> skillProgress = new ArrayList<>();
            for (Map.Entry<String, List<LearningTopic>> entry : bySkill.entrySet()) {
                String skill = entry.getKey();
                List<LearningTopic> sTopics = entry.getValue();
                int sTotal = sTopics.size();
                int sDone = (int) sTopics.stream().filter(t -> LearningTopic.COMPLETED.equals(t.getStatus())).count();
                int sActive = (int) sTopics.stream().filter(t -> LearningTopic.IN_PROGRESS.equals(t.getStatus())).count();
                int sPct = sTotal == 0 ? 0 : Math.round(sDone * 100f / sTotal);

                Integer baseline = sTopics.stream()
                        .map(LearningTopic::getBaselineScore)
                        .filter(b -> b != null)
                        .findFirst().orElse(null);

                List<Integer> sScores = submitted.stream()
                        .filter(test -> test.getTopicKey() != null && topicByKey.containsKey(test.getTopicKey()))
                        .filter(test -> skill.equalsIgnoreCase(topicByKey.get(test.getTopicKey()).getSkillName()))
                        .map(LearningTopicTest::getScore)
                        .toList();
                Integer avgScore = sScores.isEmpty() ? null
                        : (int) Math.round(sScores.stream().mapToInt(Integer::intValue).average().orElse(0));

                Integer latestRetest = submitted.stream()
                        .filter(test -> LearningTopicTest.KIND_RETEST.equals(test.getKind()))
                        .filter(test -> test.getTopicKey() != null && topicByKey.containsKey(test.getTopicKey()))
                        .filter(test -> skill.equalsIgnoreCase(topicByKey.get(test.getTopicKey()).getSkillName()))
                        .map(LearningTopicTest::getScore)
                        .findFirst().orElse(null);

                String status = sDone == sTotal && sTotal > 0 ? "COMPLETED"
                        : (sDone > 0 || sActive > 0) ? "IN_PROGRESS" : "NOT_STARTED";
                skillProgress.add(new AdminSkillProgress(skill, baseline, sTotal, sDone, sActive, sPct, avgScore,
                        latestRetest, status));
            }

            int total = topics.size();
            int done = (int) topics.stream().filter(t -> LearningTopic.COMPLETED.equals(t.getStatus())).count();
            int active = (int) topics.stream().filter(t -> LearningTopic.IN_PROGRESS.equals(t.getStatus())).count();
            int pct = total == 0 ? 0 : Math.round(done * 100f / total);

            // Merge ALL exams taken in Learning into one unified chronological history:
            List<AdminTestAttempt> allExams = new ArrayList<>();
            for (LearningTopicTest t : submitted) {
                LearningTopic topic = t.getTopicKey() == null ? null : topicByKey.get(t.getTopicKey());
                String tTitle = topic != null ? topic.getTitle()
                        : LearningTopicTest.KIND_FINAL.equals(t.getKind()) ? "Final Roadmap Assessment" : "Topic Test";
                String tSkill = topic != null ? topic.getSkillName() : "All Skills";
                allExams.add(new AdminTestAttempt(t.getTestKey(), t.getKind(), tTitle, tSkill,
                        t.getScore(), t.getCorrectCount(), t.getTotalQuestions(),
                        t.getPassed(), t.getSubmittedAt()));
            }
            allExams.addAll(practiceChapterExams);
            allExams.addAll(codingTestExams(codingTests, plan.getJobPrefix()));
            allExams.addAll(buildReassessments(email, plan.getJobPrefix()));
            allExams.addAll(commExams);
            allExams.sort(bySubmittedDesc());

            int testsTaken = allExams.size();
            int testsPassed = (int) allExams.stream().filter(t -> Boolean.TRUE.equals(t.passed())).count();
            Integer avgTestScore = allExams.isEmpty() ? null
                    : (int) Math.round(allExams.stream()
                            .filter(t -> t.score() != null)
                            .mapToInt(AdminTestAttempt::score)
                            .average().orElse(0));

            List<AdminTopicProgress> topicProgress = topics.stream()
                    .map(t -> {
                        List<LearningTopicTest> topicTests = submitted.stream()
                                .filter(test -> t.getTopicKey().equals(test.getTopicKey()))
                                .toList();
                        Integer bestScore = topicTests.stream()
                                .map(LearningTopicTest::getScore)
                                .max(Integer::compareTo)
                                .orElse(null);
                        Integer retestScore = topicTests.stream()
                                .filter(test -> LearningTopicTest.KIND_RETEST.equals(test.getKind()))
                                .map(LearningTopicTest::getScore)
                                .findFirst()
                                .orElse(null);
                        return new AdminTopicProgress(
                                t.getTopicKey(),
                                t.getSkillName(),
                                t.getProgramStage() == null ? "FOUNDATION" : t.getProgramStage(),
                                t.getTitle(),
                                t.getStatus(),
                                t.getBaselineScore(),
                                bestScore,
                                retestScore,
                                topicTests.size(),
                                t.getStartedAt(),
                                t.getCompletedAt());
                    }).toList();

            List<AdminDailyActivity> daily = buildDailyActivity(topics, allExams, practiceByDay);

            out.add(new AdminCandidateLearningSummary(
                    email, plan.getJobPrefix(),
                    plan.getJobTitle() != null ? plan.getJobTitle() : analyzer.jobTitle(plan.getJobPrefix()),
                    true, plan.getGeneratedAt(),
                    total, done, active, pct,
                    testsTaken, testsPassed, avgTestScore,
                    totalPracticeAnswered, totalPracticeCorrect, streak,
                    analyzer.jobKeySkills(plan.getJobPrefix()),
                    skillProgress, topicProgress, daily,
                    allExams.stream().limit(50).toList()));
        }
        return out;
    }

    /** Groups attempted syllabus MCQ and Coding questions per chapter into clear exam rows. */
    private List<AdminTestAttempt> buildPracticeChapterExams(List<PracticeItem> items) {
        Map<String, List<PracticeItem>> grouped = new LinkedHashMap<>();
        for (PracticeItem item : items) {
            if (PracticeItem.NOT_STARTED.equals(item.getStatus())) {
                continue;
            }
            String key = item.getSubjectKey() + "|" + item.getTopicKey() + "|" + item.getKind();
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(item);
        }

        List<AdminTestAttempt> out = new ArrayList<>();
        for (Map.Entry<String, List<PracticeItem>> entry : grouped.entrySet()) {
            List<PracticeItem> group = entry.getValue();
            PracticeItem first = group.get(0);
            int total = group.size();
            int solved = (int) group.stream().filter(PracticeItem::isSolved).count();
            int score = total == 0 ? 0 : Math.round(solved * 100f / total);

            LocalDateTime latest = group.stream()
                    .map(i -> i.getSolvedAt() != null ? i.getSolvedAt() : i.getCreatedAt())
                    .filter(d -> d != null)
                    .max(LocalDateTime::compareTo)
                    .orElse(null);

            var subject = PracticeCatalog.subject(first.getSubjectKey());
            String skillName = subject.map(PracticeCatalog.Subject::title).orElse(formatSkill(first.getSubjectKey()));
            String topicTitle = subject
                    .flatMap(s -> s.topic(first.getTopicKey()))
                    .map(PracticeCatalog.Topic::title)
                    .orElse(formatSkill(first.getTopicKey()));
            String kind = PracticeItem.CODING.equalsIgnoreCase(first.getKind()) ? "PRACTICE_CODING" : "PRACTICE_MCQ";
            String suffix = PracticeItem.CODING.equalsIgnoreCase(first.getKind()) ? " — Coding Exam" : " — MCQ Exam";

            out.add(new AdminTestAttempt(
                    "hub-" + entry.getKey(),
                    kind,
                    topicTitle + suffix,
                    skillName,
                    score,
                    solved,
                    total,
                    score >= PASS_MARK,
                    latest));
        }
        return out;
    }

    /** Practice, weekly and final coding tests of one job, or of every job when none is given. */
    private static List<AdminTestAttempt> codingTestExams(List<LearningCodingAttempt> tests, String jobPrefix) {
        return tests.stream()
                .filter(a -> jobPrefix == null || jobPrefix.isBlank() || jobPrefix.equalsIgnoreCase(a.getJobPrefix()))
                .map(a -> new AdminTestAttempt("coding-" + a.getAttemptKey(), "CODING_TEST",
                        switch (a.getKind()) {
                            case LearningCodingAttempt.KIND_WEEKLY -> "Weekly coding test";
                            case LearningCodingAttempt.KIND_FINAL -> "Final coding test";
                            default -> "Coding practice"
                                    + (CodingTopic.named(a.getTopic()) == null ? ""
                                            : ": " + CodingTopic.named(a.getTopic()).title())
                                    + (a.getTryNo() == null ? "" : ", try " + a.getTryNo());
                        }, "Coding", a.getScore(), a.getTestsPassed(), a.getTestsTotal(), a.getPassed(),
                        a.getSubmittedAt()))
                .toList();
    }

    private List<AdminTestAttempt> buildReassessments(String email, String jobPrefix) {
        if (jobPrefix == null || jobPrefix.isBlank()) {
            return List.of();
        }
        return reassessmentRepository
                .findByCandidateEmailIgnoreCaseAndJobPrefixAndStatusOrderBySubmittedAtDesc(
                        email, jobPrefix, ReassessmentAttempt.SUBMITTED)
                .stream()
                .filter(r -> r.getScore() != null)
                .map(r -> new AdminTestAttempt(
                        "reassess-" + r.getAttemptKey(),
                        "REASSESSMENT",
                        "Career Reassessment (" + jobPrefix + ")",
                        "All Skills",
                        r.getScore(),
                        null,
                        100,
                        r.getScore() >= PASS_MARK,
                        r.getSubmittedAt() != null ? r.getSubmittedAt() : r.getCreatedAt()))
                .toList();
    }

    private Comparator<AdminTestAttempt> bySubmittedDesc() {
        return Comparator.comparing(
                (AdminTestAttempt t) -> t.submittedAt() != null ? t.submittedAt() : LocalDateTime.MIN)
                .reversed();
    }

    private String formatSkill(String raw) {
        if (raw == null || raw.isBlank()) {
            return "General";
        }
        String clean = raw.replace('-', ' ').replace('_', ' ').trim();
        return clean.isEmpty() ? "General" : clean.substring(0, 1).toUpperCase(Locale.ROOT) + clean.substring(1).toLowerCase(Locale.ROOT);
    }

    private List<AdminDailyActivity> buildDailyActivity(List<LearningTopic> topics,
            List<AdminTestAttempt> allExams, Map<LocalDate, PracticeActivity> practiceByDay) {
        Map<LocalDate, DayAcc> map = new TreeMap<>(Comparator.reverseOrder());

        for (LearningTopic t : topics) {
            if (t.getStartedAt() != null) {
                map.computeIfAbsent(t.getStartedAt().toLocalDate(), d -> new DayAcc()).topicsStarted++;
            }
            if (t.getCompletedAt() != null) {
                map.computeIfAbsent(t.getCompletedAt().toLocalDate(), d -> new DayAcc()).topicsCompleted++;
            }
        }
        for (AdminTestAttempt test : allExams) {
            if (test.submittedAt() != null && test.score() != null) {
                DayAcc acc = map.computeIfAbsent(test.submittedAt().toLocalDate(), d -> new DayAcc());
                acc.testsTaken++;
                if (Boolean.TRUE.equals(test.passed())) {
                    acc.testsPassed++;
                }
                acc.scoreSum += test.score();
            }
        }
        for (Map.Entry<LocalDate, PracticeActivity> e : practiceByDay.entrySet()) {
            DayAcc acc = map.computeIfAbsent(e.getKey(), d -> new DayAcc());
            acc.practiceAttempted += e.getValue().getAttemptedCount();
            acc.practiceSolved += e.getValue().getSolvedCount();
        }

        List<AdminDailyActivity> out = new ArrayList<>();
        int count = 0;
        for (Map.Entry<LocalDate, DayAcc> e : map.entrySet()) {
            if (count++ >= 30) {
                break;
            }
            DayAcc a = e.getValue();
            Integer avg = a.testsTaken == 0 ? null : Math.round(a.scoreSum * 1f / a.testsTaken);
            out.add(new AdminDailyActivity(e.getKey(), a.topicsStarted, a.topicsCompleted,
                    a.testsTaken, a.testsPassed, avg, a.practiceAttempted, a.practiceSolved));
        }
        return out;
    }

    private int computeStreak(Map<LocalDate, PracticeActivity> practiceByDay) {
        LocalDate day = LocalDate.now();
        if (!hasSolved(practiceByDay, day)) {
            day = day.minusDays(1);
        }
        int streak = 0;
        while (hasSolved(practiceByDay, day)) {
            streak++;
            day = day.minusDays(1);
        }
        return streak;
    }

    private boolean hasSolved(Map<LocalDate, PracticeActivity> map, LocalDate day) {
        PracticeActivity pa = map.get(day);
        return pa != null && pa.getSolvedCount() > 0;
    }

    private static final class DayAcc {
        int topicsStarted;
        int topicsCompleted;
        int testsTaken;
        int testsPassed;
        int scoreSum;
        int practiceAttempted;
        int practiceSolved;
    }
}
