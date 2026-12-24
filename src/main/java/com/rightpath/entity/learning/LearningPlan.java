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
 * A candidate's learning roadmap for one job, built from the skill gaps their
 * own results showed.
 *
 * <p>{@code skillGapsJson} is the gap report the plan was generated from, frozen
 * at that moment, so the plan can always show why each topic is there even after
 * a later interview changes the live report.</p>
 */
@Entity
@Table(name = "learning_plans",
        uniqueConstraints = @UniqueConstraint(name = "uk_learning_plan_email_job",
                columnNames = { "candidate_email", "job_prefix" }),
        indexes = @Index(name = "idx_learning_plan_email", columnList = "candidate_email"))
@Getter
@Setter
@NoArgsConstructor
public class LearningPlan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(name = "job_prefix", nullable = false, length = 64)
    private String jobPrefix;

    private String jobTitle;

    /** The gap report this plan was built from. */
    @Column(columnDefinition = "LONGTEXT")
    private String skillGapsJson;

    /** When the newest result behind the gap report was produced; tells whether a newer one exists. */
    private LocalDateTime evidenceAsOf;

    private LocalDateTime generatedAt;
    private LocalDateTime updatedAt;
}
