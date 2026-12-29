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

import com.rightpath.dto.learning.PracticeDtos.CodeRunRequest;
import com.rightpath.dto.learning.PracticeDtos.SkillLink;
import com.rightpath.dto.learning.PracticeDtos.SkillLinksRequest;
import com.rightpath.dto.learning.PracticeDtos.CodeRunResult;
import com.rightpath.dto.learning.PracticeDtos.CodeSubmitRequest;
import com.rightpath.dto.learning.PracticeDtos.HubView;
import com.rightpath.dto.learning.PracticeDtos.ItemView;
import com.rightpath.dto.learning.PracticeDtos.LessonView;
import com.rightpath.dto.learning.PracticeDtos.PlaygroundRequest;
import com.rightpath.dto.learning.PracticeDtos.PlaygroundResult;
import com.rightpath.dto.learning.PracticeDtos.McqAnswerRequest;
import com.rightpath.dto.learning.PracticeDtos.McqAnswerResult;
import com.rightpath.dto.learning.PracticeDtos.MistakeView;
import com.rightpath.dto.learning.PracticeDtos.SubjectView;
import com.rightpath.dto.learning.PracticeDtos.TopicRow;
import com.rightpath.service.learning.practice.PracticeService;

import jakarta.validation.Valid;

/**
 * The practice hub: subjects, topic paths, MCQs and coding problems, streaks and badges.
 *
 * <p>{@code LEARNING_USE} says the caller is a candidate on their own learning
 * profile; the service checks the Learn plan. Every call is scoped to
 * {@code authentication.getName()}; no endpoint takes a candidate email.</p>
 */
@RestController
@RequestMapping("/api/learning/practice-hub")
@PreAuthorize("hasAuthority('LEARNING_USE')")
public class PracticeController {

    private final PracticeService practice;

    public PracticeController(PracticeService practice) {
        this.practice = practice;
    }

    /** Dashboard: stats, streak, badges, what to do next, subjects. */
    @GetMapping
    public HubView hub(Authentication auth) {
        return practice.hub(auth.getName());
    }

    /** One subject's path, Basic → Advanced, with the questions opened so far. */
    @GetMapping("/subjects/{subjectKey}")
    public SubjectView subject(@PathVariable String subjectKey, Authentication auth) {
        return practice.subject(auth.getName(), subjectKey);
    }

    /** Opens a topic (writing its first set if needed), or with more=true adds a harder set. */
    @PostMapping("/subjects/{subjectKey}/topics/{topicKey}/open")
    public TopicRow openTopic(@PathVariable String subjectKey, @PathVariable String topicKey,
            @RequestParam(defaultValue = "false") boolean more, Authentication auth) {
        return practice.openTopic(auth.getName(), subjectKey, topicKey, more);
    }

    /** The topic's tutorial chapter (written once, shared by every candidate). */
    @GetMapping("/subjects/{subjectKey}/topics/{topicKey}/lesson")
    public LessonView lesson(@PathVariable String subjectKey, @PathVariable String topicKey, Authentication auth) {
        return practice.lesson(auth.getName(), subjectKey, topicKey);
    }

    /** "Try it yourself": run a snippet once. Not graded, nothing stored. */
    /** For the interview roadmap: each weak skill's tutorial and the chapters to cover most. */
    @PostMapping("/skill-links")
    public List<SkillLink> skillLinks(
            @Valid @RequestBody SkillLinksRequest request, Authentication auth) {
        return practice.skillLinks(auth.getName(), request);
    }

    @PostMapping("/playground")
    public PlaygroundResult playground(@Valid @RequestBody PlaygroundRequest request, Authentication auth) {
        return practice.playground(auth.getName(), request);
    }

    /** Every MCQ answered wrong, to revise. */
    @GetMapping("/mistakes")
    public List<MistakeView> mistakes(Authentication auth) {
        return practice.mistakes(auth.getName());
    }

    @GetMapping("/items/{itemId}")
    public ItemView item(@PathVariable String itemId, Authentication auth) {
        return practice.item(auth.getName(), itemId);
    }

    @PostMapping("/items/{itemId}/answer")
    public McqAnswerResult answer(@PathVariable String itemId, @Valid @RequestBody McqAnswerRequest request,
            Authentication auth) {
        return practice.answerMcq(auth.getName(), itemId, request.selectedIndex());
    }

    /** Runs code on the samples or custom input. Not graded. */
    @PostMapping("/items/{itemId}/run")
    public CodeRunResult run(@PathVariable String itemId, @Valid @RequestBody CodeRunRequest request,
            Authentication auth) {
        return practice.run(auth.getName(), itemId, request);
    }

    /** Graded submission against the samples and hidden tests. */
    @PostMapping("/items/{itemId}/submit")
    public CodeRunResult submit(@PathVariable String itemId, @Valid @RequestBody CodeSubmitRequest request,
            Authentication auth) {
        return practice.submit(auth.getName(), itemId, request);
    }
}
