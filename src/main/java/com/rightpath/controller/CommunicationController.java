package com.rightpath.controller;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.rightpath.dto.learning.CommunicationDtos.AttemptSummary;
import com.rightpath.dto.learning.CommunicationDtos.AttemptView;
import com.rightpath.dto.learning.CommunicationDtos.CommunicationHome;
import com.rightpath.dto.learning.CommunicationDtos.StartRequest;
import com.rightpath.dto.learning.CommunicationDtos.SubmitRequest;
import com.rightpath.service.learning.communication.CommunicationService;

import jakarta.validation.Valid;

/**
 * Grow → Communication skills (Grow plan): progress, Listening, Speaking,
 * Reading, Writing, Assessments and Exams. Every call acts on the signed-in
 * candidate's own attempts only.
 */
@RestController
@RequestMapping("/api/learning/communication")
@PreAuthorize("hasAuthority('LEARNING_USE')")
public class CommunicationController {

    private final CommunicationService communication;

    public CommunicationController(CommunicationService communication) {
        this.communication = communication;
    }

    @GetMapping
    public CommunicationHome home(Authentication auth) {
        return communication.home(auth.getName());
    }

    @GetMapping("/attempts")
    public List<AttemptSummary> history(@RequestParam(required = false) String skill, Authentication auth) {
        return communication.history(auth.getName(), skill);
    }

    /** Writes a fresh exercise; can take up to a minute (AI). */
    @PostMapping("/attempts")
    public AttemptView start(@Valid @RequestBody StartRequest request, Authentication auth) {
        return communication.start(auth.getName(), request);
    }

    @GetMapping("/attempts/{id}")
    public AttemptView attempt(@PathVariable String id, Authentication auth) {
        return communication.attempt(auth.getName(), id);
    }

    @PostMapping("/attempts/{id}/submit")
    public AttemptView submit(@PathVariable String id, @Valid @RequestBody SubmitRequest request,
            Authentication auth) {
        return communication.submit(auth.getName(), id, request);
    }
}
