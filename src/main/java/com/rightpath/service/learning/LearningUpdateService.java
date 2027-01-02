package com.rightpath.service.learning;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rightpath.dto.learning.LearningDtos.LearningUpdateRequest;
import com.rightpath.dto.learning.LearningDtos.LearningUpdateReviewRequest;
import com.rightpath.dto.learning.LearningDtos.LearningUpdateView;
import com.rightpath.entity.learning.LearningUpdate;
import com.rightpath.enums.LearningTier;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.learning.LearningUpdateRepository;

/**
 * Manages candidate daily and weekly learning updates during training.
 *
 * <ul>
 *   <li>Only eligible candidates ({@link LearningTier#LEARN}) can submit, edit,
 *       delete, or view their learning update history.</li>
 *   <li>Every candidate operation is scoped strictly to the signed-in email;
 *       staff access goes through {@link #listForAdmin} and {@link #review}.</li>
 * </ul>
 */
@Service
public class LearningUpdateService {

    private static final Logger log = LoggerFactory.getLogger(LearningUpdateService.class);
    private static final double MAX_DAILY_HOURS = 24.0;
    private static final double MAX_WEEKLY_HOURS = 168.0;

    private final LearningUpdateRepository repository;
    private final LearningEntitlementService entitlements;

    public LearningUpdateService(LearningUpdateRepository repository,
            LearningEntitlementService entitlements) {
        this.repository = repository;
        this.entitlements = entitlements;
    }

    @Transactional(readOnly = true)
    public List<LearningUpdateView> listMine(String email, String jobPrefix, String cadence) {
        entitlements.require(email, LearningTier.LEARN);
        String normCadence = normalizeOptionalCadence(cadence);
        List<LearningUpdate> rows = (jobPrefix != null && !jobPrefix.isBlank())
                ? repository.findByCandidateEmailIgnoreCaseAndJobPrefixOrderByPeriodDateDescCreatedAtDesc(
                        email, jobPrefix.trim())
                : repository.findByCandidateEmailIgnoreCaseOrderByPeriodDateDescCreatedAtDesc(email);
        return rows.stream()
                .filter(u -> normCadence == null || normCadence.equalsIgnoreCase(u.getCadence()))
                .map(this::toView)
                .toList();
    }

    @Transactional
    public LearningUpdateView create(String email, LearningUpdateRequest request) {
        entitlements.require(email, LearningTier.LEARN);
        String cadence = normalizeRequiredCadence(request.cadence());
        LocalDate periodDate = validatePeriodDate(request.periodDate());
        Double hours = validateHours(request.hoursSpent(), cadence);
        Integer confidence = validateConfidence(request.confidenceLevel());
        String topics = requireText(request.topicsCovered(), "Topics covered");
        String nextSteps = requireText(request.nextSteps(), "Next steps");
        String challenges = blankToNull(request.challenges());
        String jobPrefix = blankToNull(request.jobPrefix());

        LocalDateTime now = LocalDateTime.now();
        LearningUpdate row = new LearningUpdate();
        row.setUpdateKey(UUID.randomUUID().toString());
        row.setCandidateEmail(email.trim().toLowerCase(Locale.ROOT));
        row.setJobPrefix(jobPrefix);
        row.setCadence(cadence);
        row.setPeriodDate(periodDate);
        row.setTopicsCovered(topics);
        row.setChallenges(challenges);
        row.setNextSteps(nextSteps);
        row.setHoursSpent(hours);
        row.setConfidenceLevel(confidence);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        return toView(repository.save(row));
    }

    @Transactional
    public LearningUpdateView update(String email, String updateKey, LearningUpdateRequest request) {
        entitlements.require(email, LearningTier.LEARN);
        LearningUpdate row = repository.findByUpdateKeyAndCandidateEmailIgnoreCase(updateKey, email)
                .orElseThrow(() -> new ResourceNotFoundException("Learning update not found"));

        String cadence = normalizeRequiredCadence(request.cadence());
        LocalDate periodDate = validatePeriodDate(request.periodDate());
        row.setCadence(cadence);
        row.setPeriodDate(periodDate);
        row.setJobPrefix(blankToNull(request.jobPrefix()));
        row.setTopicsCovered(requireText(request.topicsCovered(), "Topics covered"));
        row.setChallenges(blankToNull(request.challenges()));
        row.setNextSteps(requireText(request.nextSteps(), "Next steps"));
        row.setHoursSpent(validateHours(request.hoursSpent(), cadence));
        row.setConfidenceLevel(validateConfidence(request.confidenceLevel()));
        row.setUpdatedAt(LocalDateTime.now());
        return toView(repository.save(row));
    }

