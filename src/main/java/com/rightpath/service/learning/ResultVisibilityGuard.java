package com.rightpath.service.learning;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import com.rightpath.dto.CandidateInterviewScheduleDTO;
import com.rightpath.enums.InterviewRound;
import com.rightpath.enums.ResultLevel;
import com.rightpath.exceptions.ResultNotReleasedException;

/**
 * The check every candidate-facing result endpoint outside the learning
 * platform goes through: interview evaluations, the candidate's interview list,
 * L1 assessment results and coding submissions.
 *
 * <p>Business rules:</p>
 * <ul>
 *   <li><b>Staff see everything.</b> A caller with
 *       {@value #STAFF_AUTHORITY} (administrators reviewing results) is never
 *       limited by what has been released to the candidate.</li>
 *   <li><b>A candidate sees only their own results</b> — several of these
 *       endpoints took an email or id without checking it belonged to the caller.</li>
 *   <li><b>…and only levels released to them.</b> A withheld level is refused
 *       outright where it is asked for by itself (403 RESULT_NOT_RELEASED), and
 *       blanked where it sits in a list, so the score, report and feedback never
 *       leave the server.</li>
 * </ul>
 */
@Component
public class ResultVisibilityGuard {

    /** Held by administrators who review every candidate's results; never by candidates. */
    public static final String STAFF_AUTHORITY = "JOB_APPLICATION_READ_ALL";

    private final LearningEntitlementService entitlements;

    public ResultVisibilityGuard(LearningEntitlementService entitlements) {
        this.entitlements = entitlements;
    }

    public boolean isStaff(Authentication auth) {
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> STAFF_AUTHORITY.equals(a.getAuthority()));
    }

    /** Staff only: endpoints that list many candidates' results, or have no job to check visibility against. */
    public void requireStaff(Authentication auth) {
        if (!isStaff(auth)) {
            throw new AccessDeniedException("Only the hiring team can see these results.");
        }
    }

    /** Staff, or the candidate the data belongs to. */
    public void requireSelfOrStaff(Authentication auth, String email) {
        if (isStaff(auth)) {
            return;
        }
        if (auth == null || email == null || !email.equalsIgnoreCase(auth.getName())) {
            throw new AccessDeniedException("You can only see your own results.");
        }
    }

    /** Staff, or the owning candidate when the level has been released to them for this job. */
    public void requireVisible(Authentication auth, String email, String jobPrefix, ResultLevel level) {
        requireSelfOrStaff(auth, email);
        if (!isStaff(auth) && !entitlements.isVisible(email, jobPrefix, level)) {
            throw new ResultNotReleasedException(level);
        }
    }

    /**
     * Blanks a withheld interview in a candidate's own list: the row stays (the
     * candidate knows they sat it) but its score, outcome, report and feedback
     * are removed.
     */
    public CandidateInterviewScheduleDTO redactIfHidden(Authentication auth, CandidateInterviewScheduleDTO dto) {
        if (isStaff(auth)) {
            return dto;
        }
        ResultLevel level = ResultLevel.of(roundOf(dto.getRound()));
        if (entitlements.isVisible(dto.getEmail(), dto.getJobPrefix(), level)) {
            return dto;
        }
        dto.setEvaluationJson(null);
        dto.setEvaluation(null);
        dto.setInterviewResult(null);
        dto.setOverriddenResult(null);
        dto.setSummaryReferences(null);
        dto.setNeedsHumanReview(false);
        return dto;
    }

    private static InterviewRound roundOf(String round) {
        if (round == null) {
            return null;
        }
        try {
            return InterviewRound.valueOf(round);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
