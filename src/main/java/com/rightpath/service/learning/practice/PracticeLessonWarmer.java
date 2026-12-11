package com.rightpath.service.learning.practice;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.rightpath.service.learning.practice.PracticeCatalog.Subject;
import com.rightpath.service.learning.practice.PracticeCatalog.Topic;

/**
 * Writes every tutorial chapter ahead of time, so no candidate waits for the AI.
 *
 * <p>Chapters are shared by all candidates and written once (see
 * {@link PracticeService#storedLesson}). Without this, the first reader of each of
 * the ~170 chapters waited up to a minute. On startup this background thread walks
 * the catalog and writes the missing ones: every Basic chapter first (where students
 * start), then Intermediate, then Advanced; core skills before the rest.</p>
 *
 * <p>Gentle by design: one chapter at a time with a pause between, a daemon thread
 * that never blocks startup, and it stops after repeated AI failures (it resumes on
 * the next start, as only missing chapters are written). Turn off with
 * {@code rightpath.learning.prewarm-lessons=false}.</p>
 */
@Component
public class PracticeLessonWarmer {

    private static final Logger log = LoggerFactory.getLogger(PracticeLessonWarmer.class);
    private static final int MAX_CONSECUTIVE_FAILURES = 5;
    private static final long PAUSE_MS = 2_000;

    private final PracticeService practice;
    private final boolean enabled;

    public PracticeLessonWarmer(PracticeService practice,
            @Value("${rightpath.learning.prewarm-lessons:true}") boolean enabled) {
        this.practice = practice;
        this.enabled = enabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!enabled) {
            return;
        }
        Thread worker = new Thread(this::writeMissing, "practice-lesson-warmer");
        worker.setDaemon(true);
        worker.start();
    }

    /** The order chapters are written in: Basic before Intermediate before Advanced, core skills first. */
    static List<Object[]> order() {
        List<Object[]> out = new ArrayList<>();
        for (PracticeCatalog.Level level : PracticeCatalog.Level.values()) {
            PracticeCatalog.SUBJECTS.stream()
                    .sorted(Comparator.comparing((Subject s) -> !s.essential()))
                    .forEach(s -> s.topics().stream().filter(t -> t.level() == level)
                            .forEach(t -> out.add(new Object[] { s, t })));
        }
        return out;
    }

    void writeMissing() {
        int written = 0;
        int failures = 0;
        for (Object[] pair : order()) {
            Subject s = (Subject) pair[0];
            Topic t = (Topic) pair[1];
            try {
                if (practice.hasLesson(s, t)) {
                    continue;
                }
                practice.storedLesson(s, t);
                written++;
                failures = 0;
                Thread.sleep(PAUSE_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                failures++;
                log.warn("Could not pre-write chapter {}/{}: {}", s.key(), t.key(), e.getMessage());
                if (failures >= MAX_CONSECUTIVE_FAILURES) {
                    log.warn("Stopped pre-writing chapters after {} failures in a row; {} written this run", failures,
                            written);
                    return;
                }
            }
        }
        if (written > 0) {
            log.info("Pre-wrote {} tutorial chapters; every chapter is now ready", written);
        }
    }
}
