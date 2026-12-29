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
 * One proctored coding test taken on the learning platform, in the same exam
 * screen as the L1 coding assessment.
 *
 * <ul>
 *   <li>{@link #KIND_PRACTICE}: any time, a short paper to practise.</li>
 *   <li>{@link #KIND_WEEKLY} and {@link #KIND_FINAL}: assigned by an admin in Manage Access, with the questions
 *       they chose and an optional window. The row exists from the moment it is assigned.</li>
 * </ul>
 *
 * <p>Practice questions come from the coding question bank (questions used in
 * earlier L1 papers), picked at random and avoiding ones the candidate has seen. {@code questionsJson} is the paper as the exam
 * screen reads it; {@code bankIdsJson} the bank rows it came from.</p>
 */
@Entity
@Table(name = "learning_coding_attempts",
        uniqueConstraints = @UniqueConstraint(name = "uk_learning_coding_key", columnNames = "attempt_key"),
        indexes = @Index(name = "idx_learning_coding_email_job", columnList = "candidate_email, job_prefix"))
@Getter
@Setter
@NoArgsConstructor
public class LearningCodingAttempt {

    public static final String KIND_PRACTICE = "PRACTICE";
    public static final String KIND_WEEKLY = "WEEKLY";
    public static final String KIND_FINAL = "FINAL";

    public static final String STARTED = "STARTED";
    public static final String SUBMITTED = "SUBMITTED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "attempt_key", nullable = false, length = 36)
    private String attemptKey;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(name = "job_prefix", nullable = false, length = 100)
    private String jobPrefix;

    @Column(nullable = false, length = 16)
    private String kind;

    /** The admin who assigned it; null for practice. */
    @Column(name = "assigned_by", length = 191)
    private String assignedBy;

    /** Assigned tests: it can be opened from, and must be opened by, these times. Null means no limit. */
    private LocalDateTime opensAt;
    private LocalDateTime dueAt;
    /** When the candidate was reminded of the last date; null until then. */
    private LocalDateTime remindedAt;

    /** Practice on one topic: a CodingTopic name. Null for the overall mix, and for assigned tests. */
    @Column(length = 30)
    private String topic;

    /** Taken again: the key of its first try, whose questions this one repeats. Null on a first try. */
    @Column(name = "retry_of", length = 36)
    private String retryOf;

    /** 2 for the first retry, and so on; null on a first try. */
    @Column(name = "try_no")
    private Integer tryNo;

    @Column(nullable = false, length = 16)
    private String status = STARTED;

    @Column(name = "questions_json", columnDefinition = "LONGTEXT", nullable = false)
    private String questionsJson;

    @Column(name = "bank_ids_json", columnDefinition = "TEXT")
    private String bankIdsJson;

    @Column(name = "duration_minutes", nullable = false)
    private int durationMinutes;

    /** The code saved so far, per question; what is graded if the candidate never submits. */
    @Column(name = "answers_json", columnDefinition = "LONGTEXT")
    private String answersJson;

    /** Per question after grading: language, code, test cases passed / total. */
    @Column(name = "results_json", columnDefinition = "LONGTEXT")
    private String resultsJson;

    /** Proctoring warnings the exam screen counted. */
    private Integer warnings;

    private Integer score;
    private Integer testsPassed;
    private Integer testsTotal;
    private Boolean passed;

    /** Why the exam ended itself (time up, tab switches, ...); null when the candidate submitted. */
    @Column(name = "end_reason", length = 300)
    private String endReason;

    private LocalDateTime createdAt;
    /** When the paper was opened; the deadline is this plus the duration. */
    private LocalDateTime startedAt;
    private LocalDateTime submittedAt;

    /** Every try on the same questions shares this. */
    public String rootKey() {
        return retryOf == null ? attemptKey : retryOf;
    }

    /** Every test case of every question passed. */
    public boolean complete() {
        return SUBMITTED.equals(status) && testsTotal != null && testsTotal > 0 && testsTotal.equals(testsPassed);
    }
}
