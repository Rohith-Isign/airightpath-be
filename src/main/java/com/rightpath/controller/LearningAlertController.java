package com.rightpath.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.rightpath.dto.learning.LearningOverviewDtos.LearningAlert;
import com.rightpath.service.learning.LearningAlertService;

/** The candidate's own learning alerts, for the bell. */
@RestController
@RequestMapping("/api/learning/alerts")
@PreAuthorize("hasAuthority('LEARNING_USE')")
public class LearningAlertController {

    private final LearningAlertService alerts;

    public LearningAlertController(LearningAlertService alerts) {
        this.alerts = alerts;
    }

    @GetMapping
    public List<LearningAlert> mine(Authentication auth) {
        return alerts.alerts(auth.getName());
    }

    @PostMapping("/seen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void seen(Authentication auth) {
        alerts.seen(auth.getName());
    }
}
