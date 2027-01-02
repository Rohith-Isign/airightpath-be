package com.rightpath.entity.learning;

import java.time.LocalDate;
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
 * A candidate's daily or weekly training update capturing topics covered,
 * challenges faced, and planned next steps.
 *
 * <p>{@code updateKey} is the public identifier exposed to clients so the
 * numeric primary key never leaves the server.</p>
 */
@Entity
@Table(name = "learning_updates",
        uniqueConstraints = @UniqueConstraint(name = "uk_learning_update_key", columnNames = "update_key"),
        indexes = {
                @Index(name = "idx_learning_update_email", columnList = "candidate_email"),
                @Index(name = "idx_learning_update_email_job", columnList = "candidate_email, job_prefix"),
                @Index(name = "idx_learning_update_period", columnList = "period_date") })
@Getter
@Setter
@NoArgsConstructor
public class LearningUpdate {

    public static final String CADENCE_DAILY = "DAILY";
    public static final String CADENCE_WEEKLY = "WEEKLY";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "update_key", nullable = false, length = 36)
    private String updateKey;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(name = "job_prefix", length = 64)
    private String jobPrefix;

    @Column(name = "cadence", nullable = false, length = 16)
    private String cadence;

    @Column(name = "period_date", nullable = false)
    private LocalDate periodDate;

    @Column(name = "topics_covered", nullable = false, columnDefinition = "TEXT")
    private String topicsCovered;

    @Column(name = "challenges", columnDefinition = "TEXT")
    private String challenges;

    @Column(name = "next_steps", nullable = false, columnDefinition = "TEXT")
    private String nextSteps;

    @Column(name = "hours_spent")
    private Double hoursSpent;

    @Column(name = "confidence_level")
    private Integer confidenceLevel;

    @Column(name = "reviewer_note", columnDefinition = "TEXT")
    private String reviewerNote;

    @Column(name = "reviewed_by", length = 191)
    private String reviewedBy;

    private LocalDateTime reviewedAt;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;
}
