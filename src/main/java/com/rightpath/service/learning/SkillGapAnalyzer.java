package com.rightpath.service.learning;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rightpath.dto.learning.LearningDtos.EvidenceSource;
import com.rightpath.dto.learning.LearningDtos.SkillRoundScore;
import com.rightpath.dto.learning.LearningDtos.JobOption;
import com.rightpath.dto.learning.LearningDtos.LearningJob;
import com.rightpath.dto.learning.LearningDtos.LearningJobCatalogItem;
import com.rightpath.dto.learning.LearningDtos.SkillGap;
import com.rightpath.dto.learning.LearningDtos.SkillGapReport;
import com.rightpath.dto.learning.LearningDtos.SkillStrength;
import com.rightpath.dto.voice.VoiceEvaluationResult;
import com.rightpath.entity.CandidateInterviewSchedule;
import com.rightpath.entity.JobPost;
import com.rightpath.entity.Result;
import com.rightpath.entity.VoiceConversationEntry;
import com.rightpath.enums.AttemptStatus;
import com.rightpath.enums.ConversationRole;
import com.rightpath.enums.InterviewRound;
import com.rightpath.enums.ResultLevel;
import com.rightpath.repository.CandidateInterviewScheduleRepository;
import com.rightpath.repository.JobPostRepository;
import com.rightpath.repository.ResultRepository;
import com.rightpath.repository.VoiceConversationEntryRepository;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.service.InterviewReviewService;

/**
 * Turns a candidate's own results into a prioritised list of skill gaps, each
 * carrying the evidence it came from.
 *
 * <p>Nothing here invents a skill. Every gap is either a skill the interview
 * evaluation scored (its {@code skillScores}, traced to question numbers and the
 * answer notes for those questions), a skill the job required that the
 * interview never got to (kept as NOT_ASSESSED, never shown as a low score), an
 * item the evaluator's improvement plan named from the answers, or an L1
 * assessment the candidate sat. The model is not asked; this is arithmetic over
 * what was already recorded.</p>
 *
 * <p><b>Only released results count.</b> A level the administrator has not
 * released to the candidate (see {@link LearningEntitlementService#visibleLevels})
 * contributes nothing: no score, no gap, no strength, no evidence line. So the
 * plan, the tests and the chatbot, which all start from this report, cannot
 * leak a withheld result either.</p>
 *
 * <p>Interview skill scores are 0-10 and are reported here as 0-100. A skill is
 * a gap below 70, the same line the evaluation uses for a correct answer.</p>
 */
@Service
public class SkillGapAnalyzer {

    /** What a candidate reads for a job skill that no interview has scored yet. */
    static final String TO_IMPROVE = "The role needs this skill. Learn it now, so you are ready when an interview asks about it.";

    /** Roadmaps saved before the wording changed still hold these sentences. */
    private static final Pattern OLD_UNTESTED_WORDING = Pattern.compile(
            "No question in the .{1,60}? interview tested this, so there is no score for it — it is a gap in coverage, not a low mark\\."
                    + "|Not yet assessed in a released interview — learn the fundamentals and pass the topic test to become job-ready\\.");

    /** Saved evidence in today's wording. Anything else is returned untouched. */
    static String currentWording(String evidence) {
        return evidence == null ? null : OLD_UNTESTED_WORDING.matcher(evidence).replaceAll(TO_IMPROVE);
    }

    private static final Logger log = LoggerFactory.getLogger(SkillGapAnalyzer.class);

    static final int TARGET_SCORE = 70;
    static final String SKIPPED_CONTENT = "[NO RESPONSE - SKIPPED]";
    static final String DISCLAIMER = "Built only from your own interview and assessment results. "
            + "Closing these gaps improves your readiness; it does not guarantee a hiring decision.";

    private final CandidateInterviewScheduleRepository scheduleRepository;
    private final ResultRepository resultRepository;
    private final JobPostRepository jobPostRepository;
    private final VoiceConversationEntryRepository conversationRepository;
    private final InterviewReviewService reviewService;
    private final LearningPlanRepository planRepository;
    private final LearningAi ai;
    private final LearningEntitlementService entitlements;

