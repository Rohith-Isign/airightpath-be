package com.rightpath.repository.learning;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.rightpath.entity.learning.PracticeLesson;

/** Lessons are shared across candidates, so they are keyed by subject and topic only. */
public interface PracticeLessonRepository extends JpaRepository<PracticeLesson, Long> {

    Optional<PracticeLesson> findBySubjectKeyAndTopicKey(String subjectKey, String topicKey);
}
