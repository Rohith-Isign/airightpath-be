package com.rightpath.controller;

import com.rightpath.dto.MobileCaptureDto;
import com.rightpath.dto.ProctoringCaptureImage;
import com.rightpath.service.MobileCaptureService;
import com.rightpath.service.impl.StrengthOutIntegrationService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/integrations/strengthout")
@RequiredArgsConstructor
public class StrengthOutIntegrationController {

    private final StrengthOutIntegrationService strengthOutIntegrationService;
    private final MobileCaptureService mobileCaptureService;

    @PostMapping("/move-candidate")
    @PreAuthorize("hasAnyAuthority('INTERVIEW_ASSIGN','ASSESSMENT_ASSIGN')")
    public ResponseEntity<Map<String, Object>> moveCandidate(@RequestBody MoveCandidateRequest request) {
        if (request.getScheduleId() != null) {
            return ResponseEntity.ok(strengthOutIntegrationService.moveScheduleToStrengthOut(request.getScheduleId()));
        }
        if ("L1_ASSESSMENT".equalsIgnoreCase(request.getRound())) {
            return ResponseEntity.ok(strengthOutIntegrationService.moveAssessmentToStrengthOut(request.getJobPrefix(), request.getEmail()));
        }
        return ResponseEntity.ok(strengthOutIntegrationService.moveCandidateToStrengthOut(request.getJobPrefix(), request.getEmail()));
    }

    @PostMapping("/move-candidates")
    @PreAuthorize("hasAnyAuthority('INTERVIEW_ASSIGN','ASSESSMENT_ASSIGN')")
    public ResponseEntity<Map<String, Object>> moveCandidatesBatch(@RequestBody MoveCandidatesBatchRequest request) {
        return ResponseEntity.ok(strengthOutIntegrationService.moveCandidatesBatch(
                request.getJobPrefix(),
                request.getEmails(),
                request.getScheduleIds(),
                request.getRound()
        ));
    }

    @GetMapping("/recordings/{scheduleId}")
    public ResponseEntity<Map<String, Object>> getRecordingForStrengthOut(
            @PathVariable Long scheduleId,
            @RequestHeader(value = "X-RightPath-Key", required = false) String apiKey,
            @RequestParam(defaultValue = "camera") String kind,
            @RequestParam(defaultValue = "inline") String disposition,
            @RequestParam(defaultValue = "0") int part) {

        verifyServiceOrAdmin(apiKey);
        return ResponseEntity.ok(strengthOutIntegrationService.getRecordingLinkForStrengthOut(scheduleId, kind, disposition, part));
    }

    @GetMapping("/mobile-captures/{scheduleId}")
    public ResponseEntity<List<MobileCaptureDto>> getMobileCapturesForStrengthOut(
            @PathVariable Long scheduleId,
            @RequestHeader(value = "X-RightPath-Key", required = false) String apiKey) {

        verifyServiceOrAdmin(apiKey);
        return ResponseEntity.ok(mobileCaptureService.list(scheduleId));
    }

    @GetMapping("/mobile-captures/image/{captureId}")
    public ResponseEntity<byte[]> getMobileCaptureImageForStrengthOut(
            @PathVariable Long captureId,
            @RequestHeader(value = "X-RightPath-Key", required = false) String apiKey) {

        verifyServiceOrAdmin(apiKey);
        ProctoringCaptureImage image = mobileCaptureService.loadImage(captureId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + image.fileName() + "\"")
                .body(image.bytes());
    }

    private void verifyServiceOrAdmin(String apiKey) {
        if (strengthOutIntegrationService.isValidIntegrationKey(apiKey)) {
            return;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
                .anyMatch(a -> "INTERVIEW_ASSIGN".equals(a.getAuthority()))) {
            return;
        }
        throw new AccessDeniedException("Unauthorized StrengthOut integration request.");
    }

    @Data
    public static class MoveCandidateRequest {
        private Long scheduleId;
        private String jobPrefix;
        private String email;
        private String round;
    }

    @Data
    public static class MoveCandidatesBatchRequest {
        private String jobPrefix;
        private List<String> emails;
        private List<Long> scheduleIds;
        private String round;
    }
}
