package com.rightpath.service.learning;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rightpath.dto.learning.LearningDtos.BulkAccessRequest;
import com.rightpath.dto.learning.LearningDtos.BulkAccessResponse;
import com.rightpath.dto.learning.LearningDtos.CandidateAccessUpdate;
import com.rightpath.dto.learning.LearningDtos.CandidateJobAccessRow;
import com.rightpath.dto.learning.LearningDtos.EntitlementView;
import com.rightpath.dto.learning.LearningDtos.JobResultVisibility;
import com.rightpath.dto.learning.LearningDtos.ResultVisibility;
import com.rightpath.entity.learning.LearningEntitlement;
import com.rightpath.entity.learning.ResultVisibilityOverride;
import com.rightpath.enums.LearningTier;
import com.rightpath.enums.ResultLevel;
import com.rightpath.exceptions.LearningAccessException;
import com.rightpath.exceptions.UserNotFoundDbException;
import com.rightpath.repository.UsersRepository;
import com.rightpath.repository.learning.LearningEntitlementRepository;
import com.rightpath.repository.learning.ResultVisibilityOverrideRepository;

/**
 * What an administrator has released to each candidate, and the one place it is
 * decided. Set from Admin → User Management → Manage Access.
 *
 * <p>Business rules:</p>
 * <ul>
 *   <li><b>Plans are independent switches.</b> Learn, Grow and Career are each on
 *       or off on their own (Learn on, Grow off, Career on is valid). A candidate
 *       nobody has configured has every plan off. An end date, once passed,
 *       turns all three off.</li>
 *   <li><b>Result visibility per level.</b> L1-L4 each on or off for the
 *       candidate, with an optional override for one job. An override level left
 *       empty follows the candidate's setting; an unset candidate setting follows
 *       {@code rightpath.learning.results-visible-by-default} (off unless
 *       configured, so nothing is released until an administrator says so).</li>
 *   <li><b>Enforced here, not in the screen.</b> Every learning endpoint calls
 *       {@link #require}; every place a candidate can read a score goes through
 *       {@link #visibleLevels} (the gap report) or {@link ResultVisibilityGuard}
 *       (interview and assessment endpoints).</li>
 *   <li><b>Older rows keep their meaning.</b> A row from the tier era (no
 *       switches yet) reads as the cumulative tier it held: GROW meant Learn and
 *       Grow.</li>
 *   <li><b>Every change is logged</b> with who made it.</li>
 * </ul>
 */
@Service
public class LearningEntitlementService {

    private static final Logger log = LoggerFactory.getLogger(LearningEntitlementService.class);

    private final LearningEntitlementRepository repository;
    private final ResultVisibilityOverrideRepository overrideRepository;
    private final UsersRepository usersRepository;
    private final boolean resultsVisibleByDefault;

    public LearningEntitlementService(LearningEntitlementRepository repository,
            ResultVisibilityOverrideRepository overrideRepository, UsersRepository usersRepository,
            @Value("${rightpath.learning.results-visible-by-default:false}") boolean resultsVisibleByDefault) {
        this.repository = repository;
        this.overrideRepository = overrideRepository;
        this.usersRepository = usersRepository;
        this.resultsVisibleByDefault = resultsVisibleByDefault;
    }

    // ── Plans ─────────────────────────────────────────────────────────────

    /** Whether one plan (LEARN, GROW or CAREER) is on for the candidate now. FREE is always on. */
    @Transactional(readOnly = true)
    public boolean isEnabled(String email, LearningTier plan) {
        if (plan == LearningTier.FREE) {
            return true;
        }
        return repository.findByCandidateEmailIgnoreCase(email).map(e -> planOn(e, plan)).orElse(false);
    }

    /** Throws {@link LearningAccessException} unless the plan is on for the candidate. */
    @Transactional(readOnly = true)
    public void require(String email, LearningTier plan) {
        if (!isEnabled(email, plan)) {
            throw new LearningAccessException(plan);
        }
    }

    /**
     * Throws unless at least one of the plans is on. The learning roadmap is
     * shared by Learn (lessons) and Grow (the AI Professor coaches on its topics),
     * so either plan opens it.
     */
    @Transactional(readOnly = true)
    public void requireAny(String email, LearningTier first, LearningTier second) {
        if (!isEnabled(email, first) && !isEnabled(email, second)) {
            throw new LearningAccessException(first);
        }
    }