    public SkillGapAnalyzer(CandidateInterviewScheduleRepository scheduleRepository,
            ResultRepository resultRepository, JobPostRepository jobPostRepository,
            VoiceConversationEntryRepository conversationRepository, InterviewReviewService reviewService,
            LearningPlanRepository planRepository, LearningAi ai,
            LearningEntitlementService entitlements) {
        this.scheduleRepository = scheduleRepository;
        this.resultRepository = resultRepository;
        this.jobPostRepository = jobPostRepository;
        this.conversationRepository = conversationRepository;
        this.reviewService = reviewService;
        this.planRepository = planRepository;
        this.ai = ai;
        this.entitlements = entitlements;
    }

    /** The jobs this candidate has released results for, newest evidence first. */
    @Transactional(readOnly = true)
    public List<LearningJob> jobs(String email) {
        Map<String, Set<ResultLevel>> visible = new HashMap<>();
        Map<String, LocalDateTime> latest = new LinkedHashMap<>();
        for (CandidateInterviewSchedule s : evaluatedInterviews(email)) {
            if (visible.computeIfAbsent(s.getJobPrefix(), p -> entitlements.visibleLevels(email, p))
                    .contains(ResultLevel.of(s.getRound()))) {
                latest.merge(s.getJobPrefix(), nvl(s.getEndedAt()), (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        for (Result r : resultRepository.findByCandidateEmail(email)) {
            if (r.getJobPrefix() != null && r.getPercentage() != null
                    && visible.computeIfAbsent(r.getJobPrefix(), p -> entitlements.visibleLevels(email, p))
                            .contains(ResultLevel.L1)) {
                latest.merge(r.getJobPrefix(), nvl(r.getSubmittedAt()), (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        List<LearningJob> jobs = new ArrayList<>();
        latest.forEach((prefix, asOf) -> {
            var plan = planRepository.findByCandidateEmailIgnoreCaseAndJobPrefix(email, prefix);
            boolean outdated = plan.map(p -> p.getEvidenceAsOf() == null || asOf.isAfter(p.getEvidenceAsOf()))
                    .orElse(false);
            jobs.add(new LearningJob(prefix, jobTitle(prefix), asOf, plan.isPresent(), outdated));
        });
        jobs.sort(Comparator.comparing(LearningJob::evidenceAsOf).reversed());
        return jobs;
    }

    /**
     * Lists every active job created by an administrator so the candidate can
     * pick any Job ID in the roadmap dropdown. Never exposes interview scores,
     * transcript text, or unreleased evaluation details — only the job title,
     * admin-entered {@code keySkills}, and boolean status flags.
     */
    @Transactional(readOnly = true)
    public List<LearningJobCatalogItem> allAdminJobs(String email) {
        Set<String> attempted = new LinkedHashSet<>();
        Map<String, Set<ResultLevel>> visible = new HashMap<>();
        Set<String> released = new LinkedHashSet<>();

        for (CandidateInterviewSchedule s : evaluatedInterviews(email)) {
            if (s.getJobPrefix() == null || s.getJobPrefix().isBlank()) {
                continue;
            }
            attempted.add(s.getJobPrefix());
            if (visible.computeIfAbsent(s.getJobPrefix(), p -> entitlements.visibleLevels(email, p))
                    .contains(ResultLevel.of(s.getRound()))) {
                released.add(s.getJobPrefix());
            }
        }
        for (Result r : resultRepository.findByCandidateEmail(email)) {
            if (r.getJobPrefix() == null || r.getJobPrefix().isBlank() || r.getPercentage() == null) {
                continue;
            }
            attempted.add(r.getJobPrefix());
            if (visible.computeIfAbsent(r.getJobPrefix(), p -> entitlements.visibleLevels(email, p))
                    .contains(ResultLevel.L1)) {
                released.add(r.getJobPrefix());
            }
        }

        Set<String> withPlan = new LinkedHashSet<>();
        planRepository.findByCandidateEmailIgnoreCaseOrderByGeneratedAtDesc(email)
                .forEach(p -> withPlan.add(p.getJobPrefix()));

        return jobPostRepository.findAll().stream()
                .filter(jp -> jp.getDeletedAt() == null && jp.getJobPrefix() != null && !jp.getJobPrefix().isBlank())
                .sorted(Comparator
                        .comparing((JobPost jp) -> !released.contains(jp.getJobPrefix()))
                        .thenComparing(jp -> !attempted.contains(jp.getJobPrefix()))
                        .thenComparing(jp -> !withPlan.contains(jp.getJobPrefix()))
                        .thenComparing(jp -> jp.getId() == null ? 0L : jp.getId(), Comparator.reverseOrder()))
                .map(jp -> new LearningJobCatalogItem(
                        jp.getJobPrefix(),
                        jp.getJobTitle() != null && !jp.getJobTitle().isBlank() ? jp.getJobTitle() : jp.getJobPrefix(),
                        parseKeySkills(jp.getKeySkills()),
                        attempted.contains(jp.getJobPrefix()),
                        released.contains(jp.getJobPrefix()),
                        withPlan.contains(jp.getJobPrefix())))
                .toList();
    }

    /**
     * Every job the candidate has any scored result for, released or not. For
     * staff only (the Manage Access drawer lists them to set per-job visibility).
     */
    @Transactional(readOnly = true)
    public List<JobOption> allJobs(String email) {
        Set<String> prefixes = new LinkedHashSet<>();
        evaluatedInterviews(email).forEach(s -> prefixes.add(s.getJobPrefix()));
        resultRepository.findByCandidateEmail(email).stream()
                .filter(r -> r.getJobPrefix() != null && r.getPercentage() != null)
                .forEach(r -> prefixes.add(r.getJobPrefix()));
        return prefixes.stream().filter(p -> p != null).map(p -> new JobOption(p, jobTitle(p))).toList();
    }

    /** The gap report for one job, from the results released to the candidate. */
    @Transactional(readOnly = true)
    public SkillGapReport analyze(String email, String jobPrefix) {
        return analyze(email, jobPrefix, entitlements.visibleLevels(email, jobPrefix));
    }

    /**
     * The gap report built only from the given levels. Used directly by the
     * administrator's "preview as candidate", with the drawer's unsaved settings.
     * Empty lists, not an error, when nothing visible has been evaluated.
     */
    @Transactional(readOnly = true)
    public SkillGapReport analyze(String email, String jobPrefix, Set<ResultLevel> visible) {
        Map<String, GapBuilder> gaps = new LinkedHashMap<>();
        Map<String, SkillStrength> strengths = new LinkedHashMap<>();
        List<EvidenceSource> sources = new ArrayList<>();
        // Every assessed (skill, round, score). Unlike gaps, nothing here is superseded:
        // the roadmap needs each round's own reading to show a trend.
        List<SkillRoundScore> roundScores = new ArrayList<>();
        LocalDateTime asOf = null;

        // Newest first, so the latest evidence on a skill is the one that stands. Withheld levels are skipped
        // entirely, before any of their data is read.
        List<CandidateInterviewSchedule> interviews = evaluatedInterviews(email).stream()
                .filter(s -> jobPrefix.equals(s.getJobPrefix()))
                .filter(s -> visible.contains(ResultLevel.of(s.getRound())))
                .toList();
        for (CandidateInterviewSchedule schedule : interviews) {
            VoiceEvaluationResult eval = ai.fromJson(schedule.getEvaluationJson(), VoiceEvaluationResult.class);
            if (eval == null) {
                continue;
            }
            String stage = InterviewRound.orDefault(schedule.getRound()).name();
            List<VoiceConversationEntry> transcript = loadTranscript(schedule.getId());
            List<String> unanswered = unansweredTopics(transcript);
            boolean reviewed = reviewService.find(schedule.getId()).isPresent();
            sources.add(new EvidenceSource(stage, InterviewRound.orDefault(schedule.getRound()).getDisplayName()
                    + " interview", schedule.getEndedAt(), (int) Math.round(eval.getOverallScore() * 10),
                    unanswered.size(), unanswered, schedule.isNeedsHumanReview(), reviewed));
            asOf = max(asOf, schedule.getEndedAt());
            collectFromInterview(eval, stage, unanswered, gaps, strengths, roundScores);
            collectFromTranscript(transcript, stage, gaps, strengths, roundScores);
        }

        List<Result> l1Results = visible.contains(ResultLevel.L1)
                ? resultRepository.findByCandidateEmailAndJobPrefix(email, jobPrefix)
                : List.of();
        for (Result result : l1Results) {
            if (result.getPercentage() == null || result.getAssessmentType() == null) {
                continue;
            }
            int pct = (int) Math.round(result.getPercentage());
            String stage = "L1_" + result.getAssessmentType().name();
            String skill = switch (result.getAssessmentType()) {
                case APTITUDE -> "Aptitude and reasoning";
                case CODING -> "Coding and problem solving";
                case CODING_EXPERT -> "Advanced DSA coding";
            };
            String typeLabel = switch (result.getAssessmentType()) {
                case APTITUDE -> "aptitude";
                case CODING -> "coding";
                case CODING_EXPERT -> "expert DSA coding";
            };
            sources.add(new EvidenceSource(stage, "L1 " + typeLabel
                    + " assessment", result.getSubmittedAt(), pct, 0, List.of(), false, false));
            asOf = max(asOf, result.getSubmittedAt());
            roundScores.add(new SkillRoundScore(skill, stage, pct));
            String evidence = "Scored " + pct + "% in the L1 " + typeLabel
                    + " assessment.";
            if (pct >= TARGET_SCORE) {
                strengths.putIfAbsent(key(skill), new SkillStrength(skill, pct, stage, evidence));
            } else if (!gaps.containsKey(key(skill))) {
                GapBuilder g = new GapBuilder(skill, stage);
                g.score = pct;
                g.evidence.add(evidence);
                gaps.put(key(skill), g);
            }
        }

        List<String> requiredSkills = jobKeySkills(jobPrefix);
        if (!requiredSkills.isEmpty()) {
            alignWithJobKeySkills(requiredSkills, gaps, strengths, roundScores);
        }

        List<SkillGap> gapList = gaps.values().stream().map(GapBuilder::build)
                .sorted(Comparator.comparingInt((SkillGap g) -> priorityRank(g.priority()))
                        .thenComparingInt(g -> statusRank(g.status()))
                        .thenComparing(g -> g.currentScore() == null ? 999 : g.currentScore()))
                .toList();
        List<SkillStrength> strengthList = strengths.values().stream()
                .filter(s -> !gaps.containsKey(key(s.skillName())))
                .sorted(Comparator.comparingInt(SkillStrength::score).reversed())
                .toList();
        return new SkillGapReport(jobPrefix, jobTitle(jobPrefix), asOf, gapList, strengthList, sources,
                visible.stream().sorted().map(Enum::name).toList(), List.copyOf(roundScores), DISCLAIMER,
                requiredSkills);
    }

    /**
     * Reads strictly the admin-entered Skills field ({@link JobPost#getKeySkills()})
     * for a job prefix — never parses or infers skills from {@code jobDescription}.
     */
    public List<String> jobKeySkills(String jobPrefix) {
        if (jobPrefix == null || jobPrefix.isBlank()) {
            return List.of();
        }
        String raw = jobPostRepository.findByJobPrefix(jobPrefix).map(JobPost::getKeySkills).orElse(null);
        return parseKeySkills(raw);
    }

    private List<String> parseKeySkills(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        Map<String, String> unique = new LinkedHashMap<>();
        for (String part : raw.split("[,;\r\n]+")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String k = key(trimmed);
            if (!k.isEmpty()) {
                unique.putIfAbsent(k, trimmed);
            }
        }
        return List.copyOf(unique.values());
    }

    /**
     * Anchors the gap report strictly to the admin-entered {@code JobPost.keySkills}:
     * - Drops extra skills not listed in the job post (e.g. inferred from description).
     * - Matches evaluated skills to the admin's canonical skill label (normalized).
     * - Ensures EVERY listed job skill appears (as NOT_ASSESSED if not yet scored).
     */
    private void alignWithJobKeySkills(List<String> requiredSkills, Map<String, GapBuilder> gaps,
            Map<String, SkillStrength> strengths, List<SkillRoundScore> roundScores) {
        Map<String, String> allowed = new LinkedHashMap<>();
        for (String s : requiredSkills) {
            allowed.put(key(s), s);
        }

        Map<String, GapBuilder> filteredGaps = new LinkedHashMap<>();
        Map<String, SkillStrength> filteredStrengths = new LinkedHashMap<>();

        for (Map.Entry<String, String> entry : allowed.entrySet()) {
            String rk = entry.getKey();
            String canonicalName = entry.getValue();

            // Match exact normalized key first, then safe containment match (e.g. "react" <-> "reactjs").
            String matchedGapKey = findMatchingKey(gaps.keySet(), rk);
            String matchedStrengthKey = findMatchingKey(strengths.keySet(), rk);

            if (matchedStrengthKey != null && (matchedGapKey == null
                    || "NOT_ASSESSED".equals(gaps.get(matchedGapKey).status))) {
                SkillStrength s = strengths.get(matchedStrengthKey);
                filteredStrengths.put(rk, new SkillStrength(canonicalName, s.score(), s.sourceStage(), s.evidence()));
            } else if (matchedGapKey != null) {
                GapBuilder existing = gaps.get(matchedGapKey);
                GapBuilder aligned = new GapBuilder(canonicalName, existing.stage);
                aligned.score = existing.score;
                aligned.status = existing.status;
                aligned.priority = existing.priority;
                aligned.action = existing.action;
                aligned.evidence.addAll(existing.evidence);
                aligned.questions.addAll(existing.questions);
                filteredGaps.put(rk, aligned);
            } else {
                // Admin-entered job skill not assessed yet: MUST still appear on the roadmap!
                GapBuilder g = new GapBuilder(canonicalName, "JOB_REQUIRED");
                g.status = "NOT_ASSESSED";
                g.priority = "MEDIUM";
                g.evidence.add("Required skill listed on this job posting. Learn the fundamentals and pass the topic test to become job-ready.");
                filteredGaps.put(rk, g);
            }
        }

        // Canonicalize roundScores to admin skill names too so the skill-by-skill table stays aligned.
        List<SkillRoundScore> alignedRoundScores = new ArrayList<>();
        for (SkillRoundScore rs : roundScores) {
            String rk = findMatchingKey(allowed.keySet(), key(rs.skillName()));
            if (rk != null) {
                alignedRoundScores.add(new SkillRoundScore(allowed.get(rk), rs.stage(), rs.score()));
            }
        }

        gaps.clear();
        gaps.putAll(filteredGaps);
        strengths.clear();
        strengths.putAll(filteredStrengths);
        roundScores.clear();
        roundScores.addAll(alignedRoundScores);
    }

    private static String findMatchingKey(Set<String> candidates, String target) {
        if (target == null || target.isEmpty()) {
            return null;
        }
        if (candidates.contains(target)) {
            return target;
        }
        // Safe explicit synonym pairs so "git" never collides with "github" and "java" never collides with "javascript".
        Map<String, List<String>> aliases = Map.ofEntries(
                Map.entry("reactjs", List.of("react")),
                Map.entry("react", List.of("reactjs")),
                Map.entry("nodejs", List.of("node")),
                Map.entry("node", List.of("nodejs")),
                Map.entry("springboot", List.of("spring", "springbootframework")),
                Map.entry("spring", List.of("springboot")),
                Map.entry("mysql", List.of("sql", "mysqldb")),
                Map.entry("postgresql", List.of("postgres", "sql")),
                Map.entry("postgres", List.of("postgresql", "sql")),
                Map.entry("javascript", List.of("js", "es6")),
                Map.entry("typescript", List.of("ts")));
        List<String> list = aliases.getOrDefault(target, List.of());
        for (String alt : list) {
            if (candidates.contains(alt)) {
                return alt;
            }
        }
        return null;
    }

    private void collectFromInterview(VoiceEvaluationResult eval, String stage, List<String> unanswered,
            Map<String, GapBuilder> gaps, Map<String, SkillStrength> strengths,
            List<SkillRoundScore> roundScores) {
        Map<Integer, VoiceEvaluationResult.AnswerNote> notes = new LinkedHashMap<>();
        if (eval.getAnswerNotes() != null) {
            eval.getAnswerNotes().forEach(n -> notes.put(n.getQuestionNumber(), n));
        }
        Set<String> missingCore = new LinkedHashSet<>();
        if (eval.getMissingCoreSkills() != null) {
            eval.getMissingCoreSkills().forEach(s -> missingCore.add(key(s)));
        }

        // Skill scores where the evaluation has them; the older category scores otherwise.
        List<ScoredSkill> scored = new ArrayList<>();
        if (eval.getSkillScores() != null && !eval.getSkillScores().isEmpty()) {
            eval.getSkillScores().forEach(s -> scored.add(new ScoredSkill(s.getSkill(), s.getScore(), s.isAssessed(),
                    s.getQuestionNumbers(), s.getFeedback())));
        } else if (eval.getCategoryScores() != null) {
            eval.getCategoryScores().forEach(c -> scored.add(new ScoredSkill(c.getCategory(), c.getScore(),
                    c.isAssessed(), c.getQuestionNumbers(), c.getFeedback())));
        }

        for (ScoredSkill s : scored) {
            if (s.name == null || s.name.isBlank()) {
                continue;
            }
            String k = key(s.name);
            GapBuilder existing = gaps.get(k);
            if (!s.assessed) {
                // Not tested is not the same as tested and weak. Recorded once, and only if
                // nothing newer actually scored it.
                if (existing == null && !strengths.containsKey(k)) {
                    GapBuilder g = new GapBuilder(s.name, stage);
                    g.status = "NOT_ASSESSED";
                    g.priority = missingCore.contains(k) ? "MEDIUM" : "LOW";
                    g.evidence.add(TO_IMPROVE);
                    gaps.put(k, g);
                }
                continue;
            }
            int pct = (int) Math.round(s.score * 10);
            roundScores.add(new SkillRoundScore(s.name.trim(), stage, pct));
            if (existing != null && !"NOT_ASSESSED".equals(existing.status)) {
                continue; // a newer interview already scored this skill
            }
            if (pct >= TARGET_SCORE) {
                gaps.remove(k);
                strengths.putIfAbsent(k, new SkillStrength(s.name, pct, stage,
                        s.feedback == null ? "Scored " + pct + "/100 in the interview." : s.feedback));
                continue;
            }
            GapBuilder g = new GapBuilder(s.name, stage);
            g.score = pct;
            if (s.feedback != null && !s.feedback.isBlank()) {
                g.evidence.add(s.feedback.trim());
            }
            if (s.questions != null) {
                for (Integer q : s.questions) {
                    g.questions.add(q);
                    VoiceEvaluationResult.AnswerNote note = notes.get(q);
                    if (note != null && note.getMissed() != null && !note.getMissed().isBlank()) {
                        g.evidence.add("Q" + q + ": " + note.getMissed().trim());
                    }
                }
            }
            gaps.put(k, g);
        }

        if (eval.getExpectedConcepts() != null) {
            for (VoiceEvaluationResult.Concept c : eval.getExpectedConcepts()) {
                String skill = c.getSkill() != null && !c.getSkill().isBlank() ? c.getSkill() : null;
                GapBuilder g = skill == null ? null : gaps.get(key(skill));
                if (g == null || c.getStatus() == null) {
                    continue;
                }
                switch (c.getStatus().toUpperCase(Locale.ROOT)) {
                    case "INCORRECT" -> g.evidence.add("Concept answered incorrectly: " + c.getConcept());
                    case "PARTIAL" -> g.evidence.add("Concept only partly covered: " + c.getConcept());
                    case "NOT_ASKED" -> g.evidence.add("Concept never asked: " + c.getConcept());
                    default -> {
                    }
                }
            }
        }

        if (eval.getImprovementPlan() != null) {
            for (VoiceEvaluationResult.ImprovementItem item : eval.getImprovementPlan()) {
                if (item.getSkill() == null || item.getSkill().isBlank()) {
                    continue;
                }
                String k = key(item.getSkill());
                GapBuilder g = gaps.get(k);
                if (g == null) {
                    if (strengths.containsKey(k)) {
                        continue;
                    }
                    // Named by the evaluator from the answers themselves, so it is evidence, not invention.
                    g = new GapBuilder(item.getSkill(), stage);
                    g.status = "PARTIAL";
                    gaps.put(k, g);
                }
                if (item.getGap() != null && !item.getGap().isBlank()) {
                    g.evidence.add(item.getGap().trim());
                }
                if (g.action == null && item.getAction() != null && !item.getAction().isBlank()) {
                    g.action = item.getAction().trim();
                }
                if (item.getPriority() != null && "HIGH".equalsIgnoreCase(item.getPriority())) {
                    g.priority = "HIGH";
                }
            }
        }

        for (String topic : unanswered) {
            GapBuilder g = gaps.get(key(topic));
            if (g != null) {
                g.evidence.add("A question on this was left unanswered.");
            }
        }
    }

    /** Loads the ordered interview transcript safely; returns empty list on read failure. */
    private List<VoiceConversationEntry> loadTranscript(Long scheduleId) {
        try {
            return conversationRepository.findByInterviewScheduleIdOrderByTimestampAsc(scheduleId);
        } catch (RuntimeException e) {
            log.warn("Could not read the conversation for schedule {}: {}", scheduleId, e.getMessage());
            return List.of();
        }
    }

    /** The topics of the questions this candidate skipped, in order. */
    private List<String> unansweredTopics(List<VoiceConversationEntry> transcript) {
        List<String> topics = new ArrayList<>();
        String lastTopic = null;
        for (VoiceConversationEntry e : transcript) {
            if (e.getRole() != ConversationRole.CANDIDATE) {
                if (e.getSkill() != null && !e.getSkill().isBlank()) {
                    lastTopic = e.getSkill();
                } else if (e.getTopic() != null && !e.getTopic().isBlank()) {
                    lastTopic = e.getTopic();
                }
                continue;
            }
            if (e.getContent() != null && SKIPPED_CONTENT.equalsIgnoreCase(e.getContent().trim())) {
                topics.add(lastTopic != null ? lastTopic
                        : (e.getTopic() != null ? e.getTopic() : "Question " + (topics.size() + 1)));
            }
        }
        return topics;
    }

    /**
     * Reads the actual interview transcript (interviewer question + candidate answer pairs)
     * to extract concrete skill evidence, skipped questions, code mismatches, and per-skill
     * scores when the summary evaluation did not include them.
     */
    private void collectFromTranscript(List<VoiceConversationEntry> transcript, String stage,
            Map<String, GapBuilder> gaps, Map<String, SkillStrength> strengths,
            List<SkillRoundScore> roundScores) {
        if (transcript.isEmpty()) {
            return;
        }
        String activeSkill = null;
        String activeCompetency = null;
        Map<String, List<Integer>> scoresBySkill = new LinkedHashMap<>();
        Map<String, String> labelByKey = new LinkedHashMap<>();
        Map<String, List<String>> notesByKey = new LinkedHashMap<>();

        for (VoiceConversationEntry entry : transcript) {
            if (entry.getRole() != ConversationRole.CANDIDATE) {
                if (entry.getSkill() != null && !entry.getSkill().isBlank()) {
                    activeSkill = entry.getSkill().trim();
                } else if (entry.getTopic() != null && !entry.getTopic().isBlank()) {
                    activeSkill = entry.getTopic().trim();
                } else {
                    activeSkill = null;
                }
                activeCompetency = entry.getCompetency() != null && !entry.getCompetency().isBlank()
                        ? entry.getCompetency().trim()
                        : null;
                continue;
            }
            if (activeSkill == null) {
                continue;
            }
            String k = key(activeSkill);
            if (k.isEmpty()) {
                continue;
            }
            labelByKey.putIfAbsent(k, activeSkill);
            String label = activeCompetency != null ? activeCompetency : activeSkill;

            if (entry.getContent() != null && SKIPPED_CONTENT.equalsIgnoreCase(entry.getContent().trim())) {
                notesByKey.computeIfAbsent(k, x -> new ArrayList<>())
                        .add("From transcript: skipped question on " + label + ".");
                scoresBySkill.computeIfAbsent(k, x -> new ArrayList<>()).add(0);
                continue;
            }
            if (Boolean.TRUE.equals(entry.getCodeMismatch())) {
                notesByKey.computeIfAbsent(k, x -> new ArrayList<>())
                        .add("From transcript: submitted code did not match the asked problem on " + label + ".");
            }
            Integer rating = entry.getReviewedScore() != null ? entry.getReviewedScore() : entry.getAnswerScore();
            if (rating != null) {
                scoresBySkill.computeIfAbsent(k, x -> new ArrayList<>()).add(rating);
                if (rating < 7) {
                    String snippet = shorten(entry.getContent(), 110);
                    String detail = snippet.isEmpty()
                            ? "From transcript (" + label + "): scored " + rating + "/10."
                            : "From transcript (" + label + ", " + rating + "/10): \"" + snippet + "\"";
                    notesByKey.computeIfAbsent(k, x -> new ArrayList<>()).add(detail);
                }
            }
        }

        for (Map.Entry<String, String> e : labelByKey.entrySet()) {
            String k = e.getKey();
            String skillName = e.getValue();
            List<Integer> ratings = scoresBySkill.getOrDefault(k, List.of());
            List<String> notes = notesByKey.getOrDefault(k, List.of());

            GapBuilder existingGap = gaps.get(k);
            if (existingGap != null) {
                notes.stream().limit(3).forEach(existingGap.evidence::add);
                if (existingGap.score == null && !ratings.isEmpty()) {
                    existingGap.score = (int) Math.round(ratings.stream().mapToInt(Integer::intValue).average().orElse(0) * 10);
                }
                continue;
            }
            if (strengths.containsKey(k) || ratings.isEmpty()) {
                continue;
            }
            int pct = (int) Math.round(ratings.stream().mapToInt(Integer::intValue).average().orElse(0) * 10);
            roundScores.add(new SkillRoundScore(skillName, stage, pct));
            if (pct >= TARGET_SCORE) {
                strengths.put(k, new SkillStrength(skillName, pct, stage,
                        "Scored " + pct + "/100 across " + ratings.size() + " interview transcript answer(s)."));
            } else {
                GapBuilder g = new GapBuilder(skillName, stage);
                g.score = pct;
                notes.stream().limit(3).forEach(g.evidence::add);
                if (g.evidence.isEmpty()) {
                    g.evidence.add("Scored " + pct + "/100 across " + ratings.size() + " interview transcript answer(s).");
                }
                gaps.put(k, g);
            }
        }
    }

    private static String shorten(String text, int max) {
        if (text == null) {
            return "";
        }
        String clean = text.replaceAll("\\s+", " ").trim();
        return clean.length() <= max ? clean : clean.substring(0, max - 1) + "…";
    }

    private List<CandidateInterviewSchedule> evaluatedInterviews(String email) {
        return scheduleRepository
                .findByEmailIgnoreCaseAndAttemptStatusAndEvaluationJsonIsNotNullAndDeletedAtIsNullOrderByEndedAtDesc(
                        email, AttemptStatus.COMPLETED);
    }

    String jobTitle(String jobPrefix) {
        return jobPostRepository.findByJobPrefix(jobPrefix).map(JobPost::getJobTitle).orElse(jobPrefix);
    }

    static String key(String skill) {
        return skill == null ? "" : skill.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static int priorityRank(String p) {
        return switch (p == null ? "" : p) {
            case "HIGH" -> 0;
            case "MEDIUM" -> 1;
            default -> 2;
        };
    }

    private static int statusRank(String s) {
        return switch (s == null ? "" : s) {
            case "WEAK" -> 0;
            case "PARTIAL" -> 1;
            default -> 2;
        };
    }

    private static LocalDateTime nvl(LocalDateTime t) {
        return t == null ? LocalDateTime.MIN : t;
    }

    private static LocalDateTime max(LocalDateTime a, LocalDateTime b) {
        if (a == null) {
            return b;
        }
        return b == null || a.isAfter(b) ? a : b;
    }

    private record ScoredSkill(String name, double score, boolean assessed, List<Integer> questions, String feedback) {
    }

    private static final class GapBuilder {
        final String skill;
        final String stage;
        Integer score;
        String status;
        String priority;
        String action;
        final Set<String> evidence = new LinkedHashSet<>();
        final Set<Integer> questions = new LinkedHashSet<>();

        GapBuilder(String skill, String stage) {
            this.skill = skill.trim();
            this.stage = stage;
        }

        SkillGap build() {
            String st = status != null ? status : (score != null && score < 50 ? "WEAK" : "PARTIAL");
            String pr = priority;
            if (pr == null) {
                if (score == null) {
                    pr = "MEDIUM";
                } else if (score < 40) {
                    pr = "HIGH";
                } else if (score < 60) {
                    pr = "MEDIUM";
                } else {
                    pr = "LOW";
                }
            }
            return new SkillGap(key(skill), skill, "NOT_ASSESSED".equals(st) ? null : score, TARGET_SCORE, pr, st,
                    stage, List.copyOf(evidence), List.copyOf(questions), action);
        }
    }
}
