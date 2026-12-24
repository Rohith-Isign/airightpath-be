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
 * One topic in a learning plan: what to study, why (the skill gap it closes),
 * and — once opened — the lesson itself.
 *
 * <p>{@code topicKey} is the id the client sees. The numeric id never leaves the
 * server, so a candidate cannot walk other people's topics by counting.
 * {@code candidateEmail} is kept on the row so every read can be checked
 * against the caller without a join.</p>
 */
@Entity
@Table(name = "learning_topics",
        uniqueConstraints = @UniqueConstraint(name = "uk_learning_topic_key", columnNames = "topic_key"),
        indexes = {
                @Index(name = "idx_learning_topic_plan", columnList = "plan_id"),
                @Index(name = "idx_learning_topic_email", columnList = "candidate_email") })
@Getter
@Setter
@NoArgsConstructor
public class LearningTopic {

    public static final String NOT_STARTED = "NOT_STARTED";
    public static final String IN_PROGRESS = "IN_PROGRESS";
    public static final String COMPLETED = "COMPLETED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "topic_key", nullable = false, length = 36)
    private String topicKey;

    @Column(name = "plan_id", nullable = false)
    private Long planId;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    private int position;

    @Column(nullable = false)
    private String title;

    /** The skill this topic closes a gap in, exactly as the evidence names it. */
    @Column(nullable = false)
    private String skillName;

    @Column(length = 16)
    private String priority;

    private int estimatedMinutes;

    /** JSON array of strings. */
    @Column(columnDefinition = "TEXT")
    private String objectivesJson;

    @Column(columnDefinition = "TEXT")
    private String conceptSummary;

    /** Why this topic is in the plan: the evidence from the candidate's own answers. */
    @Column(columnDefinition = "TEXT")
    private String evidence;

    /** The candidate's score in this skill when the plan was made, 0-100; null when it was never assessed. */
    private Integer baselineScore;

    /**
     * The result stage the topic's gap came from (e.g. L3_ADVANCED_TECHNICAL).
     * If that level is later withheld, the topic's evidence and baseline score
     * are blanked when it is shown. Null on topics written before this existed.
     */
    @Column(length = 40)
    private String sourceStage;

    /** Where the topic sits in its skill's upskill program: FOUNDATION, INTERMEDIATE or ADVANCED. */
    @Column(length = 16)
    private String programStage;

    /** The full lesson, generated the first time the topic is opened. */
    @Column(columnDefinition = "LONGTEXT")
    private String lessonJson;

    @Column(length = 16, nullable = false)
    private String status = NOT_STARTED;

    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
    private LocalDateTime updatedAt;
}