    /** True when any plan is on: the candidate gets the larger chat allowance. */
    @Transactional(readOnly = true)
    public boolean hasAnyPlan(String email) {
        return repository.findByCandidateEmailIgnoreCase(email)
                .map(e -> planOn(e, LearningTier.LEARN) || planOn(e, LearningTier.GROW)
                        || planOn(e, LearningTier.CAREER))
                .orElse(false);
    }

    // ── Result visibility ─────────────────────────────────────────────────

    /**
     * The levels the candidate may see for one job.
     * Once per-job overrides exist for a candidate (e.g. released from Admin → Release Results & Plans),
     * only jobs with explicit overrides are visible; other jobs default to {@code resultsVisibleByDefault}
     * (false) so global flags never leak unreleased jobs.
     */
    @Transactional(readOnly = true)
    public Set<ResultLevel> visibleLevels(String email, String jobPrefix) {
        LearningEntitlement e = repository.findByCandidateEmailIgnoreCase(email).orElse(null);
        List<ResultVisibilityOverride> allOverrides = overrideRepository.findByCandidateEmailIgnoreCase(email);
        ResultVisibilityOverride override = jobPrefix == null ? null
                : allOverrides.stream().filter(o -> jobPrefix.equals(o.getJobPrefix())).findFirst().orElse(null);
        ResultVisibility base = allOverrides.isEmpty()
                ? baseVisibility(e)
                : new ResultVisibility(resultsVisibleByDefault, resultsVisibleByDefault, resultsVisibleByDefault,
                        resultsVisibleByDefault);
        return resolve(base, override == null ? null
                : new JobResultVisibility(jobPrefix, null, override.getShowL1(), override.getShowL2(),
                        override.getShowL3(), override.getShowL4()));
    }

    @Transactional(readOnly = true)
    public boolean isVisible(String email, String jobPrefix, ResultLevel level) {
        return visibleLevels(email, jobPrefix).contains(level);
    }

    /** Applies an override (possibly unsaved) on top of a candidate setting. Pure, for previews and tests. */
    static Set<ResultLevel> resolve(ResultVisibility base, JobResultVisibility override) {
        Set<ResultLevel> out = EnumSet.noneOf(ResultLevel.class);
        if (pick(override == null ? null : override.l1(), base.l1())) {
            out.add(ResultLevel.L1);
        }
        if (pick(override == null ? null : override.l2(), base.l2())) {
            out.add(ResultLevel.L2);
        }
        if (pick(override == null ? null : override.l3(), base.l3())) {
            out.add(ResultLevel.L3);
        }
        if (pick(override == null ? null : override.l4(), base.l4())) {
            out.add(ResultLevel.L4);
        }
        return out;
    }

