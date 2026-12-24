package com.rightpath.entity.learning;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One message in a candidate's AI conversation: either the tutor on one topic
 * ({@code topicKey} is the topic) or the learning assistant in the corner of the
 * page ({@code topicKey} is {@value #ASSISTANT_KEY}, {@code jobPrefix} says
 * which job's results it was grounded in).
 */
@Entity
@Table(name = "learning_chat_messages",
        indexes = @Index(name = "idx_learning_chat_topic_email", columnList = "topic_key, candidate_email"))
@Getter
@Setter
@NoArgsConstructor
public class LearningChatMessage {

    public static final String ASSISTANT_KEY = "ASSISTANT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "topic_key", nullable = false, length = 36)
    private String topicKey;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    /** Set on assistant messages; null on topic tutor messages, whose topic already names the job. */
    @Column(name = "job_prefix", length = 64)
    private String jobPrefix;

    /** "candidate" or "assistant". */
    @Column(nullable = false, length = 16)
    private String role;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String content;

    private LocalDateTime createdAt;
}
