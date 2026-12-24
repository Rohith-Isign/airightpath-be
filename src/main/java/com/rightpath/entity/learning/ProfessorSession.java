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
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One AI Professor coaching session: a one-to-one conversation on a single
 * topic, where the professor explains, asks, and gives feedback on each answer.
 *
 * <p>The turns are held as one JSON array. A session is a few dozen turns at
 * most and is always read whole, so a child table would buy nothing.
 * {@code @Version} stops two quick replies from the same candidate (a double
 * click, two tabs) from each appending to a stale copy and losing a turn.</p>
 */
@Entity
@Table(name = "learning_professor_sessions",
        uniqueConstraints = @UniqueConstraint(name = "uk_professor_session_key", columnNames = "session_key"),
        indexes = @Index(name = "idx_professor_session_email", columnList = "candidate_email"))
@Getter
@Setter
@NoArgsConstructor
public class ProfessorSession {

    public static final String ACTIVE = "ACTIVE";
    public static final String COMPLETED = "COMPLETED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Version
    private long version;

    @Column(name = "session_key", nullable = false, length = 36)
    private String sessionKey;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(name = "topic_key", nullable = false, length = 36)
    private String topicKey;

    private String topicTitle;
    private String skillName;

    @Column(length = 16, nullable = false)
    private String status = ACTIVE;

    @Column(columnDefinition = "LONGTEXT")
    private String turnsJson;

    /** 0-100, set when the session ends. */
    private Integer masteryScore;

    @Column(columnDefinition = "TEXT")
    private String summary;

    private LocalDateTime startedAt;
    private LocalDateTime endedAt;
    private LocalDateTime updatedAt;
}
