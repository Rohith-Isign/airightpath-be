package com.rightpath.service.learning.practice;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.rightpath.dto.learning.PracticeDtos.BadgeView;
import com.rightpath.dto.learning.PracticeDtos.DayView;
import com.rightpath.dto.learning.PracticeDtos.StreakView;
import com.rightpath.entity.learning.PracticeItem;

/**
 * Streaks and badges, as pure functions of saved progress.
 *
 * <p>Nothing here is stored: badges and streaks are recomputed from the
 * candidate's questions and practice days each time, so they can never drift
 * from the real progress and need no migration when a rule changes.</p>
 *
 * <p>Rules:</p>
 * <ul>
 *   <li>A <b>practice day</b> is a day (business time zone) with at least one
 *       solved question.</li>
 *   <li>The <b>current streak</b> counts back from today; if today has no
 *       solve yet, from yesterday, so the streak is not shown as broken
 *       before the day is over.</li>
 *   <li>A <b>topic is mastered</b> when it has questions and every one of them
 *       is solved.</li>
 * </ul>
 */
public final class PracticeProgress {

    private PracticeProgress() {
    }

    // ── Streak ────────────────────────────────────────────────────────────

    public static StreakView streak(Collection<LocalDate> practiceDays, LocalDate today) {
        Set<LocalDate> days = new TreeSet<>(practiceDays);
        boolean solvedToday = days.contains(today);

        int current = 0;
        LocalDate cursor = solvedToday ? today : today.minusDays(1);
        while (days.contains(cursor)) {
            current++;
            cursor = cursor.minusDays(1);
        }

        int best = 0;
        int run = 0;
        LocalDate previous = null;
        for (LocalDate day : days) {
            run = previous != null && previous.plusDays(1).equals(day) ? run + 1 : 1;
            best = Math.max(best, run);
            previous = day;
        }

        List<DayView> week = new ArrayList<>(7);
        for (int i = 6; i >= 0; i--) {
            LocalDate day = today.minusDays(i);
            String label = day.getDayOfWeek().getDisplayName(TextStyle.NARROW, Locale.ENGLISH);
            week.add(new DayView(day, label, days.contains(day), i == 0));
        }
        return new StreakView(current, best, solvedToday, week);
    }

    // ── Badges ────────────────────────────────────────────────────────────

    private record Rule(String key, String title, String description, String icon, int target, Metric metric) {
    }

    private enum Metric {
        SOLVED, CODING_SOLVED, MCQ_SOLVED, BEST_STREAK, TOPICS_MASTERED, ADVANCED_SOLVED, SUBJECTS_STARTED
    }

    /** In the order a candidate usually earns them; the first unearned one is "next". */
    private static final List<Rule> RULES = List.of(
            new Rule("first-solve", "First step", "Solve your first practice question.", "footprints", 1,
                    Metric.SOLVED),
            new Rule("streak-3", "On a roll", "Practise 3 days in a row.", "flame", 3, Metric.BEST_STREAK),
            new Rule("coder-5", "Code runner", "Solve 5 coding problems.", "code", 5, Metric.CODING_SOLVED),
            new Rule("mcq-25", "Quick thinker", "Answer 25 MCQs correctly.", "zap", 25, Metric.MCQ_SOLVED),
            new Rule("topic-master", "Topic master", "Solve every question in a topic.", "medal", 1,
                    Metric.TOPICS_MASTERED),
            new Rule("streak-7", "7-day practice streak", "Practise 7 days in a row.", "flame", 7,
                    Metric.BEST_STREAK),
            new Rule("solved-50", "Half century", "Solve 50 questions.", "target", 50, Metric.SOLVED),
            new Rule("explorer", "Explorer", "Solve questions in 3 different subjects.", "compass", 3,
                    Metric.SUBJECTS_STARTED),
            new Rule("advanced", "Into the deep end", "Solve 5 questions in Advanced topics.", "rocket", 5,
                    Metric.ADVANCED_SOLVED),
            new Rule("coder-25", "Problem solver", "Solve 25 coding problems.", "trophy", 25, Metric.CODING_SOLVED),
            new Rule("topics-10", "Path finder", "Master 10 topics.", "map", 10, Metric.TOPICS_MASTERED),
            new Rule("streak-30", "Unstoppable", "Practise 30 days in a row.", "crown", 30, Metric.BEST_STREAK),
            new Rule("solved-200", "Double century", "Solve 200 questions.", "star", 200, Metric.SOLVED));