    // ── Views ─────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public EntitlementView view(String email) {
        return repository.findByCandidateEmailIgnoreCase(email)
                .map(this::toView)
                .orElseGet(() -> new EntitlementView(email, LearningTier.FREE, false, false, false, null, false, null,
                        null, null, baseVisibility(null)));
    }

    @Transactional(readOnly = true)
    public List<EntitlementView> viewAll(Collection<String> emails) {
        return repository.findByCandidateEmailIn(emails).stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public List<JobResultVisibility> overrides(String email, Function<String, String> jobTitle) {
        return overrideRepository.findByCandidateEmailIgnoreCase(email).stream()
                .map(o -> new JobResultVisibility(o.getJobPrefix(), jobTitle.apply(o.getJobPrefix()), o.getShowL1(),
                        o.getShowL2(), o.getShowL3(), o.getShowL4()))
                .toList();
    }

    // ── Update (staff only — the controller checks LEARNING_MANAGE) ──────

    /** Saves the Manage Access drawer: plans, result visibility and per-job overrides, together. */
    @Transactional
    public EntitlementView update(String candidateEmail, CandidateAccessUpdate request, String staffEmail) {
        String email = candidateEmail.trim().toLowerCase(Locale.ROOT);
        if (usersRepository.findByEmail(email).isEmpty()) {
            throw new UserNotFoundDbException("No account exists for " + email);
        }
        boolean anyPlan = request.learnEnabled() || request.growEnabled() || request.careerEnabled();
        if (anyPlan && request.expiresAt() != null && request.expiresAt().isBefore(LocalDateTime.now())) {
            throw new IllegalArgumentException("The end date must be in the future.");
        }
        LocalDateTime now = LocalDateTime.now();
        LearningEntitlement e = repository.findByCandidateEmailIgnoreCase(email).orElseGet(() -> {
            LearningEntitlement created = new LearningEntitlement();
            created.setCandidateEmail(email);
            created.setCreatedAt(now);
            return created;
        });
        String before = e.getId() == null ? "none" : describe(e);

        e.setLearnEnabled(request.learnEnabled());
        e.setGrowEnabled(request.growEnabled());
        e.setCareerEnabled(request.careerEnabled());
        // Kept in step for anything still reading the summary.
        e.setTier(summaryTier(request.learnEnabled(), request.growEnabled(), request.careerEnabled()));
        e.setExpiresAt(anyPlan ? request.expiresAt() : null);
        e.setShowL1(request.results().l1());
        e.setShowL2(request.results().l2());
        e.setShowL3(request.results().l3());
        e.setShowL4(request.results().l4());
        e.setAdminNote(blankToNull(request.adminNote()));
        e.setUpdatedBy(staffEmail);
        e.setUpdatedAt(now);
        repository.save(e);

        List<JobResultVisibility> overrides = request.jobOverrides() == null ? List.of() : request.jobOverrides();
        replaceOverrides(email, overrides, staffEmail, now);

        // An audit trail of who released what is the minimum for access that gates results and paid plans.
        log.info("Access for {} changed by {}: [{}] -> [{}], {} job override(s)", email, staffEmail, before,
                describe(e), overrides.size());
        return toView(e);
    }

    /** Effective result visibility for one job plus plan switches across a batch of candidates. */
    @Transactional(readOnly = true)
    public List<CandidateJobAccessRow> jobAccessRows(String jobPrefix, Collection<String> candidateEmails) {
        if (jobPrefix == null || jobPrefix.isBlank() || candidateEmails == null || candidateEmails.isEmpty()) {
            return List.of();
        }
        String prefix = jobPrefix.trim();
        List<String> emails = candidateEmails.stream()
                .filter(e -> e != null && !e.isBlank())
                .map(e -> e.trim().toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
        if (emails.isEmpty()) {
            return List.of();
        }
        List<CandidateJobAccessRow> out = new ArrayList<>(emails.size());
        for (String email : emails) {
            LearningEntitlement e = repository.findByCandidateEmailIgnoreCase(email).orElse(null);
            List<ResultVisibilityOverride> allOverrides = overrideRepository.findByCandidateEmailIgnoreCase(email);
            ResultVisibilityOverride ov = allOverrides.stream()
                    .filter(o -> prefix.equals(o.getJobPrefix()))
                    .findFirst()
                    .orElse(null);
            ResultVisibility base = allOverrides.isEmpty()
                    ? baseVisibility(e)
                    : new ResultVisibility(resultsVisibleByDefault, resultsVisibleByDefault, resultsVisibleByDefault,
                            resultsVisibleByDefault);
            Set<ResultLevel> effective = resolve(base, ov == null ? null
                    : new JobResultVisibility(prefix, null, ov.getShowL1(), ov.getShowL2(), ov.getShowL3(),
                            ov.getShowL4()));
            boolean learn = e != null && planOn(e, LearningTier.LEARN);
            boolean grow = e != null && planOn(e, LearningTier.GROW);
            boolean career = e != null && planOn(e, LearningTier.CAREER);
            LocalDateTime updatedAt = ov != null && ov.getUpdatedAt() != null
                    ? (e != null && e.getUpdatedAt() != null && e.getUpdatedAt().isAfter(ov.getUpdatedAt())
                            ? e.getUpdatedAt()
                            : ov.getUpdatedAt())
                    : (e != null ? e.getUpdatedAt() : null);
            String updatedBy = ov != null && ov.getUpdatedBy() != null
                    ? ov.getUpdatedBy()
                    : (e != null ? e.getUpdatedBy() : null);
            out.add(new CandidateJobAccessRow(email, learn, grow, career,
                    effective.contains(ResultLevel.L1), effective.contains(ResultLevel.L2),
                    effective.contains(ResultLevel.L3), effective.contains(ResultLevel.L4),
                    updatedBy, updatedAt));
        }
        return out;
    }

    /**
     * Releases/hides specific result levels for ONE job and/or enables/disables Learn, Grow, Career
     * for the selected candidates. Null fields remain unchanged; other jobs stay untouched.
     */
    @Transactional
    public BulkAccessResponse bulkUpdateForJob(BulkAccessRequest request, String staffEmail) {
        String prefix = request.jobPrefix().trim();
        boolean touchResults = request.showL1() != null || request.showL2() != null
                || request.showL3() != null || request.showL4() != null;
        boolean touchPlans = request.learnEnabled() != null || request.growEnabled() != null
                || request.careerEnabled() != null;
        if (!touchResults && !touchPlans) {
            throw new IllegalArgumentException("Select at least one result level or plan change to apply.");
        }
        List<String> emails = request.candidateEmails().stream()
                .filter(e -> e != null && !e.isBlank())
                .map(e -> e.trim().toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
        LocalDateTime now = LocalDateTime.now();
        int updated = 0;
        int skipped = 0;
        List<String> processed = new ArrayList<>();

        for (String email : emails) {
            if (usersRepository.findByEmail(email).isEmpty()) {
                skipped++;
                continue;
            }
            if (touchPlans) {
                LearningEntitlement e = repository.findByCandidateEmailIgnoreCase(email).orElseGet(() -> {
                    LearningEntitlement created = new LearningEntitlement();
                    created.setCandidateEmail(email);
                    created.setShowL1(resultsVisibleByDefault);
                    created.setShowL2(resultsVisibleByDefault);
                    created.setShowL3(resultsVisibleByDefault);
                    created.setShowL4(resultsVisibleByDefault);
                    created.setCreatedAt(now);
                    return created;
                });
                boolean learn = request.learnEnabled() != null ? request.learnEnabled() : planOn(e, LearningTier.LEARN);
                boolean grow = request.growEnabled() != null ? request.growEnabled() : planOn(e, LearningTier.GROW);
                boolean career = request.careerEnabled() != null ? request.careerEnabled()
                        : planOn(e, LearningTier.CAREER);
                e.setLearnEnabled(learn);
                e.setGrowEnabled(grow);
                e.setCareerEnabled(career);
                e.setTier(summaryTier(learn, grow, career));
                if (!learn && !grow && !career) {
                    e.setExpiresAt(null);
                }
                e.setUpdatedBy(staffEmail);
                e.setUpdatedAt(now);
                repository.save(e);
            }
            if (touchResults) {
                // Keep global flags off once results are managed per job via Release Results & Plans,
                // so other jobs never leak into /candidate/results unexpectedly.
                LearningEntitlement e = repository.findByCandidateEmailIgnoreCase(email).orElse(null);
                if (e != null && (Boolean.TRUE.equals(e.getShowL1()) || Boolean.TRUE.equals(e.getShowL2())
                        || Boolean.TRUE.equals(e.getShowL3()) || Boolean.TRUE.equals(e.getShowL4()))) {
                    e.setShowL1(resultsVisibleByDefault);
                    e.setShowL2(resultsVisibleByDefault);
                    e.setShowL3(resultsVisibleByDefault);
                    e.setShowL4(resultsVisibleByDefault);
                    e.setUpdatedBy(staffEmail);
                    e.setUpdatedAt(now);
                    repository.save(e);
                }
                ResultVisibilityOverride ov = overrideRepository
                        .findByCandidateEmailIgnoreCaseAndJobPrefix(email, prefix)
                        .orElseGet(() -> {
                            ResultVisibilityOverride created = new ResultVisibilityOverride();
                            created.setCandidateEmail(email);
                            created.setJobPrefix(prefix);
                            return created;
                        });
                if (request.showL1() != null) {
                    ov.setShowL1(request.showL1());
                }
                if (request.showL2() != null) {
                    ov.setShowL2(request.showL2());
                }
                if (request.showL3() != null) {
                    ov.setShowL3(request.showL3());
                }
                if (request.showL4() != null) {
                    ov.setShowL4(request.showL4());
                }
                ov.setUpdatedBy(staffEmail);
                ov.setUpdatedAt(now);
                overrideRepository.save(ov);
            }
            processed.add(email);
            updated++;
        }

        log.info("Bulk access update by {} for job {}: updated={}, skipped={}, L1={}, L2={}, L3={}, L4={}, learn={}, grow={}, career={}",
                staffEmail, prefix, updated, skipped, request.showL1(), request.showL2(), request.showL3(),
                request.showL4(), request.learnEnabled(), request.growEnabled(), request.careerEnabled());
        return new BulkAccessResponse(prefix, updated, skipped, jobAccessRows(prefix, processed));
    }

    private void replaceOverrides(String email, List<JobResultVisibility> requested, String staffEmail,
            LocalDateTime now) {
        Map<String, ResultVisibilityOverride> existing = overrideRepository.findByCandidateEmailIgnoreCase(email)
                .stream().collect(Collectors.toMap(ResultVisibilityOverride::getJobPrefix, o -> o, (a, b) -> a));
        Set<String> kept = new HashSet<>();
        List<ResultVisibilityOverride> toSave = new ArrayList<>();
        for (JobResultVisibility r : requested) {
            if (r.jobPrefix() == null || r.jobPrefix().isBlank()) {
                continue;
            }
            // An override that sets nothing is no override; keeping it would only clutter the drawer.
            if (r.l1() == null && r.l2() == null && r.l3() == null && r.l4() == null) {
                continue;
            }
            String prefix = r.jobPrefix().trim();
            kept.add(prefix);
            ResultVisibilityOverride o = existing.getOrDefault(prefix, new ResultVisibilityOverride());
            o.setCandidateEmail(email);
            o.setJobPrefix(prefix);
            o.setShowL1(r.l1());
            o.setShowL2(r.l2());
            o.setShowL3(r.l3());
            o.setShowL4(r.l4());
            o.setUpdatedBy(staffEmail);
            o.setUpdatedAt(now);
            toSave.add(o);
        }
        overrideRepository.saveAll(toSave);
        overrideRepository.deleteAll(
                existing.values().stream().filter(o -> !kept.contains(o.getJobPrefix())).toList());
    }

    // ── rules ─────────────────────────────────────────────────────────────

    static boolean isExpired(LearningEntitlement e) {
        return e.getExpiresAt() != null && e.getExpiresAt().isBefore(LocalDateTime.now());
    }

    /** A plan switch, falling back to the legacy cumulative tier when the switch was never set. */
    static boolean planOn(LearningEntitlement e, LearningTier plan) {
        if (plan == LearningTier.FREE) {
            return true;
        }
        if (isExpired(e)) {
            return false;
        }
        Boolean flag = switch (plan) {
            case LEARN -> e.getLearnEnabled();
            case GROW -> e.getGrowEnabled();
            case CAREER -> e.getCareerEnabled();
            case FREE -> Boolean.TRUE;
        };
        if (flag != null) {
            return flag;
        }
        LearningTier legacy = e.getTier() == null ? LearningTier.FREE : e.getTier();
        return legacy.includes(plan);
    }

    private ResultVisibility baseVisibility(LearningEntitlement e) {
        boolean d = resultsVisibleByDefault;
        if (e == null) {
            return new ResultVisibility(d, d, d, d);
        }
        return new ResultVisibility(pick(e.getShowL1(), d), pick(e.getShowL2(), d), pick(e.getShowL3(), d),
                pick(e.getShowL4(), d));
    }

    private static boolean pick(Boolean value, boolean fallback) {
        return value != null ? value : fallback;
    }

    static LearningTier summaryTier(boolean learn, boolean grow, boolean career) {
        if (career) {
            return LearningTier.CAREER;
        }
        if (grow) {
            return LearningTier.GROW;
        }
        return learn ? LearningTier.LEARN : LearningTier.FREE;
    }

    private EntitlementView toView(LearningEntitlement e) {
        boolean learn = planOn(e, LearningTier.LEARN);
        boolean grow = planOn(e, LearningTier.GROW);
        boolean career = planOn(e, LearningTier.CAREER);
        return new EntitlementView(e.getCandidateEmail(), summaryTier(learn, grow, career), learn, grow, career,
                e.getExpiresAt(), isExpired(e), e.getAdminNote(), e.getUpdatedBy(), e.getUpdatedAt(),
                baseVisibility(e));
    }

    private String describe(LearningEntitlement e) {
        ResultVisibility r = baseVisibility(e);
        return "learn=" + planOn(e, LearningTier.LEARN) + " grow=" + planOn(e, LearningTier.GROW) + " career="
                + planOn(e, LearningTier.CAREER) + " expires=" + e.getExpiresAt() + " L1=" + r.l1() + " L2=" + r.l2()
                + " L3=" + r.l3() + " L4=" + r.l4();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
