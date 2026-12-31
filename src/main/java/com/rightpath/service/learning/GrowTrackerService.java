package com.rightpath.service.learning;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.dto.learning.LearningDtos.GrowTaskItem;
import com.rightpath.dto.learning.LearningDtos.GrowTrackerUpdateRequest;
import com.rightpath.dto.learning.LearningDtos.GrowTrackerView;
import com.rightpath.entity.learning.GrowTopicTracker;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.enums.LearningTier;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.learning.GrowTopicTrackerRepository;
import com.rightpath.repository.learning.LearningTopicRepository;

/**
 * Persists Grow full-screen Course Tracker state (checked learning objectives,
 * personal session tasks, paused state, and Grow subtask completion flags) in
 * the database so progress syncs across devices and is visible to admins.
 */
@Service
public class GrowTrackerService {

    private static final Logger log = LoggerFactory.getLogger(GrowTrackerService.class);
    private static final int MAX_TASKS_PER_TOPIC = 100;
    private static final int MAX_OBJECTIVE_INDEX = 500;
    private static final int MAX_STEP_NUMBER = 5;

    private final GrowTopicTrackerRepository trackerRepository;
    private final LearningTopicRepository topicRepository;
    private final LearningEntitlementService entitlements;
    private final ObjectMapper mapper;

    public GrowTrackerService(GrowTopicTrackerRepository trackerRepository,
            LearningTopicRepository topicRepository,
            LearningEntitlementService entitlements,
            ObjectMapper mapper) {
        this.trackerRepository = trackerRepository;
        this.topicRepository = topicRepository;
        this.entitlements = entitlements;
        this.mapper = mapper;
    }

    /** Returns every saved Grow tracker record for the signed-in candidate. */
    @Transactional(readOnly = true)
    public List<GrowTrackerView> list(String email, Long planId) {
        entitlements.require(email, LearningTier.GROW);
        return listRows(email, planId);
    }

    /** Returns persisted Grow tracker state for one topic owned by the candidate. */
    @Transactional(readOnly = true)
    public GrowTrackerView get(String email, String topicId) {
        entitlements.require(email, LearningTier.GROW);
        LearningTopic topic = ownTopic(email, topicId);
        return trackerRepository.findByCandidateEmailIgnoreCaseAndTopicKey(email, topic.getTopicKey())
                .map(this::toView)
                .orElseGet(() -> emptyView(topic));
    }

    /**
     * Upserts tracker state for one topic owned by the candidate. Null request
     * fields keep their previously stored values so partial updates (e.g. pause
     * toggle alone) never wipe tasks or objectives.
     */
    @Transactional
    public GrowTrackerView upsert(String email, String topicId, GrowTrackerUpdateRequest request) {
        entitlements.require(email, LearningTier.GROW);
        LearningTopic topic = ownTopic(email, topicId);

        GrowTopicTracker row = trackerRepository
                .findByCandidateEmailIgnoreCaseAndTopicKey(email, topic.getTopicKey())
                .orElseGet(() -> {
                    GrowTopicTracker fresh = new GrowTopicTracker();
                    fresh.setCandidateEmail(email.trim().toLowerCase());
                    fresh.setTopicKey(topic.getTopicKey());
                    fresh.setPlanId(topic.getPlanId());
                    return fresh;
                });

        row.setPlanId(topic.getPlanId());

        if (request.checkedObjectives() != null) {
            List<Integer> cleaned = sanitizeObjectives(request.checkedObjectives());
            row.setCheckedObjectivesJson(writeJson(cleaned, "[]"));
        }
        if (request.completedSteps() != null) {
            List<Integer> cleaned = sanitizeSteps(request.completedSteps());
            row.setCompletedStepsJson(writeJson(cleaned, "[]"));
        }
        if (request.personalTasks() != null) {
            List<GrowTaskItem> cleaned = sanitizeTasks(request.personalTasks());
            row.setPersonalTasksJson(writeJson(cleaned, "[]"));
        }
        if (request.allTasksDone() != null) {
            row.setAllTasksDone(request.allTasksDone());
        }
        if (request.sessionPaused() != null) {
            row.setSessionPaused(request.sessionPaused());
        }
        row.setUpdatedAt(LocalDateTime.now());

        return toView(trackerRepository.save(row));
    }

