package com.rightpath.service.learning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.dto.learning.LearningDtos.GrowTaskItem;
import com.rightpath.dto.learning.LearningDtos.GrowTrackerUpdateRequest;
import com.rightpath.dto.learning.LearningDtos.GrowTrackerView;
import com.rightpath.entity.learning.GrowTopicTracker;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.enums.LearningTier;
import com.rightpath.repository.learning.GrowTopicTrackerRepository;
import com.rightpath.repository.learning.LearningTopicRepository;

@ExtendWith(MockitoExtension.class)
class GrowTrackerServiceTest {

    @Mock
    private GrowTopicTrackerRepository trackerRepository;
    @Mock
    private LearningTopicRepository topicRepository;
    @Mock
    private LearningEntitlementService entitlements;

    private GrowTrackerService service;
    private LearningTopic topic;

    @BeforeEach
    void setUp() {
        service = new GrowTrackerService(trackerRepository, topicRepository, entitlements, new ObjectMapper());
        topic = new LearningTopic();
        topic.setTopicKey("topic-123");
        topic.setPlanId(42L);
        topic.setCandidateEmail("learner@example.com");
    }

    @Test
    void upsertSanitizesObjectivesAndTasksAndPersists() {
        when(topicRepository.findByTopicKeyAndCandidateEmailIgnoreCase("topic-123", "learner@example.com"))
                .thenReturn(Optional.of(topic));
        when(trackerRepository.findByCandidateEmailIgnoreCaseAndTopicKey("learner@example.com", "topic-123"))
                .thenReturn(Optional.empty());
        when(trackerRepository.save(any(GrowTopicTracker.class))).thenAnswer(inv -> inv.getArgument(0));

        GrowTrackerUpdateRequest req = new GrowTrackerUpdateRequest(
                List.of(2, 0, 2, -1, 1),
                List.of(3, 1, 1, 0, 9),
                List.of(new GrowTaskItem("t1", " Review JSX rules ", true)),
                true,
                true);

        GrowTrackerView saved = service.upsert("learner@example.com", "topic-123", req);

        verify(entitlements).require("learner@example.com", LearningTier.GROW);
        assertEquals("topic-123", saved.topicId());
        assertEquals(42L, saved.planId());
        assertEquals(List.of(0, 1, 2), saved.checkedObjectives());
        assertEquals(List.of(1, 3), saved.completedSteps());
        assertEquals(1, saved.personalTasks().size());
        assertEquals("Review JSX rules", saved.personalTasks().get(0).text());
        assertTrue(saved.personalTasks().get(0).done());
        assertTrue(saved.allTasksDone());
        assertTrue(saved.sessionPaused());
    }

    @Test
    void partialUpdatePreservesExistingObjectivesAndTasks() {
        GrowTopicTracker existing = new GrowTopicTracker();
        existing.setCandidateEmail("learner@example.com");
        existing.setTopicKey("topic-123");
        existing.setPlanId(42L);
        existing.setCheckedObjectivesJson("[0,1]");
        existing.setCompletedStepsJson("[1,2]");
        existing.setPersonalTasksJson("[{\"id\":\"t1\",\"text\":\"Practice hooks\",\"done\":false}]");
        existing.setAllTasksDone(false);
        existing.setSessionPaused(false);

        when(topicRepository.findByTopicKeyAndCandidateEmailIgnoreCase("topic-123", "learner@example.com"))
                .thenReturn(Optional.of(topic));
        when(trackerRepository.findByCandidateEmailIgnoreCaseAndTopicKey("learner@example.com", "topic-123"))
                .thenReturn(Optional.of(existing));
        when(trackerRepository.save(any(GrowTopicTracker.class))).thenAnswer(inv -> inv.getArgument(0));

        GrowTrackerView updated = service.upsert(
                "learner@example.com",
                "topic-123",
                new GrowTrackerUpdateRequest(null, null, null, null, true));

        assertEquals(List.of(0, 1), updated.checkedObjectives());
        assertEquals(List.of(1, 2), updated.completedSteps());
        assertEquals(1, updated.personalTasks().size());
        assertEquals("Practice hooks", updated.personalTasks().get(0).text());
        assertFalse(updated.allTasksDone());
        assertTrue(updated.sessionPaused());
    }
}
