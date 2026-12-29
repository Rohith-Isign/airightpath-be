package com.rightpath.service.learning;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.rightpath.dto.learning.LearningDtos.CareerRolePath;
import com.rightpath.dto.learning.LearningDtos.ReadinessView;
import com.rightpath.dto.learning.LearningDtos.ReassessmentAttemptView;
import com.rightpath.dto.learning.LearningDtos.ReassessmentGenerated;
import com.rightpath.dto.learning.LearningDtos.ReassessmentQuestion;
import com.rightpath.dto.learning.LearningDtos.SkillGap;
import com.rightpath.dto.learning.LearningDtos.SkillGapReport;
import com.rightpath.dto.learning.LearningDtos.SkillProgress;
import com.rightpath.dto.learning.LearningDtos.SkillStrength;
import com.rightpath.dto.learning.LearningDtos.SupportRequestCreate;
import com.rightpath.dto.learning.LearningDtos.SupportRequestUpdate;
import com.rightpath.dto.learning.LearningDtos.SupportRequestView;
import com.rightpath.entity.JobPost;
import com.rightpath.entity.learning.CareerSupportRequest;
import com.rightpath.entity.learning.ReassessmentAttempt;
import com.rightpath.enums.LearningTier;
import com.rightpath.exceptions.AiServiceException;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.JobPostRepository;
import com.rightpath.repository.learning.CareerSupportRequestRepository;
import com.rightpath.repository.learning.ReassessmentAttemptRepository;

/**
 * Career: role readiness, reassessment, and career support requests.
 *
 * <p>Business rules:</p>
 * <ul>
 *   <li><b>CAREER tier</b> for reassessment and support requests. Readiness is
 *       readable on CAREER too, since it is built on reassessment.</li>
 *   <li><b>Comparable rubric.</b> Reassessment scores each skill 0-100 with the
 *       same 70 target the gap report uses, so "baseline 45 → now 72" compares
 *       like with like. A skill that was never assessed has no baseline and no
 *       delta — only a current score.</li>
 *   <li><b>Practice, not a verdict.</b> A reassessment never changes an interview
 *       result, and every readiness view says improvement does not guarantee
 *       hiring.</li>
 *   <li><b>One open attempt.</b> Asking for a reassessment while one is
 *       unsubmitted returns that one, so questions cannot be farmed for answers.</li>
 *   <li><b>Answers stay on the server</b> until the attempt is submitted.</li>
 *   <li><b>Roles from real openings.</b> Suggested roles are open job postings
 *       whose listed key skills overlap the candidate's demonstrated strengths.</li>
 * </ul>
 */
@Service
public class CareerService {

    private static final Logger log = LoggerFactory.getLogger(CareerService.class);

    static final int SKILLS_PER_REASSESSMENT = 5;
    static final int QUESTIONS_PER_SKILL = 2;
    private static final int TIMEOUT_SECONDS = 150;
    private static final int MAX_ROLES = 5;
    static final String DISCLAIMER = "Readiness shows how your skills compare with what this role asks for. "
            + "It is practice feedback: it does not change your interview result or guarantee a hiring decision.";
    static final List<String> SUPPORT_CATEGORIES = List.of("RESUME_REVIEW", "MOCK_INTERVIEW", "CAREER_GUIDANCE",
            "JOB_REFERRAL", "OTHER");
    static final List<String> SUPPORT_STATUSES = List.of(CareerSupportRequest.OPEN, CareerSupportRequest.ASSIGNED,
            CareerSupportRequest.IN_PROGRESS, CareerSupportRequest.RESOLVED);

    private final SkillGapAnalyzer analyzer;
    private final LearningEntitlementService entitlements;
    private final ReassessmentAttemptRepository attemptRepository;
    private final CareerSupportRequestRepository supportRepository;
    private final JobPostRepository jobPostRepository;
    private final LearningAi ai;
    private final TransactionTemplate tx;

    public CareerService(SkillGapAnalyzer analyzer, LearningEntitlementService entitlements,
            ReassessmentAttemptRepository attemptRepository, CareerSupportRequestRepository supportRepository,
            JobPostRepository jobPostRepository, LearningAi ai, TransactionTemplate tx) {
        this.analyzer = analyzer;
        this.entitlements = entitlements;
        this.attemptRepository = attemptRepository;
        this.supportRepository = supportRepository;
        this.jobPostRepository = jobPostRepository;
        this.ai = ai;
        this.tx = tx;
    }

