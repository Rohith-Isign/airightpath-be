package com.rightpath.entity.learning;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Persisted Grow full-screen Course Tracker state for one candidate and one
 * roadmap topic.
 *
 * <p>Stored separately from {@link LearningTopic#getStatus()} so Learn's
 * topic-test completion gate remains untouched while Grow objectives, personal
 * session tasks, pause state, and Grow-side completion flags persist across
 * browsers/devices and are readable by admins/reviewers.</p>
 */
@Entity
@Table(name = "learning_grow_topic_tracker",
        uniqueConstraints = @UniqueConstraint(name = "uk_grow_tracker_email_topic",
                columnNames = { "candidate_email", "topic_key" }),
        indexes = @Index(name = "idx_grow_tracker_email", columnList = "candidate_email"))
@Getter
@Setter
@NoArgsConstructor
public class GrowTopicTracker {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(name = "topic_key", nullable = false, length = 36)
    private String topicKey;

    @Column(name = "plan_id")
    private Long planId;

    @Column(name = "checked_objectives_json", columnDefinition = "TEXT")
    private String checkedObjectivesJson;

    @Column(name = "completed_steps_json", columnDefinition = "TEXT")
    private String completedStepsJson;

    @Column(name = "personal_tasks_json", columnDefinition = "LONGTEXT")
    private String personalTasksJson;

    @Column(name = "all_tasks_done", nullable = false)
    private boolean allTasksDone = false;

    @Column(name = "session_paused", nullable = false)
    private boolean sessionPaused = false;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
