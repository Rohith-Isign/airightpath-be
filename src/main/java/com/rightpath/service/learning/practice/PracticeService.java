package com.rightpath.service.learning.practice;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.rightpath.dto.CodeErrorInfo;
import com.rightpath.dto.learning.LearningDtos.LearningJob;
import com.rightpath.dto.learning.LearningDtos.SkillGap;
import com.rightpath.dto.learning.PracticeDtos.FocusView;
import com.rightpath.dto.learning.PracticeDtos.ChapterTip;
import com.rightpath.dto.learning.PracticeDtos.ChapterRef;
import com.rightpath.dto.learning.PracticeDtos.SkillLink;
import com.rightpath.dto.learning.PracticeDtos.SkillLinksRequest;
import com.rightpath.dto.learning.PracticeDtos.SkillTopics;
import com.rightpath.dto.learning.PracticeDtos.BadgeView;
import com.rightpath.dto.learning.PracticeDtos.CaseResult;
import com.rightpath.dto.learning.PracticeDtos.CodeRunRequest;
import com.rightpath.dto.learning.PracticeDtos.CodeRunResult;
import com.rightpath.dto.learning.PracticeDtos.CodeSubmitRequest;
import com.rightpath.dto.learning.PracticeDtos.CodingView;
import com.rightpath.dto.learning.PracticeDtos.HubView;
import com.rightpath.dto.learning.PracticeDtos.ItemSummary;
import com.rightpath.dto.learning.PracticeDtos.ItemView;
import com.rightpath.dto.learning.PracticeDtos.McqAnswerResult;
import com.rightpath.dto.learning.PracticeDtos.MistakeView;
import com.rightpath.dto.learning.PracticeDtos.McqView;
import com.rightpath.dto.learning.PracticeDtos.PracticeRecordRow;
import com.rightpath.dto.learning.PracticeDtos.PracticeStats;
import com.rightpath.dto.learning.PracticeDtos.SampleView;
import com.rightpath.dto.learning.PracticeDtos.StreakView;
import com.rightpath.dto.learning.PracticeDtos.SubjectCard;
import com.rightpath.dto.learning.PracticeDtos.SubjectView;
import com.rightpath.dto.learning.PracticeDtos.TopicRow;
import com.rightpath.dto.learning.PracticeDtos.UpNext;
import com.rightpath.entity.learning.PracticeActivity;
import com.rightpath.entity.learning.PracticeItem;
import com.rightpath.enums.LearningTier;
import com.rightpath.exceptions.LearningQuotaException;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.learning.PracticeActivityRepository;
import com.rightpath.repository.learning.PracticeItemRepository;
import com.rightpath.repository.learning.PracticeLessonRepository;
import com.rightpath.entity.learning.PracticeLesson;
import com.rightpath.dto.learning.PracticeDtos.LessonView;
import com.rightpath.dto.learning.PracticeDtos.PlaygroundRequest;
import com.rightpath.dto.learning.PracticeDtos.PlaygroundResult;
import com.rightpath.service.learning.practice.PracticeGenerator.StoredLesson;
import org.springframework.dao.DataIntegrityViolationException;
import com.rightpath.service.impl.CodeExecutionEngine;
import com.rightpath.service.impl.CodeExecutionEngine.CaseOutcome;
import com.rightpath.service.impl.CodeExecutionEngine.ExecutionReport;
import com.rightpath.service.impl.CodeExecutionEngine.RunCase;
import com.rightpath.service.learning.LearningAi;
import com.rightpath.service.learning.LearningEntitlementService;
import com.rightpath.service.learning.SkillGapAnalyzer;
import com.rightpath.service.learning.practice.PracticeCatalog.Subject;
import com.rightpath.service.learning.practice.PracticeCatalog.Topic;
import com.rightpath.service.learning.practice.PracticeGenerator.CodingAnswer;
import com.rightpath.service.learning.practice.PracticeGenerator.CodingContent;
import com.rightpath.service.learning.practice.PracticeGenerator.Draft;
import com.rightpath.service.learning.practice.PracticeGenerator.HiddenTest;
import com.rightpath.service.learning.practice.PracticeGenerator.McqAnswer;
import com.rightpath.service.learning.practice.PracticeGenerator.McqContent;
import com.rightpath.util.BusinessSchedule;

/**
 * The practice hub: subjects → topics (Basic → Intermediate → Advanced) → MCQs
 * and coding problems, with streaks and badges.
 *
 * <p>Business rules:</p>
 * <ul>
 *   <li><b>Plan.</b> Part of the Learn plan; every call checks it on the server.</li>
 *   <li><b>Questions are generated per candidate, on demand.</b> A topic's first
 *       set is written the first time the candidate opens it; "more practice"
 *       adds a harder set, up to {@value #MAX_BATCHES_PER_TOPIC} sets per
 *       topic. At most {@value #DAILY_QUESTION_LIMIT} new questions a day per
 *       candidate, which bounds AI cost and stops scripted abuse.</li>
 *   <li><b>MCQ: a right answer stands, a wrong one can be retaken.</b> The answer and explanation are
 *       revealed after answering. Correct = SOLVED, wrong = ATTEMPTED.</li>
 *   <li><b>Coding: Run vs Submit.</b> Run uses the samples (or the candidate's
 *       own input) and is never graded. Submit runs the samples and the hidden
 *       tests on the server with the stored expected outputs, never with
 *       anything the client sends. All tests passing = SOLVED (and stays
 *       solved). Hidden tests report pass/fail only.</li>
 *   <li><b>Solutions are earned.</b> The reference solution is shown once the
 *       problem is solved or after {@value #SOLUTION_UNLOCK_ATTEMPTS} failed
 *       submissions, so a weak student is never stuck but cannot skip the
 *       attempt.</li>
 *   <li><b>Streak.</b> A day with at least one solve counts (business time
 *       zone). Badges are recomputed from progress; see {@link PracticeProgress}.</li>
 * </ul>
 * AI and code execution run outside database transactions.
 */
@Service
public class PracticeService {

    private static final Logger log = LoggerFactory.getLogger(PracticeService.class);

    static final int MAX_BATCHES_PER_TOPIC = 4;
    static final int DAILY_QUESTION_LIMIT = 90;
    static final int SOLUTION_UNLOCK_ATTEMPTS = 3;