    // ── Readiness ─────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public ReadinessView readiness(String email, String jobPrefix) {
        entitlements.require(email, LearningTier.CAREER);
        SkillGapReport report = analyzer.analyze(email, jobPrefix);
        List<ReassessmentAttemptView> history = submittedAttempts(email, jobPrefix);

        // The newest reassessment score per skill replaces the baseline for that skill.
        Map<String, Integer> latest = new LinkedHashMap<>();
        for (ReassessmentAttemptView a : history) { // newest first
            for (SkillProgress p : a.skills()) {
                latest.putIfAbsent(SkillGapAnalyzer.key(p.skillName()), p.currentScore());
            }
        }

        List<SkillProgress> skills = new ArrayList<>();
        List<Integer> baseAll = new ArrayList<>();
        List<Integer> nowAll = new ArrayList<>();
        for (SkillGap g : report.gaps()) {
            Integer now = latest.getOrDefault(SkillGapAnalyzer.key(g.skillName()), g.currentScore());
            skills.add(new SkillProgress(g.skillName(), g.currentScore(), now, delta(g.currentScore(), now)));
            if (g.currentScore() != null) {
                baseAll.add(g.currentScore());
            }
            if (now != null) {
                nowAll.add(now);
            }
        }
        for (SkillStrength s : report.strengths()) {
            baseAll.add(s.score());
            nowAll.add(s.score());
        }
        Integer baseline = average(baseAll);
        Integer current = average(nowAll);
        return new ReadinessView(jobPrefix, report.jobTitle(), baseline, current, delta(baseline, current),
                entitlements.view(email).tier(), skills, roles(report, jobPrefix, current), history, DISCLAIMER);
    }

    private List<CareerRolePath> roles(SkillGapReport report, String jobPrefix, Integer current) {
        Set<String> strong = new LinkedHashSet<>();
        report.strengths().forEach(s -> strong.add(SkillGapAnalyzer.key(s.skillName())));
        Map<String, String> strongNames = new LinkedHashMap<>();
        report.strengths().forEach(s -> strongNames.put(SkillGapAnalyzer.key(s.skillName()), s.skillName()));

        List<CareerRolePath> roles = new ArrayList<>();
        // The job they were assessed for comes first, with readiness from their own scores.
        List<String> gapNames = report.gaps().stream().map(SkillGap::skillName).toList();
        roles.add(new CareerRolePath(jobPrefix, report.jobTitle(), current == null ? 0 : current,
                report.strengths().stream().map(SkillStrength::skillName).toList(), gapNames,
                gapNames.isEmpty() ? "You meet the skill bar shown in your results. Keep practising and re-apply when ready."
                        : "Work through your plan, then take a reassessment to measure progress.",
                true));

        for (JobPost job : jobPostRepository
                .findTop50ByDeletedAtIsNullAndApplicationDeadlineGreaterThanEqualOrderByIdDesc(LocalDate.now())) {
            if (roles.size() >= MAX_ROLES || jobPrefix.equals(job.getJobPrefix()) || job.getKeySkills() == null) {
                continue;
            }
            List<String> required = splitSkills(job.getKeySkills());
            if (required.isEmpty()) {
                continue;
            }
            List<String> matching = new ArrayList<>();
            List<String> missing = new ArrayList<>();
            for (String skill : required) {
                String k = SkillGapAnalyzer.key(skill);
                boolean match = strong.stream().anyMatch(s -> !s.isEmpty() && (s.contains(k) || k.contains(s)));
                (match ? matching : missing).add(skill);
            }
            if (matching.isEmpty()) {
                continue; // no demonstrated overlap, so no evidence it fits
            }
            int pct = Math.round(matching.size() * 100f / required.size());
            roles.add(new CareerRolePath(job.getJobPrefix(), job.getJobTitle(), pct, matching, missing,
                    missing.isEmpty() ? "Your demonstrated skills cover this role's key skills."
                            : "Strengthen " + String.join(", ", missing.stream().limit(3).toList()) + " to fit this role.",
                    true));
        }
        return roles;
    }

    // ── Reassessment ──────────────────────────────────────────────────────

    public ReassessmentGenerated generateReassessment(String email, String jobPrefix) {
        entitlements.require(email, LearningTier.CAREER);
        var open = tx.execute(s -> attemptRepository
                .findByCandidateEmailIgnoreCaseAndJobPrefixAndStatusOrderBySubmittedAtDesc(email, jobPrefix,
                        ReassessmentAttempt.GENERATED)
                .stream().findFirst());
        if (open.isPresent()) {
            return toGenerated(open.get());
        }

        SkillGapReport report = analyzer.analyze(email, jobPrefix);
        List<SkillGap> skills = report.gaps().stream().limit(SKILLS_PER_REASSESSMENT).toList();
        if (skills.isEmpty()) {
            throw new IllegalStateException("There are no skill gaps to reassess for this job.");
        }
        String skillList = skills.stream().map(g -> "- \"" + g.skillName() + "\" (what was missed: "
                + String.join(" | ", g.evidence().stream().limit(2).toList()) + ")").reduce("", (a, b) -> a + b + "\n");
        String prompt = """
                Write a fresh reassessment for a candidate for the role "%s". For each skill below write exactly %d
                multiple-choice questions at interview standard (STANDARD or ADVANCED), testing the ideas they missed.
                Exactly 4 options each, one correct, unambiguous and factually correct. "skillName" must be copied
                exactly from the list.
                Skills:
                %s
                JSON shape: {"questions":[{"skillName":"<as listed>","prompt":"<question>","options":["a","b","c","d"],
                "correctIndex":<0-3>,"difficulty":"<STANDARD|ADVANCED>"}]}
                """.formatted(report.jobTitle(), QUESTIONS_PER_SKILL, skillList);
        JsonNode root = ai.askJson(prompt, TIMEOUT_SECONDS);

        Map<String, SkillGap> byKey = new LinkedHashMap<>();
        skills.forEach(g -> byKey.put(SkillGapAnalyzer.key(g.skillName()), g));
        List<Map<String, Object>> stored = new ArrayList<>();
        for (JsonNode q : root.path("questions")) {
            SkillGap gap = byKey.get(SkillGapAnalyzer.key(LearningAi.text(q, "skillName", "")));
            List<String> options = LearningAi.strings(q, "options");
            int correct = q.path("correctIndex").asInt(-1);
            String text = LearningAi.text(q, "prompt", null);
            if (gap == null || text == null || options.size() < 2 || correct < 0 || correct >= options.size()) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", UUID.randomUUID().toString());
            item.put("skillName", gap.skillName());
            item.put("prompt", text);
            item.put("options", options);
            item.put("correctIndex", correct);
            item.put("difficulty", LearningAi.text(q, "difficulty", "STANDARD"));
            stored.add(item);
        }
        if (stored.isEmpty()) {
            throw new AiServiceException("Could not write the reassessment right now, please try again");
        }

        return tx.execute(s -> {
            ReassessmentAttempt attempt = new ReassessmentAttempt();
            attempt.setAttemptKey(UUID.randomUUID().toString());
            attempt.setCandidateEmail(email);
            attempt.setJobPrefix(jobPrefix);
            attempt.setQuestionsJson(ai.toJson(stored));
            attempt.setCreatedAt(LocalDateTime.now());
            log.info("Reassessment generated for {} / {}: {} questions", email, jobPrefix, stored.size());
            return toGenerated(attemptRepository.save(attempt));
        });
    }

    @Transactional
    public ReassessmentAttemptView submitReassessment(String email, String attemptId, Map<String, Integer> answers) {
        entitlements.require(email, LearningTier.CAREER);
        ReassessmentAttempt attempt = attemptRepository.findByAttemptKeyAndCandidateEmailIgnoreCase(attemptId, email)
                .orElseThrow(() -> new ResourceNotFoundException("Reassessment not found"));
        if (ReassessmentAttempt.SUBMITTED.equals(attempt.getStatus())) {
            return toAttemptView(attempt); // already marked; the first submission stands
        }

        // Baseline per skill from the evidence as it stands now, on the same 0-100 scale.
        Map<String, Integer> baselines = new LinkedHashMap<>();
        analyzer.analyze(email, attempt.getJobPrefix()).gaps()
                .forEach(g -> baselines.put(SkillGapAnalyzer.key(g.skillName()), g.currentScore()));

        Map<String, Integer> kept = new LinkedHashMap<>();
        Map<String, int[]> perSkill = new LinkedHashMap<>(); // key -> {correct, total}
        Map<String, String> names = new LinkedHashMap<>();
        for (Map<String, Object> q : questions(attempt)) {
            String skill = String.valueOf(q.get("skillName"));
            String k = SkillGapAnalyzer.key(skill);
            names.putIfAbsent(k, skill);
            int[] tally = perSkill.computeIfAbsent(k, x -> new int[2]);
            tally[1]++;
            Integer chosen = answers.get(String.valueOf(q.get("id")));
            if (chosen != null) {
                kept.put(String.valueOf(q.get("id")), chosen);
            }
            // An unanswered question counts as wrong: the score is out of everything asked.
            if (chosen != null && chosen.equals(((Number) q.get("correctIndex")).intValue())) {
                tally[0]++;
            }
        }

        List<SkillProgress> skills = new ArrayList<>();
        List<Integer> base = new ArrayList<>();
        List<Integer> now = new ArrayList<>();
        perSkill.forEach((k, tally) -> {
            int score = Math.round(tally[0] * 100f / tally[1]);
            Integer b = baselines.get(k);
            skills.add(new SkillProgress(names.get(k), b, score, delta(b, score)));
            now.add(score);
            if (b != null) {
                base.add(b);
            }
        });
        attempt.setAnswersJson(ai.toJson(kept));
        attempt.setResultJson(ai.toJson(skills));
        attempt.setBaselineScore(average(base));
        attempt.setScore(average(now));
        attempt.setStatus(ReassessmentAttempt.SUBMITTED);
        attempt.setSubmittedAt(LocalDateTime.now());
        attemptRepository.save(attempt);
        log.info("Reassessment {} submitted by {}: {} (baseline {})", attemptId, email, attempt.getScore(),
                attempt.getBaselineScore());
        return toAttemptView(attempt);
    }

    /** Newest submitted attempt for any job, for the dashboard; null when there is none. No tier check. */
    @Transactional(readOnly = true)
    public ReassessmentAttemptView latestAttempt(String email, String jobPrefix) {
        if (jobPrefix == null) {
            return null;
        }
        return submittedAttempts(email, jobPrefix).stream().findFirst().orElse(null);
    }

    private List<ReassessmentAttemptView> submittedAttempts(String email, String jobPrefix) {
        return attemptRepository.findByCandidateEmailIgnoreCaseAndJobPrefixAndStatusOrderBySubmittedAtDesc(email,
                jobPrefix, ReassessmentAttempt.SUBMITTED).stream().map(this::toAttemptView).toList();
    }

    private ReassessmentAttemptView toAttemptView(ReassessmentAttempt a) {
        List<SkillProgress> skills = ai.fromJson(a.getResultJson(), new TypeReference<List<SkillProgress>>() {
        });
        skills = skills == null ? List.of() : skills;
        List<String> improved = skills.stream().filter(s -> s.delta() != null && s.delta() > 0)
                .map(SkillProgress::skillName).toList();
        List<String> below = skills.stream()
                .filter(s -> s.currentScore() != null && s.currentScore() < SkillGapAnalyzer.TARGET_SCORE)
                .map(SkillProgress::skillName).toList();
        StringBuilder summary = new StringBuilder();
        summary.append(improved.isEmpty() ? "No skill moved above its baseline this time. "
                : "Improved in " + String.join(", ", improved) + ". ");
        summary.append(below.isEmpty() ? "Every reassessed skill reached the target of "
                + SkillGapAnalyzer.TARGET_SCORE + ". "
                : "Still below the target of " + SkillGapAnalyzer.TARGET_SCORE + ": " + String.join(", ", below) + ". ");
        summary.append("This is practice: it does not change your interview result or guarantee hiring.");
        return new ReassessmentAttemptView(a.getAttemptKey(), a.getJobPrefix(), a.getSubmittedAt(),
                a.getBaselineScore(), a.getScore(), delta(a.getBaselineScore(), a.getScore()), skills,
                summary.toString());
    }

    private ReassessmentGenerated toGenerated(ReassessmentAttempt a) {
        List<ReassessmentQuestion> qs = new ArrayList<>();
        for (Map<String, Object> q : questions(a)) {
            @SuppressWarnings("unchecked")
            List<String> options = (List<String>) q.get("options");
            qs.add(new ReassessmentQuestion(String.valueOf(q.get("id")), String.valueOf(q.get("skillName")),
                    String.valueOf(q.get("prompt")), options, String.valueOf(q.get("difficulty"))));
        }
        return new ReassessmentGenerated(a.getAttemptKey(), a.getJobPrefix(), qs);
    }

    private List<Map<String, Object>> questions(ReassessmentAttempt a) {
        List<Map<String, Object>> list = ai.fromJson(a.getQuestionsJson(),
                new TypeReference<List<Map<String, Object>>>() {
                });
        return list == null ? List.of() : list;
    }

    // ── Career support requests ───────────────────────────────────────────

    @Transactional
    public SupportRequestView createSupportRequest(String email, SupportRequestCreate request) {
        entitlements.require(email, LearningTier.CAREER);
        String category = request.category().trim().toUpperCase(Locale.ROOT);
        if (!SUPPORT_CATEGORIES.contains(category)) {
            throw new IllegalArgumentException("Unknown request type: " + request.category());
        }
        CareerSupportRequest r = new CareerSupportRequest();
        r.setCandidateEmail(email);
        r.setJobPrefix(request.jobPrefix());
        r.setCategory(category);
        r.setMessage(request.message().trim());
        r.setCreatedAt(LocalDateTime.now());
        r.setUpdatedAt(r.getCreatedAt());
        log.info("Career support request ({}) raised by {}", category, email);
        return toView(supportRepository.save(r));
    }

    /** The candidate's own requests. Readable on any tier, so a downgrade never hides an answer already given. */
    @Transactional(readOnly = true)
    public List<SupportRequestView> mySupportRequests(String email) {
        return supportRepository.findByCandidateEmailIgnoreCaseOrderByCreatedAtDesc(email).stream().map(this::toView)
                .toList();
    }

    /** Staff queue: every request, or one candidate's, optionally by status. */
    @Transactional(readOnly = true)
    public List<SupportRequestView> supportQueue(String candidateEmail, String status) {
        List<CareerSupportRequest> list;
        if (candidateEmail != null && !candidateEmail.isBlank()) {
            list = supportRepository.findByCandidateEmailIgnoreCaseOrderByCreatedAtDesc(candidateEmail);
        } else if (status != null && !status.isBlank()) {
            list = supportRepository.findByStatusOrderByCreatedAtDesc(status.toUpperCase(Locale.ROOT));
        } else {
            list = supportRepository.findAllByOrderByCreatedAtDesc();
        }
        return list.stream().map(this::toView).toList();
    }

    /** Staff assign, progress and answer a request. */
    @Transactional
    public SupportRequestView updateSupportRequest(Long id, SupportRequestUpdate update, String staffEmail) {
        CareerSupportRequest r = supportRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Support request not found"));
        if (update.status() != null) {
            String status = update.status().toUpperCase(Locale.ROOT);
            if (!SUPPORT_STATUSES.contains(status)) {
                throw new IllegalArgumentException("Unknown status: " + update.status());
            }
            r.setStatus(status);
            r.setResolvedAt(CareerSupportRequest.RESOLVED.equals(status) ? LocalDateTime.now() : null);
        }
        if (update.assignedTo() != null) {
            r.setAssignedTo(update.assignedTo().isBlank() ? null : update.assignedTo().trim());
            // Assigning an open request moves it on, so the queue shows it is being handled.
            if (r.getAssignedTo() != null && CareerSupportRequest.OPEN.equals(r.getStatus())) {
                r.setStatus(CareerSupportRequest.ASSIGNED);
            }
        }
        if (update.followUp() != null) {
            r.setFollowUp(update.followUp().trim());
        }
        r.setUpdatedAt(LocalDateTime.now());
        log.info("Career support request {} updated by {}: status={}, assignedTo={}", id, staffEmail, r.getStatus(),
                r.getAssignedTo());
        return toView(supportRepository.save(r));
    }

    private SupportRequestView toView(CareerSupportRequest r) {
        return new SupportRequestView(r.getId(), r.getCandidateEmail(), r.getJobPrefix(), r.getCategory(),
                r.getMessage(), r.getStatus(), r.getAssignedTo(), r.getFollowUp(), r.getCreatedAt(), r.getUpdatedAt(),
                r.getResolvedAt());
    }

    // ── helpers ───────────────────────────────────────────────────────────

    static Integer average(List<Integer> values) {
        List<Integer> v = values.stream().filter(Objects::nonNull).toList();
        return v.isEmpty() ? null : (int) Math.round(v.stream().mapToInt(Integer::intValue).average().orElse(0));
    }

    static Integer delta(Integer baseline, Integer current) {
        return baseline == null || current == null ? null : current - baseline;
    }

    static List<String> splitSkills(String keySkills) {
        List<String> out = new ArrayList<>();
        for (String s : keySkills.split("[,;\\n|]")) {
            String t = s.trim();
            if (!t.isEmpty() && t.length() <= 60) {
                out.add(t);
            }
        }
        return out.stream().distinct().limit(15).toList();
    }
}
