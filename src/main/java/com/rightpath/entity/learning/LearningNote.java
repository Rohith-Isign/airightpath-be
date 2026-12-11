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

/** A candidate's own notes on one topic. One note per topic per candidate. */
@Entity
@Table(name = "learning_notes",
        uniqueConstraints = @UniqueConstraint(name = "uk_learning_note_topic_email",
                columnNames = { "topic_key", "candidate_email" }))
@Getter
@Setter
@NoArgsConstructor
public class LearningNote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "topic_key", nullable = false, length = 36)
    private String topicKey;

    @Column(name = "candidate_email", nullable = false, length = 191)
    private String candidateEmail;

    @Column(columnDefinition = "LONGTEXT")
    private String content;

    private LocalDateTime updatedAt;
}
