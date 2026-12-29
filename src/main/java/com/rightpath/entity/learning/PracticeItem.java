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
 * One practice question in the practice hub, generated for one candidate: an
 * MCQ or a coding problem under a catalog topic.
 *
 * <p>The content is split in two on purpose. {@code contentJson} is what the
 * candidate may see (statement, options, samples). {@code answerJson} holds the
 * MCQ's correct option and explanation, or the coding problem's hidden tests and
 * reference solution; it leaves the server only when the rules allow (after an
 * MCQ is answered, or a coding problem is solved or tried enough times).</p>
 *
 * <p>Status: NOT_STARTED → ATTEMPTED (a wrong MCQ answer, or a failed
 * submission) → SOLVED. SOLVED never goes back.</p>
 */
@Entity
@Table(name = "practice_items",
        uniqueConstraints = @UniqueConstraint(name = "uk_practice_item_key", columnNames = "item_key"),
        indexes = {
                @Index(name = "idx_practice_email_subject", columnList = "candidate_email, subject_key"),
                @Index(name = "idx_practice_email_created", columnList = "candidate_email, created_at")
        })
@Getter
@Setter
@NoArgsConstructor
public class PracticeItem {

    public static final String MCQ = "MCQ";
    public static final String CODING = "CODING";

    public static final String NOT_STARTED = "NOT_STARTED";
    public static final String ATTEMPTED = "ATTEMPTED";
    public static final String SOLVED = "SOLVED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The id the client sees. */
    @Column(name = "item_key", nullable = false, length = 36)
    private String itemKey;

    @Column(name = "candidate_email", nullable = false, length = 150)
    private String candidateEmail;

    @Column(name = "subject_key", nullable = false, length = 40)
    private String subjectKey;

    @Column(name = "topic_key", nullable = false, length = 60)
    private String topicKey;

    /** MCQ or CODING. */
    @Column(nullable = false, length = 10)
    private String kind;

    /** Order inside the topic; later batches continue the numbering. */
    @Column(nullable = false)
    private int position;

    @Column(nullable = false, length = 300)
    private String title;

    /** EASY, MEDIUM or HARD. */
    @Column(nullable = false, length = 10)
    private String difficulty;

    @Column(name = "content_json", nullable = false, columnDefinition = "LONGTEXT")
    private String contentJson;

    @Column(name = "answer_json", nullable = false, columnDefinition = "LONGTEXT")
    private String answerJson;

    @Column(nullable = false, length = 15)
    private String status = NOT_STARTED;

    /** MCQ answers or coding submissions made. Runs on samples do not count. */
    @Column(nullable = false)
    private int attempts;

    /** The MCQ option chosen last; a wrong answer can be taken again. */
    @Column(name = "selected_index")
    private Integer selectedIndex;

    @Column(name = "last_language", length = 20)
    private String lastLanguage;

    @Column(name = "last_code", columnDefinition = "LONGTEXT")
    private String lastCode;

    @Column(name = "best_passed")
    private Integer bestPassed;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "solved_at")
    private LocalDateTime solvedAt;

    public boolean isSolved() {
        return SOLVED.equals(status);
    }
}
