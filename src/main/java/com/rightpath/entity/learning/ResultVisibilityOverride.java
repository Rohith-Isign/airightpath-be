package com.rightpath.entity.learning;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Result visibility for one candidate on one job, overriding the candidate's
 * own setting (on {@link LearningEntitlement}).
 *
 * <p>Each level is nullable: null means "same as the candidate's setting", so an
 * override only needs to say what differs for this job.</p>
 */
@Entity
@Table(name = "result_visibility_overrides",
        uniqueConstraints = @UniqueConstraint(name = "uk_result_visibility_email_job",
                columnNames = { "candidate_email", "job_prefix" }))
@Getter
@Setter
@NoArgsConstructor
public class ResultVisibilityOverride {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(name = "job_prefix", nullable = false, length = 64)
    private String jobPrefix;

    private Boolean showL1;
    private Boolean showL2;
    private Boolean showL3;
    private Boolean showL4;

    @Column(length = 191)
    private String updatedBy;
    private LocalDateTime updatedAt;
}