    /** Admin/reviewer view: persisted Grow tracker records for a candidate. */
    @Transactional(readOnly = true)
    public List<GrowTrackerView> listForAdmin(String email, Long planId) {
        return listRows(email, planId);
    }

    private List<GrowTrackerView> listRows(String email, Long planId) {
        List<GrowTopicTracker> rows = planId != null
                ? trackerRepository.findByCandidateEmailIgnoreCaseAndPlanId(email, planId)
                : trackerRepository.findByCandidateEmailIgnoreCase(email);
        return rows.stream().map(this::toView).toList();
    }

    private LearningTopic ownTopic(String email, String topicId) {
        return topicRepository.findByTopicKeyAndCandidateEmailIgnoreCase(topicId, email)
                .orElseThrow(() -> new ResourceNotFoundException("Learning topic not found: " + topicId));
    }

    private GrowTrackerView emptyView(LearningTopic topic) {
        return new GrowTrackerView(
                topic.getTopicKey(), topic.getPlanId(), List.of(), List.of(), List.of(), false, false, null);
    }

    private GrowTrackerView toView(GrowTopicTracker row) {
        return new GrowTrackerView(
                row.getTopicKey(),
                row.getPlanId(),
                readObjectives(row.getCheckedObjectivesJson()),
                readSteps(row.getCompletedStepsJson()),
                readTasks(row.getPersonalTasksJson()),
                row.isAllTasksDone(),
                row.isSessionPaused(),
                row.getUpdatedAt());
    }

    private List<Integer> sanitizeSteps(List<Integer> raw) {
        TreeSet<Integer> sorted = new TreeSet<>();
        for (Integer step : raw) {
            if (step != null && step >= 1 && step <= MAX_STEP_NUMBER) {
                sorted.add(step);
            }
        }
        return new ArrayList<>(sorted);
    }

    private List<Integer> readSteps(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return mapper.readValue(json, new TypeReference<List<Integer>>() {
            });
        } catch (Exception e) {
            log.debug("Ignoring malformed completedStepsJson: {}", e.getMessage());
            return List.of();
        }
    }

    private List<Integer> sanitizeObjectives(List<Integer> raw) {
        TreeSet<Integer> sorted = new TreeSet<>();
        for (Integer idx : raw) {
            if (idx != null && idx >= 0 && idx <= MAX_OBJECTIVE_INDEX) {
                sorted.add(idx);
            }
        }
        return new ArrayList<>(sorted);
    }

    private List<GrowTaskItem> sanitizeTasks(List<GrowTaskItem> raw) {
        List<GrowTaskItem> cleaned = new ArrayList<>();
        for (GrowTaskItem item : raw) {
            if (cleaned.size() >= MAX_TASKS_PER_TOPIC) {
                break;
            }
            if (item == null || item.id() == null || item.text() == null) {
                continue;
            }
            String id = item.id().trim();
            String text = item.text().trim();
            if (id.isEmpty() || text.isEmpty()) {
                continue;
            }
            cleaned.add(new GrowTaskItem(
                    id.length() > 80 ? id.substring(0, 80) : id,
                    text.length() > 500 ? text.substring(0, 500) : text,
                    item.done()));
        }
        return cleaned;
    }

    private List<Integer> readObjectives(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return mapper.readValue(json, new TypeReference<List<Integer>>() {
            });
        } catch (Exception e) {
            log.debug("Ignoring malformed checkedObjectivesJson: {}", e.getMessage());
            return List.of();
        }
    }

    private List<GrowTaskItem> readTasks(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return mapper.readValue(json, new TypeReference<List<GrowTaskItem>>() {
            });
        } catch (Exception e) {
            log.debug("Ignoring malformed personalTasksJson: {}", e.getMessage());
            return List.of();
        }
    }

    private String writeJson(Object value, String fallback) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("Failed to serialize Grow tracker state: {}", e.getMessage());
            return fallback;
        }
    }
}