    private static final Map<String, String> STARTER_CODE = Map.of(
            "java", """
                    import java.util.*;

                    public class Main {
                        public static void main(String[] args) {
                            Scanner sc = new Scanner(System.in);
                            // Read the input, solve, and print the answer.
                        }
                    }
                    """,
            "python", """
                    import sys

                    def main():
                        data = sys.stdin.read().split()
                        # Solve and print the answer.

                    if __name__ == "__main__":
                        main()
                    """,
            "javascript", """
                    const input = require('fs').readFileSync(0, 'utf8').trim().split(/\\s+/);
                    // Solve and print the answer with console.log.
                    """,
            "cpp", """
                    #include <bits/stdc++.h>
                    using namespace std;

                    int main() {
                        // Read the input, solve, and print the answer.
                        return 0;
                    }
                    """,
            "c", """
                    #include <stdio.h>

                    int main() {
                        // Read the input, solve, and print the answer.
                        return 0;
                    }
                    """);

    private final PracticeItemRepository items;
    private final PracticeLessonRepository lessons;
    private final PracticeActivityRepository activity;
    private final PracticeGenerator generator;
    private final CodeExecutionEngine engine;
    private final LearningEntitlementService entitlements;
    private final SkillGapAnalyzer analyzer;
    private final LearningAi ai;
    private final BusinessSchedule schedule;
    private final TransactionTemplate tx;

    public PracticeService(PracticeItemRepository items, PracticeLessonRepository lessons,
            PracticeActivityRepository activity,
            PracticeGenerator generator, CodeExecutionEngine engine, LearningEntitlementService entitlements,
            SkillGapAnalyzer analyzer, LearningAi ai, BusinessSchedule schedule, TransactionTemplate tx) {
        this.items = items;
        this.lessons = lessons;
        this.activity = activity;
        this.generator = generator;
        this.engine = engine;
        this.entitlements = entitlements;
        this.analyzer = analyzer;
        this.ai = ai;
        this.schedule = schedule;
        this.tx = tx;
    }

    // ── Hub ───────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public HubView hub(String email) {
        entitlements.require(email, LearningTier.LEARN);
        List<PracticeItem> all = items.findByCandidateEmailIgnoreCase(email);
        StreakView streak = streak(email);
        List<BadgeView> badges = PracticeProgress.badges(all, streak.best());
        List<SkillGap> resultGaps = resultGaps(email);
        Set<String> recommended = subjectsFor(resultGaps);

        // Core skills for freshers first, then the rest; catalog order inside each group.
        List<SubjectCard> cards = PracticeCatalog.SUBJECTS.stream()
                .sorted(Comparator.comparing((Subject s) -> !s.essential()))
                .map(s -> {
                    List<PracticeItem> mine = all.stream().filter(i -> i.getSubjectKey().equals(s.key())).toList();
                    int solved = (int) mine.stream().filter(PracticeItem::isSolved).count();
                    Integer accuracy = accuracy(mine);
                    boolean weak = recommended.contains(s.key()) || isWeak(mine, WEAK_SUBJECT_MIN_ATTEMPTS);
                    int mastered = PracticeProgress.topicsMastered(mine);
                    return new SubjectCard(s.key(), s.title(), s.tagline(), s.why(), s.essential(), s.hasCoding(),
                            s.languages(), s.topics().size(), mine.size(), solved, percent(solved, mine.size()),
                            accuracy, weak, recommended.contains(s.key()), mastered, PracticeCatalog.track(s.key()));
                }).toList();

