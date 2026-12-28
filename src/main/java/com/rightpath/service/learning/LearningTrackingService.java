package com.rightpath.service.learning;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rightpath.dto.learning.LearningDtos.AdminCandidateLearningSummary;
import com.rightpath.dto.learning.LearningDtos.AdminDailyActivity;
import com.rightpath.dto.learning.LearningDtos.AdminSkillProgress;
import com.rightpath.dto.learning.LearningDtos.AdminTestAttempt;
import com.rightpath.dto.learning.LearningDtos.AdminTopicProgress;
import com.rightpath.entity.learning.LearningPlan;
import com.rightpath.entity.learning.LearningPracticeQuestion;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.entity.learning.LearningTopicTest;
import com.rightpath.entity.learning.PracticeActivity;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.repository.learning.LearningPracticeQuestionRepository;
import com.rightpath.repository.learning.LearningTopicRepository;
import com.rightpath.repository.learning.LearningTopicTestRepository;
import com.rightpath.repository.learning.PracticeActivityRepository;

/**
 * Staff-facing read service that shows how much a candidate has learned on
 * their roadmap, per-skill mastery & MCQ scores, and daily learning/assessment
 * activity.
 */
@Service
public class LearningTrackingService {

    private final LearningPlanRepository planRepository;
    private final LearningTopicRepository topicRepository;
    private final LearningTopicTestRepository testRepository;
    private final LearningPracticeQuestionRepository practiceRepository;
    private final PracticeActivityRepository activityRepository;
    private final SkillGapAnalyzer analyzer;

    public LearningTrackingService(LearningPlanRepository planRepository,
            LearningTopicRepository topicRepository,
            LearningTopicTestRepository testRepository,
            LearningPracticeQuestionRepository practiceRepository,
            PracticeActivityRepository activityRepository,
            SkillGapAnalyzer analyzer) {
        this.planRepository = planRepository;
        this.topicRepository = topicRepository;
        this.testRepository = testRepository;
        this.practiceRepository = practiceRepository;
        this.activityRepository = activityRepository;
        this.analyzer = analyzer;
    }

    /**
     * Returns learning progress and daily assessment logs for every saved
     * roadmap belonging to a candidate (optionally filtered to one jobPrefix).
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

        List<LearningPracticeQuestion> allPractice = practiceRepository.findByCandidateEmailIgnoreCase(email);
        int practiceAnswered = (int) allPractice.stream().filter(q -> q.getSelectedIndex() != null).count();
        int practiceCorrect = (int) allPractice.stream().filter(q -> Boolean.TRUE.equals(q.getCorrect())).count();

        if (plans.isEmpty()) {
            // Candidate has not built a roadmap yet — still surface practice activity if any exists.
            List<AdminDailyActivity> emptyPlanDaily = buildDailyActivity(List.of(), List.of(), practiceByDay);
            if (emptyPlanDaily.isEmpty() && practiceAnswered == 0) {
                return List.of();
            }
            return List.of(new AdminCandidateLearningSummary(
                    email, jobPrefix == null ? "" : jobPrefix,
                    jobPrefix == null || jobPrefix.isBlank() ? "No roadmap yet" : analyzer.jobTitle(jobPrefix),
                    false, null, 0, 0, 0, 0, 0, 0, null,
                    practiceAnswered, practiceCorrect, streak,
                    jobPrefix == null || jobPrefix.isBlank() ? List.of() : analyzer.jobKeySkills(jobPrefix),
                    List.of(), List.of(), emptyPlanDaily, List.of()));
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

            int testsTaken = submitted.size();
            int testsPassed = (int) submitted.stream().filter(t -> Boolean.TRUE.equals(t.getPassed())).count();
            Integer avgTestScore = submitted.isEmpty() ? null
                    : (int) Math.round(submitted.stream().mapToInt(LearningTopicTest::getScore).average().orElse(0));

            List<AdminTestAttempt> recentTests = submitted.stream()
                    .sorted(Comparator.comparing(
                            (LearningTopicTest t) -> t.getSubmittedAt() != null ? t.getSubmittedAt() : LocalDateTime.MIN)
                            .reversed())
                    .limit(30)
                    .map(t -> {
                        LearningTopic topic = t.getTopicKey() == null ? null : topicByKey.get(t.getTopicKey());
                        String tTitle = topic != null ? topic.getTitle()
                                : LearningTopicTest.KIND_FINAL.equals(t.getKind()) ? "Final Roadmap Assessment" : "Topic Test";
                        String tSkill = topic != null ? topic.getSkillName() : "All Skills";
                        return new AdminTestAttempt(t.getTestKey(), t.getKind(), tTitle, tSkill,
                                t.getScore(), t.getCorrectCount(), t.getTotalQuestions(),
                                t.getPassed(), t.getSubmittedAt());
                    }).toList();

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

            List<AdminDailyActivity> daily = buildDailyActivity(topics, submitted, practiceByDay);

            out.add(new AdminCandidateLearningSummary(
                    email, plan.getJobPrefix(),
                    plan.getJobTitle() != null ? plan.getJobTitle() : analyzer.jobTitle(plan.getJobPrefix()),
                    true, plan.getGeneratedAt(),
                    total, done, active, pct,
                    testsTaken, testsPassed, avgTestScore,
                    practiceAnswered, practiceCorrect, streak,
                    analyzer.jobKeySkills(plan.getJobPrefix()),
                    skillProgress, topicProgress, daily, recentTests));
        }
        return out;
    }

    private List<AdminDailyActivity> buildDailyActivity(List<LearningTopic> topics,
            List<LearningTopicTest> submittedTests, Map<LocalDate, PracticeActivity> practiceByDay) {
        Map<LocalDate, DayAcc> map = new TreeMap<>(Comparator.reverseOrder());

        for (LearningTopic t : topics) {
            if (t.getStartedAt() != null) {
                map.computeIfAbsent(t.getStartedAt().toLocalDate(), d -> new DayAcc()).topicsStarted++;
            }
            if (t.getCompletedAt() != null) {
                map.computeIfAbsent(t.getCompletedAt().toLocalDate(), d -> new DayAcc()).topicsCompleted++;
            }
        }
        for (LearningTopicTest test : submittedTests) {
            if (test.getSubmittedAt() != null && test.getScore() != null) {
                DayAcc acc = map.computeIfAbsent(test.getSubmittedAt().toLocalDate(), d -> new DayAcc());
                acc.testsTaken++;
                if (Boolean.TRUE.equals(test.getPassed())) {
                    acc.testsPassed++;
                }
                acc.scoreSum += test.getScore();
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
