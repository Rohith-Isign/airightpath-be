package com.rightpath.service.learning;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rightpath.dto.learning.LearningOverviewDtos.LearnerRow;
import com.rightpath.dto.learning.LearningOverviewDtos.LearnerSkill;
import com.rightpath.entity.learning.LearningCodingAttempt;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.entity.learning.LearningTopicTest;
import com.rightpath.repository.UsersRepository;
import com.rightpath.repository.learning.LearningCodingAttemptRepository;
import com.rightpath.repository.learning.LearningCodingAttemptRepository.CodingRow;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.repository.learning.LearningPlanRepository.PlanRow;
import com.rightpath.repository.learning.LearningTopicRepository;
import com.rightpath.repository.learning.LearningTopicRepository.TopicRow;
import com.rightpath.repository.learning.LearningTopicTestRepository;
import com.rightpath.repository.learning.LearningTopicTestRepository.TestRow;
import com.rightpath.repository.learning.LearningUpdateRepository;
import com.rightpath.repository.learning.PracticeActivityRepository;
import com.rightpath.util.BusinessSchedule;

/**
 * Every learner on one page, for the admin. Reads only the columns it needs, in a fixed number of queries whatever the
 * number of candidates: the lessons, questions and code in these tables are large.
 */
@Service
public class LearningOverviewService {

    static final int INACTIVE_DAYS = 7;
    /** Failed tests on one topic, still not completed, before a candidate counts as stuck. */
    static final int STUCK_AFTER = 3;

    /** Emails are compared without case; the tables were not all written the same way. */
    private record Key(String email, String job) {
        static Key of(String email, String job) {
            return new Key(lower(email), job == null ? "" : job.trim().toUpperCase(Locale.ROOT));
        }
    }

    private final LearningPlanRepository plans;
    private final LearningTopicRepository topics;
    private final LearningTopicTestRepository tests;
    private final LearningCodingAttemptRepository codingTests;
    private final PracticeActivityRepository practice;
    private final LearningUpdateRepository updates;
    private final LearningEntitlementService access;
    private final UsersRepository users;
    private final SkillGapAnalyzer analyzer;
    private final BusinessSchedule schedule;

    public LearningOverviewService(LearningPlanRepository plans, LearningTopicRepository topics,
            LearningTopicTestRepository tests, LearningCodingAttemptRepository codingTests,
            PracticeActivityRepository practice, LearningUpdateRepository updates, LearningEntitlementService access,
            UsersRepository users, SkillGapAnalyzer analyzer, BusinessSchedule schedule) {
        this.plans = plans;
        this.topics = topics;
        this.tests = tests;
        this.codingTests = codingTests;
        this.practice = practice;
        this.updates = updates;
        this.access = access;
        this.users = users;
        this.analyzer = analyzer;
        this.schedule = schedule;
    }

