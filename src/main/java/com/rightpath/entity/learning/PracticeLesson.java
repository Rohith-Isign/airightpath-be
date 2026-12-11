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
 * The tutorial chapter for one catalog topic (Learn → Job-ready skills), in the
 * style of a W3Schools page: explanation, examples, key points.
 *
 * <p>Shared by every candidate: a chapter is written once, the first time anyone
 * opens the topic, and then served from here. That keeps every student reading
 * the same reviewed text and bounds AI cost to one call per topic. Runnable
 * examples carry the output the platform got by actually running them.</p>
 */
@Entity
@Table(name = "practice_lessons",
        uniqueConstraints = @UniqueConstraint(name = "uk_practice_lesson_topic",
                columnNames = { "subject_key", "topic_key" }))
@Getter
@Setter
@NoArgsConstructor
public class PracticeLesson {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "subject_key", nullable = false, length = 40)
    private String subjectKey;

    @Column(name = "topic_key", nullable = false, length = 60)
    private String topicKey;

    @Column(name = "content_json", nullable = false, columnDefinition = "LONGTEXT")
    private String contentJson;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
