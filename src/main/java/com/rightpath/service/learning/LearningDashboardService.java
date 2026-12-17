package com.rightpath.service.learning;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rightpath.dto.learning.LearningDtos.DashboardView;
import com.rightpath.dto.learning.LearningDtos.LearningJob;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.repository.learning.LearningTopicRepository;

/**
 * The learning dashboard: one read that answers "where am I" — access tier,
 * jobs with results, plan progress, practice accuracy, notes, coaching and the
 * latest reassessment.
 *
 * <p>Available on every tier. Everything is read from the database, so the
 * progress a candidate sees after signing in again is exactly what they left.</p>
 */
@Service
public class LearningDashboardService {

    private final LearningEntitlementService entitlements;
    private final SkillGapAnalyzer analyzer;
    private final LearningTopicRepository topicRepository;
    private final LearnTutorService tutor;
    private final ProfessorService professor;
    private final CareerService career;

    public LearningDashboardService(LearningEntitlementService entitlements, SkillGapAnalyzer analyzer,
            LearningTopicRepository topicRepository, LearnTutorService tutor, ProfessorService professor,
            CareerService career) {
        this.entitlements = entitlements;
        this.analyzer = analyzer;
        this.topicRepository = topicRepository;
        this.tutor = tutor;
        this.professor = professor;
        this.career = career;
    }

    @Transactional(readOnly = true)
    public DashboardView dashboard(String email) {
        List<LearningJob> jobs = analyzer.jobs(email);
        // So the page can tell "nothing released yet" apart from "nothing to release".
        java.util.Set<String> released = new java.util.HashSet<>();
        jobs.forEach(j -> released.add(j.jobPrefix()));
        int awaitingRelease = (int) analyzer.allJobs(email).stream()
                .filter(j -> !released.contains(j.jobPrefix()))
                .count();
        List<LearningTopic> topics = topicRepository.findByCandidateEmailIgnoreCase(email);
        int completed = (int) topics.stream().filter(t -> LearningTopic.COMPLETED.equals(t.getStatus())).count();
        int inProgress = (int) topics.stream().filter(t -> LearningTopic.IN_PROGRESS.equals(t.getStatus())).count();
        int[] practice = tutor.practiceStats(email);
        Integer[] coaching = professor.stats(email);
        var notes = tutor.allNotes(email);
        return new DashboardView(entitlements.view(email), jobs, awaitingRelease, topics.size(), completed, inProgress, practice[0],
                practice[1], notes.size(), coaching[0], coaching[1],
                career.latestAttempt(email, jobs.isEmpty() ? null : jobs.get(0).jobPrefix()),
                notes.stream().limit(5).toList());
    }
}