    public static List<BadgeView> badges(List<PracticeItem> items, int bestStreak) {
        Map<Metric, Integer> values = metrics(items, bestStreak);
        return RULES.stream().map(r -> {
            int current = values.getOrDefault(r.metric(), 0);
            return new BadgeView(r.key(), r.title(), r.description(), r.icon(), current >= r.target(),
                    Math.min(current, r.target()), r.target());
        }).toList();
    }

    /** The first badge not yet earned, or null when every badge is earned. */
    public static BadgeView next(List<BadgeView> badges) {
        return badges.stream().filter(b -> !b.earned()).findFirst().orElse(null);
    }

    /** Badges in {@code after} that were not earned in {@code before}: what to celebrate. */
    public static List<BadgeView> newlyEarned(List<BadgeView> before, List<BadgeView> after) {
        Set<String> had = before.stream().filter(BadgeView::earned).map(BadgeView::key).collect(Collectors.toSet());
        return after.stream().filter(b -> b.earned() && !had.contains(b.key())).toList();
    }

    /** Share of a topic's questions answered right for it to count as mastered. */
    public static final int MASTERY_PERCENT = 70;

    /**
     * A topic is mastered once every question has been answered (an MCQ answered,
     * a coding problem solved or tried) and at least {@link #MASTERY_PERCENT}% are
     * right. An MCQ's first answer is final, so "every question solved" would make
     * one wrong click lock the topic out of mastery for good.
     */
    public static boolean isMastered(List<PracticeItem> list) {
        if (list.isEmpty()) {
            return false;
        }
        if (list.stream().anyMatch(i -> PracticeItem.NOT_STARTED.equals(i.getStatus()))) {
            return false;
        }
        long solved = list.stream().filter(PracticeItem::isSolved).count();
        return solved * 100 >= (long) MASTERY_PERCENT * list.size();
    }

    public static int topicsMastered(List<PracticeItem> items) {
        Map<String, List<PracticeItem>> byTopic = items.stream()
                .collect(Collectors.groupingBy(i -> i.getSubjectKey() + "/" + i.getTopicKey()));
        return (int) byTopic.values().stream().filter(PracticeProgress::isMastered)
                .count();
    }

    private static Map<Metric, Integer> metrics(List<PracticeItem> items, int bestStreak) {
        Map<Metric, Integer> m = new HashMap<>();
        List<PracticeItem> solved = items.stream().filter(PracticeItem::isSolved).toList();
        m.put(Metric.SOLVED, solved.size());
        m.put(Metric.CODING_SOLVED, (int) solved.stream().filter(i -> PracticeItem.CODING.equals(i.getKind())).count());
        m.put(Metric.MCQ_SOLVED, (int) solved.stream().filter(i -> PracticeItem.MCQ.equals(i.getKind())).count());
        m.put(Metric.BEST_STREAK, bestStreak);
        m.put(Metric.TOPICS_MASTERED, topicsMastered(items));
        m.put(Metric.SUBJECTS_STARTED, (int) solved.stream().map(PracticeItem::getSubjectKey).distinct().count());
        m.put(Metric.ADVANCED_SOLVED, (int) solved.stream().filter(PracticeProgress::isAdvanced).count());
        return m;
    }

    private static boolean isAdvanced(PracticeItem item) {
        return PracticeCatalog.subject(item.getSubjectKey())
                .flatMap(s -> s.topic(item.getTopicKey()))
                .map(t -> t.level() == PracticeCatalog.Level.ADVANCED)
                .orElse(false);
    }
}
