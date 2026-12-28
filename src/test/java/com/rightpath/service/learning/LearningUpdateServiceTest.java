package com.rightpath.service.learning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.rightpath.dto.learning.LearningDtos.LearningUpdateRequest;
import com.rightpath.dto.learning.LearningDtos.LearningUpdateReviewRequest;
import com.rightpath.dto.learning.LearningDtos.LearningUpdateView;
import com.rightpath.entity.learning.LearningUpdate;
import com.rightpath.enums.LearningTier;
import com.rightpath.exceptions.LearningAccessException;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.learning.LearningUpdateRepository;

class LearningUpdateServiceTest {

    private LearningUpdateRepository repo;
    private LearningEntitlementService entitlements;
    private LearningUpdateService service;

    @BeforeEach
    void setUp() {
        repo = mock(LearningUpdateRepository.class);
        entitlements = mock(LearningEntitlementService.class);
        service = new LearningUpdateService(repo, entitlements);
        when(repo.save(any(LearningUpdate.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void createDailyUpdatePersistsNormalizedFields() {
        LearningUpdateRequest req = new LearningUpdateRequest(
                "daily",
                "DEV-2026-004",
                LocalDate.now(),
                "Java Inheritance and Polymorphism",
                "Confused about default methods",
                "Complete interface MCQ quiz",
                2.5,
                4);

        LearningUpdateView view = service.create("Alice@Example.com", req);

        assertNotNull(view.id());
        assertEquals("alice@example.com", view.candidateEmail());
        assertEquals("DAILY", view.cadence());
        assertEquals(2.5, view.hoursSpent());
        assertEquals(4, view.confidenceLevel());
        assertEquals("Java Inheritance and Polymorphism", view.topicsCovered());
        verify(entitlements).require("Alice@Example.com", LearningTier.LEARN);
    }

    @Test
    void ineligibleCandidateIsBlocked() {
        doThrow(new LearningAccessException(LearningTier.LEARN))
                .when(entitlements).require("bob@example.com", LearningTier.LEARN);

        LearningUpdateRequest req = new LearningUpdateRequest(
                "DAILY", "DEV-2026-004", LocalDate.now(), "SQL Joins", null, "Practice indexing", 1.0, 3);

        assertThrows(LearningAccessException.class, () -> service.create("bob@example.com", req));
    }

    @Test
    void rejectsInvalidCadenceAndFutureDateAndExcessHours() {
        LearningUpdateRequest badCadence = new LearningUpdateRequest(
                "MONTHLY", null, LocalDate.now(), "Java", null, "Next", 1.0, 3);
        assertThrows(IllegalArgumentException.class, () -> service.create("a@b.com", badCadence));

        LearningUpdateRequest futureDate = new LearningUpdateRequest(
                "DAILY", null, LocalDate.now().plusDays(5), "Java", null, "Next", 1.0, 3);
        assertThrows(IllegalArgumentException.class, () -> service.create("a@b.com", futureDate));

        LearningUpdateRequest tooManyHours = new LearningUpdateRequest(
                "DAILY", null, LocalDate.now(), "Java", null, "Next", 30.0, 3);
        assertThrows(IllegalArgumentException.class, () -> service.create("a@b.com", tooManyHours));

        LearningUpdateRequest badConfidence = new LearningUpdateRequest(
                "WEEKLY", null, LocalDate.now(), "Java", null, "Next", 10.0, 6);
        assertThrows(IllegalArgumentException.class, () -> service.create("a@b.com", badConfidence));
    }

    @Test
    void filtersHistoryByCadence() {
        LearningUpdate daily = new LearningUpdate();
        daily.setUpdateKey("u1");
        daily.setCandidateEmail("a@b.com");
        daily.setCadence("DAILY");
        daily.setPeriodDate(LocalDate.now());
        daily.setTopicsCovered("Loops");
        daily.setNextSteps("Arrays");

        LearningUpdate weekly = new LearningUpdate();
        weekly.setUpdateKey("u2");
        weekly.setCandidateEmail("a@b.com");
        weekly.setCadence("WEEKLY");
        weekly.setPeriodDate(LocalDate.now().minusDays(3));
        weekly.setTopicsCovered("OOP");
        weekly.setNextSteps("Streams");

        when(repo.findByCandidateEmailIgnoreCaseOrderByPeriodDateDescCreatedAtDesc("a@b.com"))
                .thenReturn(List.of(daily, weekly));

        List<LearningUpdateView> onlyWeekly = service.listMine("a@b.com", null, "weekly");
        assertEquals(1, onlyWeekly.size());
        assertEquals("u2", onlyWeekly.get(0).id());
    }

    @Test
    void adminReviewAttachesFeedbackNote() {
        LearningUpdate row = new LearningUpdate();
        row.setUpdateKey("u1");
        row.setCandidateEmail("a@b.com");
        row.setCadence("WEEKLY");
        row.setPeriodDate(LocalDate.now());
        row.setTopicsCovered("Spring Boot");
        row.setNextSteps("REST tests");

        when(repo.findByUpdateKey("u1")).thenReturn(Optional.of(row));

        LearningUpdateView reviewed = service.review("u1",
                new LearningUpdateReviewRequest("Great consistency this week!"), "admin@rightpath.com");

        assertEquals("Great consistency this week!", reviewed.reviewerNote());
        assertEquals("admin@rightpath.com", reviewed.reviewedBy());
        assertNotNull(reviewed.reviewedAt());
    }

    @Test
    void deleteRejectsUnknownOrUnownedKey() {
        when(repo.findByUpdateKeyAndCandidateEmailIgnoreCase("missing", "a@b.com"))
                .thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.delete("a@b.com", "missing"));
    }
}
