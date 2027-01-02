package com.rightpath.controller;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.rightpath.dto.learning.LearningDtos.AccessPreview;
import com.rightpath.dto.learning.LearningDtos.AccessPreviewRequest;
import com.rightpath.dto.learning.LearningDtos.BulkAccessRequest;
import com.rightpath.dto.learning.LearningDtos.BulkAccessResponse;
import com.rightpath.dto.learning.LearningDtos.CandidateAccessUpdate;
import com.rightpath.dto.learning.LearningDtos.CandidateAccessView;
import com.rightpath.dto.learning.LearningDtos.CandidateJobAccessRow;
import com.rightpath.dto.learning.LearningDtos.JobAccessLookupRequest;
import com.rightpath.dto.learning.LearningDtos.AdminCandidateLearningSummary;
import com.rightpath.dto.learning.LearningDtos.GrammarProgressView;
import com.rightpath.dto.learning.LearningDtos.GrowTrackerView;
import com.rightpath.dto.learning.LearningDtos.LearningUpdateReviewRequest;
import com.rightpath.dto.learning.LearningDtos.LearningUpdateView;
import com.rightpath.dto.learning.LearningDtos.SupportRequestUpdate;
import com.rightpath.dto.learning.LearningDtos.SupportRequestView;
import com.rightpath.dto.learning.LearningOverviewDtos.LearnerRow;
import com.rightpath.service.learning.CareerService;
import com.rightpath.service.learning.CandidateAccessAdminService;
import com.rightpath.service.learning.GrowPersistenceService;
import com.rightpath.service.learning.GrowTrackerService;
import com.rightpath.service.learning.LearningEntitlementService;
import com.rightpath.service.learning.LearningOverviewService;
import com.rightpath.service.learning.LearningTrackingService;
import com.rightpath.service.learning.LearningUpdateService;

import jakarta.validation.Valid;

/**
 * Staff side of the learning platform, reached from User Management: set a
 * candidate's result visibility (L1-L4) and plans (Learn, Grow, Career), preview
 * what they will see, and work the career support requests they raise.
 * Every change is logged with the staff member who made it.
 */
@RestController
@RequestMapping("/api/learning/admin")
@PreAuthorize("hasAuthority('LEARNING_MANAGE')")
public class LearningAdminController {

    private final CandidateAccessAdminService access;
    private final LearningEntitlementService entitlements;
    private final CareerService career;
    private final LearningTrackingService tracking;
    private final LearningUpdateService updates;
    private final LearningOverviewService overview;
    private final GrowTrackerService growTracker;
    private final GrowPersistenceService growPersistence;

    public LearningAdminController(CandidateAccessAdminService access, LearningEntitlementService entitlements,
            CareerService career, LearningTrackingService tracking, LearningUpdateService updates,
            LearningOverviewService overview, GrowTrackerService growTracker,
            GrowPersistenceService growPersistence) {
        this.access = access;
        this.entitlements = entitlements;
        this.career = career;
        this.tracking = tracking;
        this.updates = updates;
        this.overview = overview;
        this.growTracker = growTracker;
        this.growPersistence = growPersistence;
    }

    /** The Manage Access drawer: L1-L4 result visibility, per-job overrides, and the Learn / Grow / Career plans. */
    @GetMapping("/access")
    public CandidateAccessView access(@RequestParam String email) {
        return access.view(email);
    }

    @PutMapping("/access")
    public CandidateAccessView updateAccess(@RequestParam String email,
            @Valid @RequestBody CandidateAccessUpdate request, Authentication auth) {
        return access.update(email, request, auth.getName());
    }

    /** What the candidate would see for one job with these (unsaved) settings. Writes nothing. */
    @PostMapping("/access/preview")
    public AccessPreview preview(@RequestParam String email, @Valid @RequestBody AccessPreviewRequest request) {
        return access.preview(email, request);
    }

    /** Effective result visibility for one job and plan switches for a batch of candidates. */
    @PostMapping("/access/by-job")
    public List<CandidateJobAccessRow> accessByJob(@Valid @RequestBody JobAccessLookupRequest request) {
        return entitlements.jobAccessRows(request.jobPrefix(), request.candidateEmails());
    }

    /** Bulk release/hide L1-L4 results for ONE job and/or enable/disable Learn, Grow, Career for selected candidates. */
    @PostMapping("/access/bulk")
    public BulkAccessResponse bulkUpdateAccess(@Valid @RequestBody BulkAccessRequest request, Authentication auth) {
        return entitlements.bulkUpdateForJob(request, auth.getName());
    }

    /** Every learner and their progress on each job, on one page. */
    @GetMapping("/learners")
    public List<LearnerRow> learners() {
        return overview.learners();
    }

    /** Candidate learning progress, per-skill mastery & MCQ scores, and daily learning/assessment log. */
    @GetMapping("/progress")
    public List<AdminCandidateLearningSummary> candidateProgress(@RequestParam String email,
            @RequestParam(required = false) String jobPrefix) {
        return tracking.candidateProgress(email, jobPrefix);
    }

    /** Persisted Grow Course Tracker records (objectives, session tasks, pause, subtask completion). */
    @GetMapping("/grow-tracker")
    public List<GrowTrackerView> candidateGrowTracker(@RequestParam String email,
            @RequestParam(required = false) Long planId) {
        return growTracker.listForAdmin(email, planId);
    }

    /** Persisted Grammar Studio progress for a candidate. */
    @GetMapping("/grammar-progress")
    public GrammarProgressView candidateGrammarProgress(@RequestParam String email) {
        return growPersistence.grammarForAdmin(email);
    }

    /** Daily and weekly learning updates submitted by a candidate. */
    @GetMapping("/updates")
    public List<LearningUpdateView> candidateUpdates(@RequestParam String email,
            @RequestParam(required = false) String jobPrefix) {
        return updates.listForAdmin(email, jobPrefix);
    }

    @PatchMapping("/updates/{updateKey}/review")
    public LearningUpdateView reviewUpdate(@PathVariable String updateKey,
            @Valid @RequestBody LearningUpdateReviewRequest request, Authentication auth) {
        return updates.review(updateKey, request, auth.getName());
    }

    @GetMapping("/support")
    public List<SupportRequestView> supportQueue(@RequestParam(required = false) String email,
            @RequestParam(required = false) String status) {
        return career.supportQueue(email, status);
    }

    @PatchMapping("/support/{id}")
    public SupportRequestView updateSupport(@PathVariable Long id, @Valid @RequestBody SupportRequestUpdate request,
            Authentication auth) {
        return career.updateSupportRequest(id, request, auth.getName());
    }
}
