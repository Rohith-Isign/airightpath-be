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
import com.rightpath.dto.learning.LearningDtos.CandidateAccessUpdate;
import com.rightpath.dto.learning.LearningDtos.CandidateAccessView;
import com.rightpath.dto.learning.LearningDtos.AdminCandidateLearningSummary;
import com.rightpath.dto.learning.LearningDtos.LearningUpdateReviewRequest;
import com.rightpath.dto.learning.LearningDtos.LearningUpdateView;
import com.rightpath.dto.learning.LearningDtos.SupportRequestUpdate;
import com.rightpath.dto.learning.LearningDtos.SupportRequestView;
import com.rightpath.service.learning.CareerService;
import com.rightpath.service.learning.CandidateAccessAdminService;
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
    private final CareerService career;
    private final LearningTrackingService tracking;
    private final LearningUpdateService updates;

    public LearningAdminController(CandidateAccessAdminService access, CareerService career,
            LearningTrackingService tracking, LearningUpdateService updates) {
        this.access = access;
        this.career = career;
        this.tracking = tracking;
        this.updates = updates;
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

    /** Candidate learning progress, per-skill mastery & MCQ scores, and daily learning/assessment log. */
    @GetMapping("/progress")
    public List<AdminCandidateLearningSummary> candidateProgress(@RequestParam String email,
            @RequestParam(required = false) String jobPrefix) {
        return tracking.candidateProgress(email, jobPrefix);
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