        return new HubView(stats(all), streak, badges, PracticeProgress.next(badges), upNext(all, recommended),
                focus(all, resultGaps, cards), cards);
    }

    // ── Where to improve most ─────────────────────────────────────────────

    /** Practice accuracy below this (with enough attempts) marks a subject or topic as weak. */
    static final int WEAK_ACCURACY = 60;
    static final int WEAK_SUBJECT_MIN_ATTEMPTS = 5;
    static final int WEAK_TOPIC_MIN_ATTEMPTS = 3;

    /**
     * The one thing to improve first, in this order of evidence:
     * <ol>
     *   <li>the weakest skill in the candidate's released results (highest
     *       priority, then lowest score);</li>
     *   <li>otherwise the practice subject with the lowest accuracy, naming its
     *       weakest topic;</li>
     *   <li>otherwise (a fresher with nothing yet) the first core skill not
     *       started, with why employers ask for it.</li>
     * </ol>
     * The message always says where it comes from, so it is never a guess.
     */
    FocusView focus(List<PracticeItem> all, List<SkillGap> gaps, List<SubjectCard> cards) {
        List<String> others = new ArrayList<>();
        List<SkillGap> scored = gaps.stream().filter(g -> g.currentScore() != null)
                .sorted(Comparator.comparingInt((SkillGap g) -> priorityRank(g.priority()))
                        .thenComparingInt(SkillGap::currentScore))
                .toList();
        cards.stream().filter(c -> c.weak() && c.accuracy() != null)
                .forEach(c -> others.add(c.title() + " (" + c.accuracy() + "% correct in practice)"));

        if (!scored.isEmpty()) {
            SkillGap g = scored.get(0);
            scored.stream().skip(1).limit(3).forEach(x -> others.add(0, x.skillName() + " (" + x.currentScore() + "%)"));
            Subject s = subjectFor(g.skillName());
            Topic t = s == null ? null : firstOpenTopic(s, all);
            return new FocusView("RESULTS", "Improve " + g.skillName() + " first",
                    "Your " + stageLabel(g.sourceStage()) + " result shows " + g.skillName() + " at "
                            + g.currentScore() + "% against the " + g.targetScore() + "% target. "
                            + (s == null ? "Work through the matching lessons in your roadmap."
                                    : "Practise " + s.title() + " below, starting with \"" + t.title() + "\"."),
                    s == null ? null : s.key(), s == null ? null : s.title(), t == null ? null : t.key(),
                    t == null ? null : t.title(), g.currentScore(), g.targetScore(), others.stream().limit(4).toList());
        }

        SubjectCard weakest = cards.stream().filter(c -> c.weak() && c.accuracy() != null)
                .min(Comparator.comparingInt(SubjectCard::accuracy)).orElse(null);
        if (weakest != null) {
            Subject s = PracticeCatalog.subject(weakest.key()).orElseThrow();
            Topic t = weakestTopic(s, all);
            others.removeIf(o -> o.startsWith(weakest.title() + " "));
            return new FocusView("PRACTICE", "Improve " + s.title() + " first",
                    "In practice you answer " + weakest.accuracy() + "% of " + s.title()
                            + " questions correctly. Revise \"" + t.title()
                            + "\" and retry it; aim for " + WEAK_ACCURACY + "% or more.",
                    s.key(), s.title(), t.key(), t.title(), weakest.accuracy(), WEAK_ACCURACY,
                    others.stream().limit(4).toList());
        }

        SubjectCard start = cards.stream().filter(c -> c.essential() && c.questions() == 0).findFirst()
                .orElse(cards.stream().filter(c -> c.questions() == 0).findFirst().orElse(null));
        if (start != null) {
            Subject s = PracticeCatalog.subject(start.key()).orElseThrow();
            Topic t = s.topics().get(0);
            return new FocusView("START", "Start with " + s.title(),
                    s.why() + " Begin with \"" + t.title() + "\".", s.key(), s.title(), t.key(), t.title(), null,
                    null, List.of());
        }
        return null;
    }

    private static int priorityRank(String priority) {
        return switch (priority == null ? "" : priority) {
            case "HIGH" -> 0;
            case "MEDIUM" -> 1;
            default -> 2;
        };
    }

    private static String stageLabel(String stage) {
        if (stage == null) {
            return "assessment";
        }
        return switch (stage.split("_")[0]) {
            case "L1" -> "L1 assessment";
            case "L2" -> "L2 technical interview";
            case "L3" -> "L3 interview";
            case "L4" -> "L4 interview";
            default -> "assessment";
        };
    }

    /** The first topic of the subject that is not mastered yet. */
    private static Topic firstOpenTopic(Subject s, List<PracticeItem> all) {
        for (Topic t : s.topics()) {
            List<PracticeItem> mine = all.stream()
                    .filter(i -> i.getSubjectKey().equals(s.key()) && i.getTopicKey().equals(t.key())).toList();
            if (!PracticeProgress.isMastered(mine)) {
                return t;
            }
        }
        return s.topics().get(0);
    }

    /** The attempted topic with the lowest accuracy; the first open topic when none is attempted. */
    private static Topic weakestTopic(Subject s, List<PracticeItem> all) {
        Topic worst = null;
        int worstAccuracy = 101;
        for (Topic t : s.topics()) {
            Integer a = accuracy(all.stream()
                    .filter(i -> i.getSubjectKey().equals(s.key()) && i.getTopicKey().equals(t.key())).toList());
            if (a != null && a < worstAccuracy) {
                worst = t;
                worstAccuracy = a;
            }
        }
        return worst != null ? worst : firstOpenTopic(s, all);
    }

    /** Solved / attempted, as a percentage; null when nothing has been attempted. */
    static Integer accuracy(List<PracticeItem> list) {
        long attempted = list.stream().filter(i -> i.getAttempts() > 0).count();
        if (attempted == 0) {
            return null;
        }
        long solved = list.stream().filter(i -> i.getAttempts() > 0 && i.isSolved()).count();
        return Math.round(solved * 100f / attempted);
    }

    static boolean isWeak(List<PracticeItem> list, int minAttempts) {
        long attempted = list.stream().filter(i -> i.getAttempts() > 0).count();
        Integer a = accuracy(list);
        return attempted >= minAttempts && a != null && a < WEAK_ACCURACY;
    }

    private PracticeStats stats(List<PracticeItem> all) {
        int solved = (int) all.stream().filter(PracticeItem::isSolved).count();
        int attempted = (int) all.stream().filter(i -> !PracticeItem.NOT_STARTED.equals(i.getStatus())).count();
        int mcq = (int) all.stream().filter(i -> i.isSolved() && PracticeItem.MCQ.equals(i.getKind())).count();
        return new PracticeStats(all.size(), solved, attempted, mcq, solved - mcq, percent(solved, all.size()),
                PracticeProgress.topicsMastered(all));
    }

    /**
     * The oldest open question in the candidate's latest subject; with none
     * open, the first unopened topic of a recommended (or the first) subject.
     */
    private UpNext upNext(List<PracticeItem> all, Set<String> recommended) {
        PracticeItem open = all.stream().filter(i -> !i.isSolved())
                .filter(i -> !PracticeItem.MCQ.equals(i.getKind()) || i.getSelectedIndex() == null)
                .min(Comparator.comparing(PracticeItem::getCreatedAt).thenComparing(PracticeItem::getPosition))
                .orElse(null);
        if (open != null) {
            Subject s = PracticeCatalog.subject(open.getSubjectKey()).orElse(null);
            Topic t = s == null ? null : s.topic(open.getTopicKey()).orElse(null);
            if (s != null && t != null) {
                return new UpNext(s.key(), s.title(), t.key(), t.title(), open.getItemKey(), open.getTitle(),
                        open.getKind());
            }
        }
        Set<String> opened = all.stream().map(i -> i.getSubjectKey() + "/" + i.getTopicKey())
                .collect(Collectors.toSet());
        List<Subject> order = new ArrayList<>(PracticeCatalog.SUBJECTS);
        order.sort(Comparator.comparing((Subject s) -> !recommended.contains(s.key()))
                .thenComparing(s -> !s.essential()));
        for (Subject s : order) {
            for (Topic t : s.topics()) {
                if (!opened.contains(s.key() + "/" + t.key())) {
                    return new UpNext(s.key(), s.title(), t.key(), t.title(), null, null, null);
                }
            }
        }
        return null;
    }

    /**
     * Skill gaps from the candidate's latest released results (withheld levels
     * are already excluded by the analyzer). Empty for a fresher with no results.
     */
    private List<SkillGap> resultGaps(String email) {
        String key = email.toLowerCase(java.util.Locale.ROOT);
        CachedGaps hit = gapCache.get(key);
        if (hit != null && hit.at().plus(GAP_CACHE_TTL).isAfter(java.time.Instant.now())) {
            return hit.gaps();
        }
        List<SkillGap> gaps = computeResultGaps(email);
        if (gapCache.size() > GAP_CACHE_MAX) {
            gapCache.clear(); // bounded memory; entries are cheap to rebuild
        }
        gapCache.put(key, new CachedGaps(gaps, java.time.Instant.now()));
        return gaps;
    }

    /**
     * The results analysis reads every result, interview and review of the candidate,
     * and the skill map asks for it on every open. Results change rarely (a release),
     * so it is kept per candidate for a few minutes instead of recomputed per click.
     */
    private static final java.time.Duration GAP_CACHE_TTL = java.time.Duration.ofMinutes(5);
    private static final int GAP_CACHE_MAX = 5_000;
    private final java.util.concurrent.ConcurrentHashMap<String, CachedGaps> gapCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    private record CachedGaps(List<SkillGap> gaps, java.time.Instant at) {
    }

    private List<SkillGap> computeResultGaps(String email) {
        try {
            List<LearningJob> jobs = analyzer.jobs(email);
            return jobs.isEmpty() ? List.of() : analyzer.analyze(email, jobs.get(0).jobPrefix()).gaps();
        } catch (RuntimeException e) {
            // Recommendations are a nicety; the skill map works without them.
            log.debug("Practice recommendations unavailable for a candidate: {}", e.getMessage());
            return List.of();
        }
    }

    /** Subjects linked to a weak or untested skill in the results. */
    private static Set<String> subjectsFor(List<SkillGap> gaps) {
        Set<String> out = new HashSet<>();
        for (SkillGap g : gaps) {
            Subject s = subjectFor(g.skillName());
            if (s != null) {
                out.add(s.key());
            }
        }
        return out;
    }

    /** The subject whose keywords match a skill name ("Core Java" → Java), or null. */
    static Subject subjectFor(String skillName) {
        String skill = skillName == null ? "" : skillName.toLowerCase(Locale.ROOT);
        // The longest matching keyword wins, so "JavaScript" maps to JavaScript, not Java.
        Subject best = null;
        int bestLength = 0;
        for (Subject s : PracticeCatalog.SUBJECTS) {
            for (String k : s.keywords()) {
                if (skill.contains(k) && k.length() > bestLength) {
                    best = s;
                    bestLength = k.length();
                }
            }
        }
        return best;
    }

    // ── Final test: coding part ───────────────────────────────────────────

    /**
     * Coding problems for a final test on this skill: the candidate's unsolved
     * ones first, then solved ones; writes the subject's first open chapter set
     * when they have none yet. Empty for a skill with no programming subject.
     * Each problem is verified (reference solution run on its tests) as in practice.
     */
    public List<ItemSummary> finalCoding(String email, String skillName, int count) {
        Subject s = subjectFor(skillName);
        if (s == null || !s.hasCoding() || count <= 0) {
            return List.of();
        }
        List<PracticeItem> coding = codingItems(email, s);
        if (coding.isEmpty()) {
            List<PracticeItem> all = items.findByCandidateEmailIgnoreCaseAndSubjectKeyOrderByTopicKeyAscPositionAsc(email,
                    s.key());
            openTopic(email, s.key(), firstOpenTopic(s, all).key(), false);
            coding = codingItems(email, s);
        }
        return coding.stream()
                .sorted(Comparator.comparing(PracticeItem::isSolved).thenComparing(PracticeItem::getTopicKey)
                        .thenComparingInt(PracticeItem::getPosition))
                .limit(count).map(PracticeService::summary).toList();
    }

    private List<PracticeItem> codingItems(String email, Subject s) {
        return items.findByCandidateEmailIgnoreCaseAndSubjectKeyOrderByTopicKeyAscPositionAsc(email, s.key()).stream()
                .filter(i -> PracticeItem.CODING.equals(i.getKind())).toList();
    }

    /** Current status of the candidate's own practice items; missing ids are left out. */
    @Transactional(readOnly = true)
    public Map<String, String> statuses(String email, List<String> itemIds) {
        Map<String, String> out = new HashMap<>();
        for (String id : itemIds) {
            items.findByItemKeyAndCandidateEmailIgnoreCase(id, email).ifPresent(i -> out.put(id, i.getStatus()));
        }
        return out;
    }

    /** The practice subject's title for a skill, or the skill itself. */
    public static String subjectTitle(String skillName) {
        Subject s = subjectFor(skillName);
        return s == null ? skillName : s.title();
    }

    // ── Roadmap → tutorial ────────────────────────────────────────────────

    /** At most this many chapters are suggested per skill, so the advice stays focused. */
    static final int MAX_CHAPTER_TIPS = 4;

    /**
     * For each weak skill in the candidate's interview roadmap: the tutorial that
     * teaches it and the chapters to cover most (see {@link #chapterTips}).
     */
    @Transactional(readOnly = true)
    public List<SkillLink> skillLinks(String email, SkillLinksRequest request) {
        entitlements.require(email, LearningTier.LEARN);
        List<PracticeItem> all = items.findByCandidateEmailIgnoreCase(email);
        List<SkillLink> out = new ArrayList<>();
        for (SkillTopics st : request.skills()) {
            Subject s = subjectFor(st.skillName());
            if (s == null) {
                continue; // no tutorial for this skill (e.g. communication)
            }
            List<PracticeItem> mine = all.stream().filter(i -> i.getSubjectKey().equals(s.key())).toList();
            List<ChapterTip> tips = chapterTips(s, st.topics() == null ? List.of() : st.topics(), mine);
            out.add(new SkillLink(st.skillName(), s.key(), s.title(), PracticeProgress.topicsMastered(mine),
                    s.topics().size(), tips, path(s, mine, tips)));
        }
        return out;
    }

    /**
     * The chapters to cover most, in priority order, without duplicates:
     * 1. INTERVIEW: chapters matching the roadmap's topics (what the interview showed
     *    missing), matched by shared words in the title and focus;
     * 2. PRACTICE: chapters where practice accuracy is low;
     * 3. NEXT: if fewer than two so far, the next chapters not yet mastered.
     */
    static List<ChapterTip> chapterTips(Subject s, List<String> roadmapTopics, List<PracticeItem> mine) {
        Map<String, List<PracticeItem>> byTopic = mine.stream().collect(Collectors.groupingBy(PracticeItem::getTopicKey));
        Map<String, ChapterTip> tips = new LinkedHashMap<>();

        for (String wanted : roadmapTopics) {
            Topic best = null;
            int bestScore = 0;
            Set<String> words = words(wanted, s);
            for (Topic t : s.topics()) {
                Set<String> have = words(t.title() + " " + t.focus(), s);
                int score = (int) words.stream().filter(have::contains).count();
                if (score > bestScore) {
                    best = t;
                    bestScore = score;
                }
            }
            if (best != null && !tips.containsKey(best.key())) {
                tips.put(best.key(), tip(best, byTopic, "INTERVIEW", "Your interview showed a gap in \"" + wanted.trim() + "\""));
            }
        }
        for (Topic t : s.topics()) {
            List<PracticeItem> list = byTopic.getOrDefault(t.key(), List.of());
            if (!tips.containsKey(t.key()) && isWeak(list, WEAK_TOPIC_MIN_ATTEMPTS)) {
                tips.put(t.key(), tip(t, byTopic, "PRACTICE", "Only " + accuracy(list) + "% correct in your practice"));
            }
        }
        for (Topic t : s.topics()) {
            if (tips.size() >= 2) {
                break;
            }
            if (!tips.containsKey(t.key()) && !mastered(byTopic.getOrDefault(t.key(), List.of()))) {
                tips.put(t.key(), tip(t, byTopic, "NEXT", "Next chapter to study"));
            }
        }
        return tips.values().stream().limit(MAX_CHAPTER_TIPS).toList();
    }

    /** Every chapter of the skill in study order (the catalog is Basic → Advanced), with the candidate's progress. */
    static List<ChapterRef> path(Subject s, List<PracticeItem> mine, List<ChapterTip> tips) {
        Map<String, List<PracticeItem>> byTopic = mine.stream().collect(Collectors.groupingBy(PracticeItem::getTopicKey));
        Set<String> suggested = tips.stream().map(ChapterTip::topicKey).collect(Collectors.toSet());
        return s.topics().stream().map(t -> {
            List<PracticeItem> list = byTopic.getOrDefault(t.key(), List.of());
            return new ChapterRef(t.key(), t.title(), t.level().name(), !list.isEmpty(), mastered(list), accuracy(list),
                    suggested.contains(t.key()));
        }).toList();
    }

    private static ChapterTip tip(Topic t, Map<String, List<PracticeItem>> byTopic, String source, String reason) {
        List<PracticeItem> list = byTopic.getOrDefault(t.key(), List.of());
        return new ChapterTip(t.key(), t.title(), t.level().name(), source, reason, accuracy(list), mastered(list));
    }

    private static boolean mastered(List<PracticeItem> list) {
        return PracticeProgress.isMastered(list);
    }

    /** Words that carry meaning for matching: lower-case, 3+ letters, plural "s" dropped, filler and the subject's own name removed. */
    private static Set<String> words(String text, Subject s) {
        Set<String> skip = new HashSet<>(STOP_WORDS);
        s.keywords().forEach(k -> skip.addAll(List.of(k.toLowerCase(Locale.ROOT).split("\\W+"))));
        skip.add(s.key());
        Set<String> out = new HashSet<>();
        for (String w : (text == null ? "" : text).toLowerCase(Locale.ROOT).split("[^a-z0-9+#]+")) {
            String stem = w.length() > 4 && w.endsWith("s") ? w.substring(0, w.length() - 1) : w;
            if (stem.length() >= 3 && !skip.contains(stem)) {
                out.add(stem);
            }
        }
        return out;
    }

    private static final Set<String> STOP_WORDS = Set.of("and", "the", "with", "for", "from", "into", "using", "use",
            "basic", "basics", "advanced", "intermediate", "introduction", "intro", "concept", "fundamental",
            "understanding", "how", "what", "your", "its", "their", "practice", "programming", "skill", "level");

    // ── Subject path ──────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public SubjectView subject(String email, String subjectKey) {
        entitlements.require(email, LearningTier.LEARN);
        Subject s = subjectOrThrow(subjectKey);
        List<PracticeItem> mine = items.findByCandidateEmailIgnoreCaseAndSubjectKeyOrderByTopicKeyAscPositionAsc(email,
                s.key());
        Map<String, List<PracticeItem>> byTopic = mine.stream()
                .collect(Collectors.groupingBy(PracticeItem::getTopicKey, LinkedHashMap::new, Collectors.toList()));
        List<TopicRow> rows = s.topics().stream().map(t -> topicRow(t, byTopic.getOrDefault(t.key(), List.of())))
                .toList();

        List<PracticeItem> mcqs = mine.stream().filter(i -> PracticeItem.MCQ.equals(i.getKind())).toList();
        List<PracticeItem> coding = mine.stream().filter(i -> PracticeItem.CODING.equals(i.getKind())).toList();
        return new SubjectView(s.key(), s.title(), s.tagline(), s.why(), s.hasCoding(), s.languages(),
                subjectsFor(resultGaps(email)).contains(s.key()),
                (int) mcqs.stream().filter(i -> i.getSelectedIndex() != null).count(), mcqs.size(),
                (int) coding.stream().filter(PracticeItem::isSolved).count(), coding.size(), accuracy(mine), rows);
    }

    private TopicRow topicRow(Topic t, List<PracticeItem> list) {
        List<PracticeItem> sorted = list.stream().sorted(Comparator.comparingInt(PracticeItem::getPosition)).toList();
        int solved = (int) sorted.stream().filter(PracticeItem::isSolved).count();
        int mcq = (int) sorted.stream().filter(i -> PracticeItem.MCQ.equals(i.getKind())).count();
        return new TopicRow(t.key(), t.title(), t.level().name(), t.focus(), mcq, sorted.size() - mcq, solved,
                sorted.size() - solved, PracticeProgress.isMastered(sorted), accuracy(sorted),
                isWeak(sorted, WEAK_TOPIC_MIN_ATTEMPTS), batches(sorted) < MAX_BATCHES_PER_TOPIC, sorted.stream().map(PracticeService::summary).toList());
    }

    /**
     * Opens a topic: returns its questions, writing the first set if there is
     * none yet. With {@code more}, writes the next (harder) set.
     */
    public TopicRow openTopic(String email, String subjectKey, String topicKey, boolean more) {
        entitlements.require(email, LearningTier.LEARN);
        Subject s = subjectOrThrow(subjectKey);
        Topic t = s.topic(topicKey).orElseThrow(() -> new ResourceNotFoundException("Practice topic not found"));

        List<PracticeItem> existing = topicItems(email, s, t);
        if (!existing.isEmpty() && !more) {
            return topicRow(t, existing);
        }
        int batch = batches(existing) + 1;
        if (batch > MAX_BATCHES_PER_TOPIC) {
            throw new IllegalArgumentException(
                    "You have every practice set for this topic. Move on to the next topic to keep growing.");
        }
        long today = items.countByCandidateEmailIgnoreCaseAndCreatedAtAfter(email, LocalDateTime.now().minusHours(24));
        if (today >= DAILY_QUESTION_LIMIT) {
            throw new LearningQuotaException("You have opened " + DAILY_QUESTION_LIMIT
                    + " new practice questions today. Finish the ones you have; new sets open within 24 hours.");
        }

        // AI and code execution: outside any transaction.
        List<Draft> drafts = generator.generate(s, t, batch,
                existing.stream().map(PracticeItem::getTitle).toList());

        List<PracticeItem> saved = tx.execute(status -> {
            List<PracticeItem> current = topicItems(email, s, t);
            // Another request wrote this set while we were generating: keep theirs.
            if (batches(current) >= batch) {
                return current;
            }
            int position = current.stream().mapToInt(PracticeItem::getPosition).max().orElse(0);
            LocalDateTime now = LocalDateTime.now();
            List<PracticeItem> fresh = new ArrayList<>();
            for (Draft d : drafts) {
                PracticeItem item = new PracticeItem();
                item.setItemKey(UUID.randomUUID().toString());
                item.setCandidateEmail(email.toLowerCase(Locale.ROOT));
                item.setSubjectKey(s.key());
                item.setTopicKey(t.key());
                item.setKind(d.kind());
                item.setPosition(++position);
                item.setTitle(d.title());
                item.setDifficulty(d.difficulty());
                item.setContentJson(ai.toJson(d.content()));
                item.setAnswerJson(ai.toJson(d.answer()));
                item.setCreatedAt(now);
                fresh.add(item);
            }
            items.saveAll(fresh);
            List<PracticeItem> all = new ArrayList<>(current);
            all.addAll(fresh);
            return all;
        });
        return topicRow(t, saved);
    }

    /** Sets are written together, so the distinct creation times count them. */
    private static int batches(List<PracticeItem> list) {
        return (int) list.stream().map(PracticeItem::getCreatedAt).distinct().count();
    }

    private List<PracticeItem> topicItems(String email, Subject s, Topic t) {
        return items.findByCandidateEmailIgnoreCaseAndSubjectKeyAndTopicKeyOrderByPositionAsc(email, s.key(), t.key());
    }

    // ── Tutorial chapter ──────────────────────────────────────────────────

    /**
     * The topic's chapter. Written by the AI the first time any candidate opens
     * it, then shared: every candidate reads the same chapter. Two first readers
     * at once may both write it; the unique key keeps one and the other is read back.
     */
    /** True when the chapter has already been written (used by the background writer). */
    public boolean hasLesson(Subject s, Topic t) {
        return lessons.findBySubjectKeyAndTopicKey(s.key(), t.key()).isPresent();
    }

    /**
     * The shared chapter for a topic, written on first need and stored for everyone.
     * Called by readers and by {@link PracticeLessonWarmer}; two writers racing on the
     * same topic keep the first stored copy.
     */
    public StoredLesson storedLesson(Subject s, Topic t) {
        return storedLesson(s, t, false);
    }

    /**
     * Loads the shared chapter for a topic, generating it when absent. When
     * {@code upgradeLegacy} is true (user-opened chapters), chapters stored before
     * {@link PracticeGenerator#CURRENT_LESSON_VERSION} are transparently upgraded
     * once to the deep, commented format (falling back safely to the existing copy
     * if the AI call fails). Background warming passes {@code false} to avoid
     * regenerating every cached chapter at once.
     */
    private StoredLesson storedLesson(Subject s, Topic t, boolean upgradeLegacy) {
        PracticeLesson existing = lessons.findBySubjectKeyAndTopicKey(s.key(), t.key()).orElse(null);
        StoredLesson stored = existing == null ? null : ai.fromJson(existing.getContentJson(), StoredLesson.class);
        boolean isLegacy = stored != null
                && (stored.version() == null || stored.version() < PracticeGenerator.CURRENT_LESSON_VERSION);
        if (stored != null && (!upgradeLegacy || !isLegacy)) {
            return stored;
        }
        // AI and example runs: outside any transaction.
        StoredLesson generated;
        try {
            generated = generator.lesson(s, t);
        } catch (Exception ex) {
            if (stored != null) {
                log.warn("Could not auto-upgrade practice chapter {}/{} to v{}; serving existing copy: {}",
                        s.key(), t.key(), PracticeGenerator.CURRENT_LESSON_VERSION, ex.getMessage());
                return stored;
            }
            throw ex;
        }
        if (existing != null) {
            existing.setContentJson(ai.toJson(generated));
            lessons.save(existing);
            return generated;
        }
        PracticeLesson row = new PracticeLesson();
        row.setSubjectKey(s.key());
        row.setTopicKey(t.key());
        row.setContentJson(ai.toJson(generated));
        row.setCreatedAt(LocalDateTime.now());
        try {
            lessons.save(row);
        } catch (DataIntegrityViolationException raced) {
            generated = lessons.findBySubjectKeyAndTopicKey(s.key(), t.key())
                    .map(l -> ai.fromJson(l.getContentJson(), StoredLesson.class)).orElse(generated);
        }
        return generated;
    }

    public LessonView lesson(String email, String subjectKey, String topicKey) {
        entitlements.require(email, LearningTier.LEARN);
        Subject s = subjectOrThrow(subjectKey);
        Topic t = s.topic(topicKey).orElseThrow(() -> new ResourceNotFoundException("Practice topic not found"));

        StoredLesson stored = storedLesson(s, t, true);

        int index = s.topics().indexOf(t);
        Topic previous = index > 0 ? s.topics().get(index - 1) : null;
        Topic next = index < s.topics().size() - 1 ? s.topics().get(index + 1) : null;
        return new LessonView(s.key(), s.title(), t.key(), t.title(), t.level().name(), s.hasCoding(),
                s.hasCoding() ? s.referenceLanguage() : null, stored.intro(), stored.sections(), stored.keyPoints(),
                stored.commonMistakes(), stored.interviewQuestions(), previous == null ? null : previous.key(),
                previous == null ? null : previous.title(), next == null ? null : next.key(),
                next == null ? null : next.title());
    }

    /** Engine languages a "Try it yourself" snippet may use. */
    private static final Set<String> PLAYGROUND_LANGUAGES = Set.of("java", "python", "javascript", "cpp", "c");

    /**
     * "Try it yourself": runs a snippet once with optional stdin on the same
     * sandboxed engine as assessments. Not graded and not stored.
     */
    public PlaygroundResult playground(String email, PlaygroundRequest request) {
        entitlements.require(email, LearningTier.LEARN);
        String lang = request.language().trim().toLowerCase(Locale.ROOT);
        if (!PLAYGROUND_LANGUAGES.contains(lang)) {
            throw new IllegalArgumentException("This example cannot be run here.");
        }
        ExecutionReport r = engine.execute(request.code(), lang,
                List.of(RunCase.freeRun(request.input() == null ? "" : request.input())));
        CaseOutcome o = r.outcomes().isEmpty() ? null : r.outcomes().get(0);
        String error = r.compileError() != null ? r.compileError().getMessage()
                : o != null && o.error() != null ? o.error().getMessage() : null;
        return new PlaygroundResult(r.status().name(), o == null ? "" : o.output(), error, r.totalMs());
    }

    // ── One question ──────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public ItemView item(String email, String itemId) {
        entitlements.require(email, LearningTier.LEARN);
        return view(own(email, itemId), email);
    }

    private ItemView view(PracticeItem item, String email) {
        Subject s = subjectOrThrow(item.getSubjectKey());
        Topic t = s.topic(item.getTopicKey()).orElse(null);
        List<PracticeItem> siblings = topicItems(email, s, t != null ? t : s.topics().get(0));
        int index = -1;
        for (int i = 0; i < siblings.size(); i++) {
            if (siblings.get(i).getItemKey().equals(item.getItemKey())) {
                index = i;
            }
        }
        String previous = index > 0 ? siblings.get(index - 1).getItemKey() : null;
        String next = index >= 0 && index < siblings.size() - 1 ? siblings.get(index + 1).getItemKey() : null;

        McqView mcq = null;
        CodingView coding = null;
        if (PracticeItem.MCQ.equals(item.getKind())) {
            McqContent c = ai.fromJson(item.getContentJson(), McqContent.class);
            boolean answered = item.getSelectedIndex() != null;
            McqAnswer a = answered ? ai.fromJson(item.getAnswerJson(), McqAnswer.class) : null;
            mcq = new McqView(c.prompt(), c.options(), item.getSelectedIndex(), a == null ? null : a.correctIndex(),
                    a == null ? null : a.explanation());
        } else {
            CodingContent c = ai.fromJson(item.getContentJson(), CodingContent.class);
            CodingAnswer a = ai.fromJson(item.getAnswerJson(), CodingAnswer.class);
            boolean unlocked = solutionUnlocked(item);
            Map<String, String> starters = new LinkedHashMap<>();
            s.languages().forEach(l -> starters.put(l, STARTER_CODE.getOrDefault(l, "")));
            List<SampleView> samples = c.samples().stream()
                    .map(x -> new SampleView(x.input(), x.output(), x.explanation())).toList();
            List<SampleView> testCases = new ArrayList<>(samples);
            a.tests().stream().map(x -> new SampleView(x.input(), x.output(), null)).forEach(testCases::add);
            coding = new CodingView(c.statement(), c.inputFormat(), c.outputFormat(), c.constraints(), samples,
                    testCases, c.hints(), a.tests().size(), s.languages(), starters, item.getLastLanguage(),
                    item.getLastCode(), unlocked, SOLUTION_UNLOCK_ATTEMPTS, unlocked ? a.solution() : null,
                    unlocked ? a.solutionLanguage() : null);
        }
        return new ItemView(item.getItemKey(), s.key(), s.title(), item.getTopicKey(), t == null ? "" : t.title(),
                t == null ? "" : t.level().name(), item.getKind(), item.getTitle(), item.getDifficulty(),
                item.getStatus(), item.getAttempts(), mcq, coding, previous, next);
    }

    private static boolean solutionUnlocked(PracticeItem item) {
        return item.isSolved() || item.getAttempts() >= SOLUTION_UNLOCK_ATTEMPTS;
    }

    // ── MCQ ───────────────────────────────────────────────────────────────

    /**
     * "Revise my mistakes": every MCQ the candidate answered wrong, newest chapter
     * order kept, with where it comes from. Their questions only.
     */
    @Transactional(readOnly = true)
    public List<MistakeView> mistakes(String email) {
        entitlements.require(email, LearningTier.LEARN);
        return items.findByCandidateEmailIgnoreCase(email).stream()
                .filter(i -> PracticeItem.MCQ.equals(i.getKind()) && PracticeItem.ATTEMPTED.equals(i.getStatus()))
                .sorted(Comparator.comparing(PracticeItem::getSubjectKey).thenComparing(PracticeItem::getTopicKey)
                        .thenComparingInt(PracticeItem::getPosition))
                .map(i -> {
                    Subject s = PracticeCatalog.subject(i.getSubjectKey()).orElse(null);
                    String topicTitle = s == null ? i.getTopicKey()
                            : s.topic(i.getTopicKey()).map(Topic::title).orElse(i.getTopicKey());
                    return new MistakeView(i.getItemKey(), i.getTitle(), i.getSubjectKey(),
                            s == null ? i.getSubjectKey() : s.title(), i.getTopicKey(), topicTitle);
                })
                .toList();
    }

    // ── Admin: a candidate's record (the controller checks the permission) ─

    /** Every practice question the candidate has answered or tried, by subject and chapter. */
    @Transactional(readOnly = true)
    public List<PracticeRecordRow> recordForAdmin(String email) {
        return items.findByCandidateEmailIgnoreCase(email).stream()
                .filter(i -> !PracticeItem.NOT_STARTED.equals(i.getStatus()) || i.getLastCode() != null)
                .sorted(Comparator.comparing(PracticeItem::getSubjectKey).thenComparing(PracticeItem::getTopicKey)
                        .thenComparingInt(PracticeItem::getPosition))
                .map(i -> {
                    Subject s = PracticeCatalog.subject(i.getSubjectKey()).orElse(null);
                    String topicTitle = s == null ? i.getTopicKey()
                            : s.topic(i.getTopicKey()).map(Topic::title).orElse(i.getTopicKey());
                    return new PracticeRecordRow(i.getItemKey(), i.getSubjectKey(),
                            s == null ? i.getSubjectKey() : s.title(), topicTitle, i.getKind(), i.getTitle(),
                            i.getDifficulty(), i.getStatus(), i.getAttempts(), i.getSolvedAt());
                })
                .toList();
    }

    /** One question as the candidate left it: the option they chose, or the code they wrote. */
    @Transactional(readOnly = true)
    public ItemView itemForAdmin(String email, String itemId) {
        return view(own(email, itemId), email);
    }

    public McqAnswerResult answerMcq(String email, String itemId, int selectedIndex) {
        entitlements.require(email, LearningTier.LEARN);
        return tx.execute(status -> {
            PracticeItem item = own(email, itemId);
            if (!PracticeItem.MCQ.equals(item.getKind())) {
                throw new IllegalArgumentException("This question is not a multiple-choice question.");
            }
            McqContent c = ai.fromJson(item.getContentJson(), McqContent.class);
            McqAnswer a = ai.fromJson(item.getAnswerJson(), McqAnswer.class);
            if (selectedIndex < 0 || selectedIndex >= c.options().size()) {
                throw new IllegalArgumentException("Choose one of the options.");
            }
            if (item.isSolved()) {
                // A right answer stands; a wrong one can be taken again.
                return new McqAnswerResult(item.getSelectedIndex() == a.correctIndex(), a.correctIndex(),
                        a.explanation(), summary(item), List.of());
            }
            List<BadgeView> before = badges(email);
            boolean correct = selectedIndex == a.correctIndex();
            item.setSelectedIndex(selectedIndex);
            item.setAttempts(item.getAttempts() + 1);
            item.setStatus(correct ? PracticeItem.SOLVED : PracticeItem.ATTEMPTED);
            if (correct) {
                item.setSolvedAt(LocalDateTime.now());
            }
            items.save(item);
            record(email, correct);
            return new McqAnswerResult(correct, a.correctIndex(), a.explanation(), summary(item),
                    PracticeProgress.newlyEarned(before, badges(email)));
        });
    }

    // ── Coding ────────────────────────────────────────────────────────────

    /** Run on the samples, or on the candidate's own input. Not graded and not counted. */
    public CodeRunResult run(String email, String itemId, CodeRunRequest request) {
        entitlements.require(email, LearningTier.LEARN);
        PracticeItem item = tx.execute(s -> own(email, itemId));
        Subject subject = codingSubject(item, request.language());
        CodingContent c = ai.fromJson(item.getContentJson(), CodingContent.class);

        boolean custom = request.customInput() != null && !request.customInput().isBlank();
        List<RunCase> cases = custom
                ? List.of(RunCase.freeRun(request.customInput()))
                : c.samples().stream().map(x -> new RunCase(x.input(), x.output())).toList();
        ExecutionReport report = engine.execute(request.code(), request.language(), cases);
        saveDraft(email, itemId, request.language(), request.code());
        log.debug("Practice run on {} ({})", subject.key(), report.status());
        return result(false, report, 0, false, null, List.of(), null);
    }

    /** Graded: samples plus hidden tests, with the stored expected outputs. */
    public CodeRunResult submit(String email, String itemId, CodeSubmitRequest request) {
        entitlements.require(email, LearningTier.LEARN);
        PracticeItem snapshot = tx.execute(s -> own(email, itemId));
        codingSubject(snapshot, request.language());
        CodingContent c = ai.fromJson(snapshot.getContentJson(), CodingContent.class);
        CodingAnswer a = ai.fromJson(snapshot.getAnswerJson(), CodingAnswer.class);

        List<RunCase> cases = new ArrayList<>();
        c.samples().forEach(x -> cases.add(new RunCase(x.input(), x.output())));
        for (HiddenTest h : a.tests()) {
            cases.add(new RunCase(h.input(), h.output()));
        }
        ExecutionReport report = engine.execute(request.code(), request.language(), cases);
        boolean allPassed = report.compileError() == null && report.passedCount() == cases.size();

        record Saved(PracticeItem item, List<BadgeView> newBadges) {
        }
        Saved saved = tx.execute(status -> {
            PracticeItem item = own(email, itemId);
            List<BadgeView> before = badges(email);
            boolean newlySolved = allPassed && !item.isSolved();
            item.setAttempts(item.getAttempts() + 1);
            item.setLastLanguage(request.language());
            item.setLastCode(request.code());
            item.setBestPassed(Math.max(item.getBestPassed() == null ? 0 : item.getBestPassed(),
                    (int) report.passedCount()));
            if (newlySolved) {
                item.setStatus(PracticeItem.SOLVED);
                item.setSolvedAt(LocalDateTime.now());
            } else if (!item.isSolved()) {
                item.setStatus(PracticeItem.ATTEMPTED);
            }
            items.save(item);
            if (!item.isSolved() || newlySolved) {
                record(email, newlySolved);
            }
            return new Saved(item, newlySolved ? PracticeProgress.newlyEarned(before, badges(email)) : List.of());
        });
        String solution = solutionUnlocked(saved.item()) ? a.solution() : null;
        return result(true, report, c.samples().size(), allPassed, summary(saved.item()), saved.newBadges(),
                solution);
    }

    private void saveDraft(String email, String itemId, String language, String code) {
        tx.executeWithoutResult(s -> {
            PracticeItem item = own(email, itemId);
            item.setLastLanguage(language);
            item.setLastCode(code);
            items.save(item);
        });
    }

    private Subject codingSubject(PracticeItem item, String language) {
        if (!PracticeItem.CODING.equals(item.getKind())) {
            throw new IllegalArgumentException("This question is not a coding problem.");
        }
        Subject s = subjectOrThrow(item.getSubjectKey());
        if (!s.hasCoding()) {
            throw new IllegalArgumentException("This subject is practised with MCQs only.");
        }
        String lang = language == null ? "" : language.trim().toLowerCase(Locale.ROOT);
        if (!s.languages().contains(lang)) {
            throw new IllegalArgumentException("Use " + s.languages().stream().map(PracticeGenerator::languageName)
                    .collect(Collectors.joining(", ")) + " for this problem.");
        }
        return s;
    }

    /**
     * Shapes the engine report. The first {@code visibleCases} are samples and
     * are shown in full; the rest are hidden tests and report pass/fail only.
     */
    static CodeRunResult result(boolean submission, ExecutionReport report, int visibleCases, boolean solved,
            ItemSummary item, List<BadgeView> newBadges, String solution) {
        List<CaseResult> cases = new ArrayList<>();
        List<CaseOutcome> outcomes = report.outcomes();
        for (int i = 0; i < outcomes.size(); i++) {
            CaseOutcome o = outcomes.get(i);
            boolean hidden = submission && i >= visibleCases;
            CodeErrorInfo err = o.error();
            cases.add(new CaseResult(i + 1, hidden, hidden ? null : o.testCase().input(),
                    hidden ? null : o.testCase().expectedOutput(), hidden ? null : o.output(), o.status().name(),
                    o.passed(), err == null || hidden ? null : err.getMessage(),
                    err == null || hidden ? null : err.getHint(), o.durationMs()));
        }
        String compileError = report.compileError() == null ? null : report.compileError().getMessage();
        return new CodeRunResult(submission, report.status().name(), compileError, (int) report.passedCount(),
                outcomes.size(), cases, solved, item, newBadges, solution);
    }

    // ── Progress ──────────────────────────────────────────────────────────

    private StreakView streak(String email) {
        List<LocalDate> days = activity.findByCandidateEmailIgnoreCaseOrderByActivityDateAsc(email).stream()
                .filter(a -> a.getSolvedCount() > 0).map(PracticeActivity::getActivityDate).toList();
        return PracticeProgress.streak(days, today());
    }

    private List<BadgeView> badges(String email) {
        return PracticeProgress.badges(items.findByCandidateEmailIgnoreCase(email), streak(email).best());
    }

    /** Counts today's attempt, and the solve that keeps the streak alive. */
    private void record(String email, boolean solved) {
        LocalDate day = today();
        PracticeActivity row = activity.findByCandidateEmailIgnoreCaseAndActivityDate(email, day).orElseGet(() -> {
            PracticeActivity a = new PracticeActivity();
            a.setCandidateEmail(email.toLowerCase(Locale.ROOT));
            a.setActivityDate(day);
            return a;
        });
        row.setAttemptedCount(row.getAttemptedCount() + 1);
        if (solved) {
            row.setSolvedCount(row.getSolvedCount() + 1);
        }
        activity.save(row);
    }

    private LocalDate today() {
        return LocalDate.now(schedule.zone());
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private PracticeItem own(String email, String itemId) {
        return items.findByItemKeyAndCandidateEmailIgnoreCase(itemId, email)
                .orElseThrow(() -> new ResourceNotFoundException("Practice question not found"));
    }

    private static Subject subjectOrThrow(String key) {
        return PracticeCatalog.subject(key).orElseThrow(() -> new ResourceNotFoundException("Subject not found"));
    }

    static ItemSummary summary(PracticeItem i) {
        return new ItemSummary(i.getItemKey(), i.getKind(), i.getTitle(), i.getDifficulty(), i.getStatus(),
                i.getPosition());
    }

    private static int percent(int part, int whole) {
        return whole == 0 ? 0 : Math.round(part * 100f / whole);
    }
}
