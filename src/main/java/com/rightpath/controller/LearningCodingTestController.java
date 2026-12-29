package com.rightpath.controller;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.rightpath.dto.CodeSubmissionResponseDTO;
import com.rightpath.dto.learning.CodingTestDtos.AttemptView;
import com.rightpath.dto.learning.CodingTestDtos.PaperView;
import com.rightpath.dto.learning.CodingTestDtos.ResultView;
import com.rightpath.dto.learning.CodingTestDtos.RunRequest;
import com.rightpath.dto.learning.CodingTestDtos.StartRequest;
import com.rightpath.dto.learning.CodingTestDtos.SubmitRequest;
import com.rightpath.dto.learning.CodingTestDtos.Summary;
import com.rightpath.service.ExamSessionLock;
import com.rightpath.service.learning.coding.LearningCodingTestService;

import jakarta.validation.Valid;

/** Proctored coding tests (practice, weekly, final) on the candidate's own roadmap. No endpoint takes an email. */
@RestController
@RequestMapping("/api/learning/coding-tests")
@PreAuthorize("hasAuthority('LEARNING_USE')")
public class LearningCodingTestController {

    private final LearningCodingTestService tests;

    public LearningCodingTestController(LearningCodingTestService tests) {
        this.tests = tests;
    }

    @GetMapping
    public Summary summary(@RequestParam String jobPrefix, Authentication auth) {
        return tests.summary(auth.getName(), jobPrefix);
    }

    /** Finished tests on every job, newest first. */
    @GetMapping("/results")
    public List<AttemptView> results(Authentication auth) {
        return tests.results(auth.getName());
    }

    @GetMapping("/{id}/result")
    public ResultView result(@PathVariable String id, Authentication auth) {
        return tests.result(auth.getName(), id);
    }

    @PostMapping("/start")
    public AttemptView start(@Valid @RequestBody StartRequest request, Authentication auth) {
        return tests.start(auth.getName(), request.jobPrefix(), request.kind(), request.topic());
    }

    /** Practice only: the same questions again, with the code kept, until every test case passes. */
    @PostMapping("/{id}/retry")
    public AttemptView retry(@PathVariable String id, Authentication auth) {
        return tests.retry(auth.getName(), id);
    }

    @PostMapping("/{id}/begin")
    public PaperView begin(@PathVariable String id, Authentication auth) {
        return tests.begin(auth.getName(), id);
    }

    @PostMapping("/{id}/run")
    public CodeSubmissionResponseDTO run(@PathVariable String id, @Valid @RequestBody RunRequest request,
            Authentication auth) {
        return tests.run(auth.getName(), id, request);
    }

    @PostMapping("/{id}/submit")
    public AttemptView submit(@PathVariable String id, @Valid @RequestBody SubmitRequest request,
            Authentication auth) {
        return tests.submit(auth.getName(), id, request);
    }

    @PostMapping("/{id}/session/heartbeat")
    public ResponseEntity<?> heartbeat(@PathVariable String id, @RequestParam String sessionId, Authentication auth) {
        return tests.heartbeat(auth.getName(), id, sessionId) ? ResponseEntity.ok().build()
                : ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ExamSessionLock.OPEN_ELSEWHERE));
    }

    @PostMapping("/{id}/session/release")
    public ResponseEntity<?> release(@PathVariable String id, @RequestParam String sessionId, Authentication auth) {
        tests.release(auth.getName(), id, sessionId);
        return ResponseEntity.ok().build();
    }
}