    @Transactional
    public void delete(String email, String updateKey) {
        entitlements.require(email, LearningTier.LEARN);
        LearningUpdate row = repository.findByUpdateKeyAndCandidateEmailIgnoreCase(updateKey, email)
                .orElseThrow(() -> new ResourceNotFoundException("Learning update not found"));
        repository.delete(row);
    }

    // ── Staff / Admin side ────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<LearningUpdateView> listForAdmin(String candidateEmail, String jobPrefix) {
        List<LearningUpdate> rows = (jobPrefix != null && !jobPrefix.isBlank())
                ? repository.findByCandidateEmailIgnoreCaseAndJobPrefixOrderByPeriodDateDescCreatedAtDesc(
                        candidateEmail, jobPrefix.trim())
                : repository.findByCandidateEmailIgnoreCaseOrderByPeriodDateDescCreatedAtDesc(candidateEmail);
        return rows.stream().map(this::toView).toList();
    }

    @Transactional
    public LearningUpdateView review(String updateKey, LearningUpdateReviewRequest request, String staffEmail) {
        LearningUpdate row = repository.findByUpdateKey(updateKey)
                .orElseThrow(() -> new ResourceNotFoundException("Learning update not found"));
        row.setReviewerNote(requireText(request.reviewerNote(), "Feedback note"));
        row.setReviewedBy(staffEmail);
        row.setReviewedAt(LocalDateTime.now());
        row.setUpdatedAt(LocalDateTime.now());
        log.info("Learning update {} reviewed by {}", updateKey, staffEmail);
        return toView(repository.save(row));
    }

    // ── Validation & mapping ──────────────────────────────────────────────

    private String normalizeRequiredCadence(String raw) {
        String val = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!LearningUpdate.CADENCE_DAILY.equals(val) && !LearningUpdate.CADENCE_WEEKLY.equals(val)) {
            throw new IllegalArgumentException("Cadence must be DAILY or WEEKLY");
        }
        return val;
    }

    private String normalizeOptionalCadence(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return normalizeRequiredCadence(raw);
    }

    private LocalDate validatePeriodDate(LocalDate raw) {
        LocalDate date = raw == null ? LocalDate.now() : raw;
        if (date.isAfter(LocalDate.now().plusDays(1))) {
            throw new IllegalArgumentException("Update date cannot be in the future");
        }
        return date;
    }

    private Double validateHours(Double hours, String cadence) {
        if (hours == null) {
            return null;
        }
        if (Double.isNaN(hours) || Double.isInfinite(hours) || hours < 0) {
            throw new IllegalArgumentException("Hours spent must be a positive number");
        }
        double max = LearningUpdate.CADENCE_DAILY.equals(cadence) ? MAX_DAILY_HOURS : MAX_WEEKLY_HOURS;
        if (hours > max) {
            throw new IllegalArgumentException(
                    "Hours spent cannot exceed " + (int) max + " for a " + cadence.toLowerCase(Locale.ROOT) + " update");
        }
        return Math.round(hours * 100.0) / 100.0;
    }

    private Integer validateConfidence(Integer confidence) {
        if (confidence == null) {
            return null;
        }
        if (confidence < 1 || confidence > 5) {
            throw new IllegalArgumentException("Confidence level must be between 1 and 5");
        }
        return confidence;
    }

    private String requireText(String raw, String field) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return raw.trim();
    }

    private String blankToNull(String raw) {
        return raw == null || raw.trim().isEmpty() ? null : raw.trim();
    }

    private LearningUpdateView toView(LearningUpdate u) {
        return new LearningUpdateView(
                u.getUpdateKey(),
                u.getCandidateEmail(),
                u.getJobPrefix(),
                u.getCadence(),
                u.getPeriodDate(),
                u.getTopicsCovered(),
                u.getChallenges(),
                u.getNextSteps(),
                u.getHoursSpent(),
                u.getConfidenceLevel(),
                u.getReviewerNote(),
                u.getReviewedBy(),
                u.getReviewedAt(),
                u.getCreatedAt(),
                u.getUpdatedAt());
    }
}
