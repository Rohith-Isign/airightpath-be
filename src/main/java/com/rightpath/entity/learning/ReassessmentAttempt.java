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
 * A fresh practice assessment on the skills a candidate's plan targets, and how
 * they did on it compared with their original results.
 *
 * <p>The questions, with their answers, stay on the server. The client gets
 * the prompts and options; marking happens here, against the same per-skill
 * 0-100 scale the baseline uses, so the comparison is like for like.</p>
 */
@Entity
@Table(name = "learning_reassessments",
        uniqueConstraints = @UniqueConstraint(name = "uk_reassessment_key", columnNames = "attempt_key"),
        indexes = @Index(name = "idx_reassessment_email_job", columnList = "candidate_email, job_prefix"))
@Getter
@Setter
@NoArgsConstructor
public class ReassessmentAttempt {

    public static final String GENERATED = "GENERATED";
    public static final String SUBMITTED = "SUBMITTED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "attempt_key", nullable = false, length = 36)
    private String attemptKey;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(name = "job_prefix", nullable = false, length = 64)
    private String jobPrefix;

    @Column(length = 16, nullable = false)
    private String status = GENERATED;

    /** Questions with their correct answers and the skill each one tests. */
    @Column(columnDefinition = "LONGTEXT")
    private String questionsJson;

    /** Per-skill baseline and reassessment scores, once submitted. */
    @Column(columnDefinition = "LONGTEXT")
    private String resultJson;

    /** Question id to the option chosen. Null on attempts submitted before answers were kept. */
    @Column(columnDefinition = "TEXT")
    private String answersJson;

    private Integer baselineScore;
    private Integer score;

    private LocalDateTime createdAt;
    private LocalDateTime submittedAt;
}
