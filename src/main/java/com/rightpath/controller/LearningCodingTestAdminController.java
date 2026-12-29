package com.rightpath.controller;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import com.rightpath.dto.learning.CodingTestDtos.AssignRequest;
import com.rightpath.dto.learning.CodingTestDtos.AssignResult;
import com.rightpath.dto.learning.CodingTestDtos.AssignedTest;
import com.rightpath.dto.learning.CodingTestDtos.ResultView;
import com.rightpath.service.EmailService;
import com.rightpath.service.learning.coding.LearningCodingTestService;
import com.rightpath.util.BusinessSchedule;

import jakarta.validation.Valid;

/** User Management → Manage Access: assigning weekly and final coding tests, and their results. */
@RestController
@RequestMapping("/api/learning/admin/coding-tests")
@PreAuthorize("hasAuthority('LEARNING_MANAGE')")
public class LearningCodingTestAdminController {

    private static final Logger log = LoggerFactory.getLogger(LearningCodingTestAdminController.class);

    private final LearningCodingTestService tests;
    private final EmailService email;
    private final BusinessSchedule schedule;

    public LearningCodingTestAdminController(LearningCodingTestService tests, EmailService email,
            BusinessSchedule schedule) {
        this.tests = tests;
        this.email = email;
        this.schedule = schedule;
    }

    @GetMapping
    public List<AssignedTest> assigned(@RequestParam("email") String candidateEmail) {
        return tests.assigned(candidateEmail);
    }

    @PostMapping
    public AssignResult assign(@RequestParam("email") String candidateEmail, @Valid @RequestBody AssignRequest request,
            Authentication auth) {
        AssignedTest assigned = tests.assign(candidateEmail, request, auth.getName());
        return new AssignResult(assigned, tell(candidateEmail, assigned));
    }

    /** A finished or missed test, given to the candidate again with the same questions. */
    @PostMapping("/{id}/assign-again")
    public AssignResult reassign(@PathVariable String id, Authentication auth) {
        AssignedTest assigned = tests.reassign(id, auth.getName());
        return new AssignResult(assigned, tell(tests.candidateOf(assigned.test().id()), assigned));
    }

    /** One finished test: questions, the candidate's code and the marks. */
    @GetMapping("/{id}/result")
    public ResultView result(@PathVariable String id) {
        return tests.resultForAdmin(id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unassign(@PathVariable String id) {
        tests.unassign(id);
    }

    /** As with L1, an email that cannot be sent does not undo the assignment; the admin is told instead. */
    private boolean tell(String candidateEmail, AssignedTest assigned) {
        var test = assigned.test();
        String name = "WEEKLY".equals(test.kind()) ? "Weekly coding test" : "Final coding test";
        StringBuilder body = new StringBuilder("<p>Hello,</p><p>A <b>").append(name)
                .append("</b> has been assigned to you for ").append(HtmlUtils.htmlEscape(test.jobPrefix()))
                .append(".</p><ul><li>").append(test.questionCount()).append(" coding questions, ")
                .append(test.durationMinutes()).append(" minutes</li>");
        if (test.opensAt() != null) {
            body.append("<li>Opens: ").append(schedule.format(test.opensAt())).append("</li>");
        }
        if (test.dueAt() != null) {
            body.append("<li>Start before: ").append(schedule.format(test.dueAt())).append("</li>");
        }
        body.append("</ul><p>The test is proctored: use a laptop or desktop with a webcam, and do not switch tabs.</p>")
                .append("<p>To take it, sign in to RightPath and open Learn, then My interview roadmap.</p>");
        try {
            email.sendHtmlEmail(candidateEmail, name + " assigned", body.toString());
            return true;
        } catch (RuntimeException e) {
            log.warn("Coding test {} assigned, but the email failed: {}", test.id(), e.getMessage());
            return false;
        }
    }
}