    @Transactional(readOnly = true)
    public List<LearnerRow> learners() {
        LocalDateTime now = schedule.now();
        Map<Key, PlanRow> planBy = new LinkedHashMap<>();
        plans.findAllRows().forEach(p -> planBy.put(Key.of(p.getCandidateEmail(), p.getJobPrefix()), p));
        Map<Long, List<TopicRow>> topicsBy = topics.findAllRows().stream()
                .collect(Collectors.groupingBy(TopicRow::getPlanId));
        Map<Long, List<TestRow>> testsBy = tests.findSubmittedRows().stream()
                .collect(Collectors.groupingBy(TestRow::getPlanId));
        Map<Key, List<CodingRow>> codingBy = codingTests.findAllRows().stream()
                .collect(Collectors.groupingBy(c -> Key.of(c.getCandidateEmail(), c.getJobPrefix())));

        // Practice and learning updates are not tied to a job, so they count as activity on each of them.
        Map<String, LocalDateTime> activeBy = new HashMap<>();
        practice.findLastDays().forEach(d -> latest(activeBy, d.getCandidateEmail(), d.getLastDay().atStartOfDay()));
        updates.findLastTimes().forEach(d -> latest(activeBy, d.getCandidateEmail(), d.getLastAt()));

        Set<String> learnOn = access.learnEnabledEmails();
        Set<Key> keys = new java.util.LinkedHashSet<>(planBy.keySet());
        keys.addAll(codingBy.keySet());
        Set<String> withJob = keys.stream().map(Key::email).collect(Collectors.toSet());
        learnOn.stream().filter(e -> !withJob.contains(e)).forEach(e -> keys.add(new Key(e, "")));

        Map<String, String> names = names(keys.stream().map(Key::email).collect(Collectors.toCollection(TreeSet::new)));
        Map<String, String> jobTitles = new HashMap<>();
        List<LearnerRow> out = new ArrayList<>();
        for (Key key : keys) {
            PlanRow plan = planBy.get(key);
            List<CodingRow> coding = codingBy.getOrDefault(key, List.of());
            String job = plan != null ? plan.getJobPrefix() : coding.isEmpty() ? "" : coding.get(0).getJobPrefix();
            String title = job.isEmpty() ? null : plan != null && plan.getJobTitle() != null ? plan.getJobTitle()
                    : jobTitles.computeIfAbsent(job, analyzer::jobTitle);
            out.add(row(key.email(), names.getOrDefault(key.email(), key.email()), job, title,
                    learnOn.contains(key.email()), plan != null,
                    plan == null ? List.of() : topicsBy.getOrDefault(plan.getId(), List.of()),
                    plan == null ? List.of() : testsBy.getOrDefault(plan.getId(), List.of()), coding,
                    activeBy.get(key.email()), now));
        }
        out.sort(Comparator.comparing(LearnerRow::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(LearnerRow::jobPrefix));
        return out;
    }

    static LearnerRow row(String email, String name, String job, String jobTitle, boolean learnOn, boolean hasPlan,
            List<TopicRow> topics, List<TestRow> tests, List<CodingRow> coding, LocalDateTime otherActivity,
            LocalDateTime now) {
        int done = (int) topics.stream().filter(LearningOverviewService::completed).count();
        int percent = topics.isEmpty() ? 0 : Math.round(done * 100f / topics.size());
        List<CodingRow> assigned = coding.stream().filter(c -> c.getAssignedBy() != null).toList();
        int missed = (int) assigned.stream().filter(c -> unopened(c) && c.getDueAt() != null
                && now.isAfter(c.getDueAt())).count();
        int waiting = (int) assigned.stream()
                .filter(c -> LearningCodingAttempt.STARTED.equals(c.getStatus())).count() - missed;

        LocalDateTime lastActive = Stream.of(
                topics.stream().flatMap(t -> Stream.of(t.getStartedAt(), t.getCompletedAt())),
                tests.stream().map(TestRow::getSubmittedAt),
                coding.stream().flatMap(c -> Stream.of(c.getStartedAt(), c.getSubmittedAt())),
                Stream.of(otherActivity)).flatMap(s -> s).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);

        String stuckOn = topics.stream().filter(t -> !completed(t))
                .filter(t -> tests.stream().filter(x -> t.getTopicKey().equals(x.getTopicKey())
                        && !Boolean.TRUE.equals(x.getPassed())).count() >= STUCK_AFTER)
                .map(TopicRow::getTitle).findFirst().orElse(null);
        String status = !topics.isEmpty() && done == topics.size() ? "COMPLETED"
                : lastActive == null ? "NOT_STARTED"
                : stuckOn != null ? "STUCK"
                : lastActive.isBefore(now.minusDays(INACTIVE_DAYS)) ? "INACTIVE" : "ACTIVE";

        Map<String, List<TopicRow>> bySkill = topics.stream()
                .collect(Collectors.groupingBy(TopicRow::getSkillName, LinkedHashMap::new, Collectors.toList()));
        List<LearnerSkill> skills = bySkill.entrySet().stream().map(s -> {
            Set<String> mine = s.getValue().stream().map(TopicRow::getTopicKey).collect(Collectors.toSet());
            return new LearnerSkill(s.getKey(), (int) s.getValue().stream().filter(LearningOverviewService::completed)
                    .count(), s.getValue().size(),
                    average(tests.stream().filter(t -> mine.contains(t.getTopicKey())).map(TestRow::getScore)));
        }).toList();

        return new LearnerRow(email, name, job, jobTitle, learnOn, hasPlan, topics.size(), done, percent,
                average(tests.stream().map(TestRow::getScore)),
                submitted(coding, LearningCodingAttempt.KIND_WEEKLY)
                        .max(Comparator.comparing(CodingRow::getSubmittedAt)).map(CodingRow::getScore).orElse(null),
                submitted(coding, LearningCodingAttempt.KIND_FINAL).map(CodingRow::getScore)
                        .max(Comparator.naturalOrder()).orElse(null),
                tests.stream().filter(t -> LearningTopicTest.KIND_FINAL.equals(t.getKind())).map(TestRow::getScore)
                        .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null),
                waiting, missed, lastActive, status, stuckOn, skills);
    }

    private static Stream<CodingRow> submitted(List<CodingRow> coding, String kind) {
        return coding.stream().filter(c -> kind.equals(c.getKind()) && c.getSubmittedAt() != null
                && c.getScore() != null);
    }

    private static boolean completed(TopicRow t) {
        return LearningTopic.COMPLETED.equals(t.getStatus());
    }

    private static boolean unopened(CodingRow c) {
        return LearningCodingAttempt.STARTED.equals(c.getStatus()) && c.getStartedAt() == null;
    }

    private static Integer average(Stream<Integer> scores) {
        OptionalDouble avg = scores.filter(Objects::nonNull).mapToInt(Integer::intValue).average();
        return avg.isPresent() ? (int) Math.round(avg.getAsDouble()) : null;
    }

    private Map<String, String> names(Collection<String> emails) {
        Map<String, String> out = new HashMap<>();
        if (!emails.isEmpty()) {
            users.findNames(emails).forEach(u -> {
                String name = Stream.of(u.getFirstName(), u.getLastName()).filter(Objects::nonNull).map(String::trim)
                        .filter(s -> !s.isEmpty()).collect(Collectors.joining(" "));
                if (!name.isEmpty()) {
                    out.put(lower(u.getEmail()), name);
                }
            });
        }
        return out;
    }

    private static void latest(Map<String, LocalDateTime> by, String email, LocalDateTime at) {
        if (at != null) {
            by.merge(lower(email), at, (a, b) -> a.isAfter(b) ? a : b);
        }
    }

    private static String lower(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
