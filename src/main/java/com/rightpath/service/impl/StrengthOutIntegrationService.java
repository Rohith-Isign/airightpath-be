package com.rightpath.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.dto.ResumeDownload;
import com.rightpath.dto.voice.VoiceConversationEntryDTO;
import com.rightpath.dto.voice.VoiceEvaluationResult;
import com.rightpath.entity.*;
import com.rightpath.enums.AssessmentType;
import com.rightpath.enums.AttemptStatus;
import com.rightpath.enums.InterviewRound;
import com.rightpath.exceptions.ResourceNotFoundException;
import com.rightpath.repository.*;
import com.rightpath.service.InterviewReviewService;
import com.rightpath.service.ResumeService;
import com.rightpath.service.StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class StrengthOutIntegrationService {

    private static final long MAX_RESUME_SYNC_BYTES = 8L * 1024 * 1024;
    private static final ObjectMapper EVALUATION_MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final CandidateInterviewScheduleRepository scheduleRepository;
    private final UsersRepository usersRepository;
    private final JobApplicationForCandidateRepository jobApplicationRepository;
    private final JobPostRepository jobPostRepository;
    private final VoiceConversationEntryRepository conversationRepository;
    private final ProctoringEventRepository proctoringEventRepository;
    private final InterviewReviewService interviewReviewService;
    private final InterviewRecordingUploadRepository recordingUploadRepository;
    private final AssessmentRepository assessmentRepository;
    private final ResultRepository resultRepository;
    private final CodeSubmissionRepository codeSubmissionRepository;
    private final StorageService storageService;
    private final ResumeService resumeService;

    @Value("${integrations.strengthout.base-url:http://localhost:8080}")
    private String strengthOutBaseUrl;

    /**
     * The shared secret both applications present to each other. No built-in default: one that ships in the source is
     * not a secret. Unset, StrengthOut refuses every sync and this side refuses every key presented to it.
     */
    @Value("${integrations.strengthout.api-key:}")
    private String strengthOutApiKey;

    /** How many times a sync is tried in all (1 = never retried). Only temporary failures are retried. */
    @Value("${integrations.strengthout.max-attempts:3}")
    private int maxAttempts;

    /** The wait before the second try; it doubles for each one after (1s, 2s, 4s...), plus a little jitter. */
    @Value("${integrations.strengthout.retry-backoff-ms:1000}")
    private long retryBackoffMs;

    @Value("${integrations.strengthout.connect-timeout-ms:5000}")
    private int connectTimeoutMs;

    /** Generous: a sync carries the transcript, the resume and the full evaluation, and the far end stores it all. */
    @Value("${integrations.strengthout.read-timeout-ms:60000}")
    private int readTimeoutMs;

    /** Built once the timeouts are known. A bare RestTemplate has none and would wait on a stalled server forever. */
    private RestTemplate restTemplate;

    @jakarta.annotation.PostConstruct
    void initHttpClient() {
        org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        this.restTemplate = new RestTemplate(factory);
        if (strengthOutApiKey == null || strengthOutApiKey.isBlank()) {
            log.warn("integrations.strengthout.api-key is not set: moving candidates to StrengthOut will be refused "
                    + "until STRENGHTOUT_API_KEY is configured.");
        }
    }

    public boolean isValidIntegrationKey(String apiKeyHeader) {
        if (apiKeyHeader == null || apiKeyHeader.isBlank() || strengthOutApiKey == null || strengthOutApiKey.isBlank()) {
            return false;
        }
        // Constant time, so how long the check takes does not say how many leading characters were right.
        return java.security.MessageDigest.isEqual(
                strengthOutApiKey.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                apiKeyHeader.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Transactional
    public Map<String, Object> moveScheduleToStrengthOut(Long scheduleId) {
        CandidateInterviewSchedule schedule = scheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Interview schedule not found: " + scheduleId));
        return syncSchedule(schedule);
    }

    @Transactional
    public Map<String, Object> moveAssessmentToStrengthOut(String jobPrefix, String email) {
        if (jobPrefix == null || jobPrefix.isBlank() || email == null || email.isBlank()) {
            throw new IllegalArgumentException("Both jobPrefix and candidate email are required to move L1 Assessment results.");
        }
        Map<String, Object> l1Result = syncL1AssessmentIfPresent(jobPrefix.trim(), email.trim());
        if (l1Result == null) {
            throw new IllegalStateException(
                    "Candidate " + email + " has not completed an L1 Assessment (Aptitude or Coding) for job " + jobPrefix + ".");
        }
        Map<String, Object> response = new LinkedHashMap<>(l1Result);
        response.put("syncedRounds", List.of(buildSyncedRoundSummary(null, "L1_ASSESSMENT", "L1 — Aptitude & Coding", l1Result)));
        return response;
    }

    @Transactional
    public Map<String, Object> moveCandidateToStrengthOut(String jobPrefix, String email) {
        List<Map<String, Object>> syncedRounds = new ArrayList<>();
        Map<String, Object> lastResult = null;

        if (jobPrefix != null && !jobPrefix.isBlank() && email != null && !email.isBlank()) {
            Map<String, Object> l1Res = syncL1AssessmentIfPresent(jobPrefix.trim(), email.trim());
            if (l1Res != null) {
                lastResult = l1Res;
                syncedRounds.add(buildSyncedRoundSummary(null, "L1_ASSESSMENT", "L1 — Aptitude & Coding", l1Res));
            }
        }

        List<CandidateInterviewSchedule> completedSchedules = findBestCompletedSchedulesByRound(jobPrefix, email);
        for (CandidateInterviewSchedule schedule : completedSchedules) {
            Map<String, Object> res = syncSchedule(schedule);
            lastResult = res;
            syncedRounds.add(buildSyncedRoundSummary(
                    schedule.getId(),
                    schedule.getEffectiveRound().name(),
                    schedule.getEffectiveRound().getDisplayName(),
                    res
            ));
        }

        if (lastResult == null) {
            throw new IllegalStateException(
                    "Candidate " + email + " has not completed the L1 Assessment or an L2/L3 interview for job " + jobPrefix + ".");
        }

        Map<String, Object> response = new LinkedHashMap<>(lastResult);
        response.put("syncedRounds", syncedRounds);
        if (syncedRounds.size() > 1) {
            String roundNames = syncedRounds.stream()
                    .map(r -> String.valueOf(r.getOrDefault("roundLabel", r.get("round"))))
                    .collect(java.util.stream.Collectors.joining(", "));
            response.put("message", "Candidate profile & results (" + roundNames + ") moved to StrengthOut.");
        }
        return response;
    }

    @Transactional
    public Map<String, Object> moveCandidatesBatch(String jobPrefix, List<String> emails, List<Long> scheduleIds) {
        return moveCandidatesBatch(jobPrefix, emails, scheduleIds, null);
    }

    @Transactional
    public Map<String, Object> moveCandidatesBatch(String jobPrefix, List<String> emails, List<Long> scheduleIds, String round) {
        List<Map<String, Object>> results = new ArrayList<>();
        int movedCount = 0;
        int failedCount = 0;

        if (scheduleIds != null && !scheduleIds.isEmpty()) {
            for (Long scheduleId : scheduleIds) {
                try {
                    Map<String, Object> res = moveScheduleToStrengthOut(scheduleId);
                    results.add(res);
                    movedCount++;
                } catch (Exception e) {
                    failedCount++;
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("scheduleId", scheduleId);
                    err.put("status", "FAILED");
                    err.put("message", e.getMessage());
                    results.add(err);
                }
            }
        } else if (emails != null && !emails.isEmpty()) {
            boolean l1Only = "L1_ASSESSMENT".equalsIgnoreCase(round);
            for (String email : emails) {
                try {
                    Map<String, Object> res = l1Only
                            ? moveAssessmentToStrengthOut(jobPrefix, email)
                            : moveCandidateToStrengthOut(jobPrefix, email);
                    results.add(res);
                    movedCount++;
                } catch (Exception e) {
                    failedCount++;
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("email", email);
                    err.put("status", "FAILED");
                    err.put("message", e.getMessage());
                    results.add(err);
                }
            }
        } else {
            throw new IllegalArgumentException("Either scheduleIds or jobPrefix + emails is required.");
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalProcessed", results.size());
        summary.put("movedCount", movedCount);
        summary.put("failedCount", failedCount);
        summary.put("results", results);
        return summary;
    }

    private Map<String, Object> buildSyncedRoundSummary(Long scheduleId, String round, String roundLabel, Map<String, Object> syncRes) {
        Map<String, Object> roundInfo = new LinkedHashMap<>();
        if (scheduleId != null) {
            roundInfo.put("scheduleId", scheduleId);
        }
        roundInfo.put("round", round);
        roundInfo.put("roundLabel", roundLabel);
        roundInfo.put("status", syncRes.get("status"));
        return roundInfo;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getRecordingLinkForStrengthOut(Long scheduleId, String kind, String disposition, int part) {
        CandidateInterviewSchedule schedule = scheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Interview schedule not found: " + scheduleId));

        String recordingKind = "screen".equalsIgnoreCase(kind) ? "screen"
                : "mobile".equalsIgnoreCase(kind) ? "mobile" : "camera";

        String stored = "screen".equals(recordingKind) ? schedule.getScreenRecordReferences()
                : "mobile".equals(recordingKind) ? schedule.getMobileRecordReferences()
                : schedule.getRecordReferences();

        List<String> references = filterScheduleReferences(scheduleId, stored);
        if (references.isEmpty()) {
            throw new ResourceNotFoundException("No " + recordingKind + " recording was stored for this interview.");
        }
        if (part < 0 || part >= references.size()) {
            throw new ResourceNotFoundException("This interview has " + references.size() + " " + recordingKind
                    + " recording part(s); part " + (part + 1) + " does not exist.");
        }

        String reference = references.get(part);

        // Support direct http/https references if stored outside S3
        if (reference.startsWith("http://") || reference.startsWith("https://")) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("url", reference);
            body.put("expiresInSeconds", 7200);
            body.put("part", part);
            body.put("parts", references.size());
            body.put("kind", recordingKind);
            return body;
        }

        long sizeBytes = storageService.objectSize(reference)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "The " + recordingKind + " recording for this interview was not saved or is unreachable in S3."));

        if (sizeBytes <= 0) {
            throw new ResourceNotFoundException("The " + recordingKind + " recording for this interview is empty.");
        }

        Duration ttl = Duration.ofHours(2);
        String url = "attachment".equalsIgnoreCase(disposition)
                ? storageService.presignedDownloadUrl(reference,
                        "interview-" + scheduleId + "-" + recordingKind
                                + (references.size() > 1 ? "-part" + (part + 1) : "") + ".webm", ttl)
                : storageService.presignedUrl(reference, ttl);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("url", url);
        body.put("expiresInSeconds", ttl.toSeconds());
        body.put("sizeBytes", sizeBytes);
        body.put("part", part);
        body.put("parts", references.size());
        body.put("kind", recordingKind);

        LocalDateTime recordedAt = recordingUploadRepository.findFirstByStoredReference(reference)
                .map(InterviewRecordingUpload::getStartedAt)
                .orElse(schedule.getStartedAt());
        if (recordedAt != null) {
            body.put("recordedAt", recordedAt + "Z");
        }
        return body;
    }

    private List<CandidateInterviewSchedule> findBestCompletedSchedulesByRound(String jobPrefix, String email) {
        if (jobPrefix == null || jobPrefix.isBlank() || email == null || email.isBlank()) {
            throw new IllegalArgumentException("jobPrefix and email are required.");
        }
        List<CandidateInterviewSchedule> allCompleted = scheduleRepository.findAllByJobPrefix(jobPrefix).stream()
                .filter(s -> !s.isDeleted())
                .filter(s -> s.getEmail() != null && s.getEmail().equalsIgnoreCase(email.trim()))
                .filter(s -> s.getAttemptStatus() == AttemptStatus.COMPLETED)
                .sorted(Comparator
                        .comparing((CandidateInterviewSchedule s) -> s.getEndedAt() != null ? s.getEndedAt() : s.getAssignedAt(),
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .reversed()
                        .thenComparing(CandidateInterviewSchedule::getId, Comparator.reverseOrder()))
                .toList();

        if (allCompleted.isEmpty()) {
            throw new IllegalStateException(
                    "Candidate " + email + " has not completed an L2, L3 or L4 interview for job " + jobPrefix + ".");
        }

        // Keep the latest completed schedule per round, ordered L2, L3, L4
        Map<InterviewRound, CandidateInterviewSchedule> bestByRound = new EnumMap<>(InterviewRound.class);
        for (CandidateInterviewSchedule schedule : allCompleted) {
            bestByRound.putIfAbsent(schedule.getEffectiveRound(), schedule);
        }

        List<CandidateInterviewSchedule> ordered = new ArrayList<>();
        // EnumMap iterates in declaration order, which is the pipeline order.
        ordered.addAll(bestByRound.values());
        return ordered;
    }

    private Map<String, Object> syncSchedule(CandidateInterviewSchedule schedule) {
        if (schedule.isDeleted()) {
            throw new IllegalStateException("Cannot move a removed interview result to StrengthOut.");
        }
        if (schedule.getAttemptStatus() != AttemptStatus.COMPLETED) {
            throw new IllegalStateException("Candidate has not completed this interview yet.");
        }

        Map<String, Object> payload = buildSyncPayload(schedule);
        JsonNode data = postSyncPayload(payload, "schedule " + schedule.getId());
        String strengthOutCandidateId = data.hasNonNull("candidateProfileId")
                ? data.get("candidateProfileId").asText()
                : null;
        String syncStatus = data.hasNonNull("status") ? data.get("status").asText() : "SYNCED";

        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        schedule.setMovedToStrengthOutAt(nowUtc);
        if (strengthOutCandidateId != null) {
            schedule.setStrengthOutCandidateId(strengthOutCandidateId);
        }
        scheduleRepository.save(schedule);

        String roundTag = schedule.getEffectiveRound().shortName();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scheduleId", schedule.getId());
        result.put("email", schedule.getEmail());
        result.put("jobPrefix", schedule.getJobPrefix());
        result.put("round", schedule.getEffectiveRound().name());
        result.put("roundLabel", schedule.getEffectiveRound().getDisplayName());
        result.put("status", syncStatus);
        result.put("strengthOutCandidateId", strengthOutCandidateId);
        result.put("movedToStrengthOutAt", nowUtc.toString() + "Z");
        result.put("message", "Candidate " + roundTag + " profile, full result, and stored videos moved to StrengthOut.");
        return result;
    }

    private JsonNode postSyncPayload(Map<String, Object> payload, String contextLabel) {
        String base = strengthOutBaseUrl.endsWith("/")
                ? strengthOutBaseUrl.substring(0, strengthOutBaseUrl.length() - 1)
                : strengthOutBaseUrl;
        String endpoint = base + "/api/v1/integrations/rightpath/candidates?updateIfExists=true";

        if (strengthOutApiKey == null || strengthOutApiKey.isBlank()) {
            throw new IllegalStateException(
                    "The StrengthOut API key is not configured (set STRENGHTOUT_API_KEY), so nothing can be moved.");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-RightPath-Key", strengthOutApiKey.trim());
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);

        // Retried only when the failure is temporary: the server did not answer, or answered that it was busy or
        // broken. Sending the same candidate again is harmless — StrengthOut matches on email and on the interview's
        // own id, so a repeat updates what is there and never adds a second copy. A refusal (a bad key, bad data)
        // would be refused again, so it stops at once with the reason.
        int attempts = Math.max(1, maxAttempts);
        String lastProblem = "no response";
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                ResponseEntity<String> response = restTemplate.exchange(endpoint, HttpMethod.POST, request, String.class);
                return readSyncReply(response.getBody(), contextLabel);
            } catch (HttpClientErrorException e) {
                log.error("StrengthOut refused {}: {} - {}", contextLabel, e.getStatusCode(), e.getResponseBodyAsString());
                int code = e.getStatusCode().value();
                if (code != 408 && code != 429) {
                    if (code == 401 || code == 403) {
                        throw new IllegalStateException(
                                "StrengthOut did not accept RightPath's credentials. Check that STRENGHTOUT_API_KEY here "
                                        + "matches RIGHTPATH_API_KEY on StrengthOut.");
                    }
                    throw new IllegalStateException(
                            "StrengthOut rejected sync: " + extractMessage(e.getResponseBodyAsString(), e.getMessage()));
                }
                lastProblem = "StrengthOut asked us to slow down (" + code + ")";
            } catch (HttpServerErrorException e) {
                lastProblem = "StrengthOut error " + e.getStatusCode().value() + ": "
                        + extractMessage(e.getResponseBodyAsString(), e.getMessage());
            } catch (ResourceAccessException e) {
                lastProblem = "Unable to reach StrengthOut at " + base + " (" + e.getMessage() + ")";
            } catch (org.springframework.web.client.RestClientException e) {
                lastProblem = "Unexpected reply from StrengthOut: " + e.getMessage();
            }
            if (attempt < attempts) {
                long wait = retryBackoffMs * (1L << (attempt - 1))
                        + java.util.concurrent.ThreadLocalRandom.current().nextLong(0, 250);
                log.warn("Sync of {} failed (attempt {} of {}): {}. Retrying in {} ms.", contextLabel, attempt, attempts,
                        lastProblem, wait);
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Moving the candidate to StrengthOut was interrupted.");
                }
            }
        }
        log.error("Giving up on {} after {} attempts: {}", contextLabel, attempts, lastProblem);
        throw new IllegalStateException("Could not move the candidate to StrengthOut after " + attempts
                + " attempts. " + lastProblem + " Nothing was lost; try again shortly.");
    }

    /** The reply's data, or a failure when StrengthOut says it did not take the candidate. */
    private JsonNode readSyncReply(String body, String contextLabel) {
        JsonNode root;
        try {
            root = EVALUATION_MAPPER.readTree(body);
        } catch (Exception e) {
            throw new IllegalStateException("StrengthOut sent a reply that could not be read for " + contextLabel + ".");
        }
        if (root == null || root.isMissingNode() || root.isNull()) {
            throw new IllegalStateException("StrengthOut sent an empty reply for " + contextLabel + ".");
        }
        JsonNode data = root.has("data") ? root.get("data") : root;
        // StrengthOut answers 200 with status FAILED for a candidate it declined (say, the email belongs to a company
        // account). That is not a move, and must not be recorded as one.
        if (data.hasNonNull("status") && "FAILED".equalsIgnoreCase(data.get("status").asText())) {
            throw new IllegalStateException("StrengthOut did not accept the candidate: "
                    + (data.hasNonNull("message") ? data.get("message").asText() : "no reason given"));
        }
        return data;
    }

    private Map<String, Object> syncL1AssessmentIfPresent(String jobPrefix, String email) {
        List<Assessment> assessments = assessmentRepository.findByCandidateEmail(email).stream()
                .filter(a -> a.getJobPrefix() != null && a.getJobPrefix().equalsIgnoreCase(jobPrefix))
                .sorted(Comparator.comparing(Assessment::getAssignedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(Assessment::getId, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();

        List<Result> results = resultRepository.findByCandidateEmailAndJobPrefix(email, jobPrefix).stream()
                .sorted(Comparator.comparing(Result::getSubmittedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(Result::getId, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();

        List<CodeSubmission> codeSubmissions = codeSubmissionRepository
                .findLatestSubmissionsByUserEmailAndJobPrefix(email, jobPrefix);

        Assessment latestAptitudeAssessment = findLatestAssessment(assessments, AssessmentType.APTITUDE);
        Assessment latestCodingAssessment = findLatestAssessment(assessments, AssessmentType.CODING);
        Result latestAptitudeResult = findLatestResult(results, AssessmentType.APTITUDE);
        Result latestCodingResult = findLatestResult(results, AssessmentType.CODING);

        boolean hasAptitudeSat = latestAptitudeResult != null
                || (latestAptitudeAssessment != null && latestAptitudeAssessment.isExamAttended());
        boolean hasCodingSat = latestCodingResult != null
                || !codeSubmissions.isEmpty()
                || (latestCodingAssessment != null && latestCodingAssessment.isExamAttended());

        if (!hasAptitudeSat && !hasCodingSat) {
            return null;
        }

        Users user = usersRepository.findById(email).orElse(null);
        JobApplicationForCandidate application = jobApplicationRepository
                .findByJobPost_JobPrefixAndUser_Email(jobPrefix, email)
                .orElse(null);
        JobPost jobPost = jobPostRepository.findByJobPrefix(jobPrefix).orElse(null);

        Map<String, Object> aptitudeReport = buildAptitudeReport(latestAptitudeAssessment, latestAptitudeResult, hasAptitudeSat);
        Map<String, Object> codingReport = buildCodingReport(latestCodingAssessment, latestCodingResult, codeSubmissions, hasCodingSat);

        Double aptPct = (Double) aptitudeReport.get("percentage");
        Double codingPct = (Double) codingReport.get("percentage");
        boolean aptPresent = Boolean.TRUE.equals(aptitudeReport.get("present"));
        boolean codingPresent = Boolean.TRUE.equals(codingReport.get("present"));

        List<Double> moduleScores = new ArrayList<>();
        if (aptPresent && aptPct != null) moduleScores.add(aptPct);
        if (codingPresent && codingPct != null) moduleScores.add(codingPct);

        double overallScore = moduleScores.isEmpty()
                ? 0.0
                : round1Decimal(moduleScores.stream().mapToDouble(Double::doubleValue).average().orElse(0.0));

        boolean overallPassed = !moduleScores.isEmpty()
                && (!aptPresent || Boolean.TRUE.equals(aptitudeReport.get("passed")))
                && (!codingPresent || Boolean.TRUE.equals(codingReport.get("passed")));
        String overallVerdict = overallPassed ? "PASSED" : "FAILED";

        LocalDateTime submittedAt = latestTimestamp(
                latestAptitudeResult != null ? latestAptitudeResult.getSubmittedAt() : null,
                latestCodingResult != null ? latestCodingResult.getSubmittedAt() : null,
                codeSubmissions.stream()
                        .map(CodeSubmission::getCreatedAt)
                        .filter(Objects::nonNull)
                        .max(Comparator.naturalOrder())
                        .orElse(null)
        );

        String jobTitle = jobPost != null ? jobPost.getJobTitle() : jobPrefix;
        String summary = buildL1SummaryText(aptitudeReport, codingReport, overallScore, overallVerdict);

        Map<String, Object> l1Report = new LinkedHashMap<>();
        l1Report.put("jobPrefix", jobPrefix);
        l1Report.put("jobTitle", jobTitle);
        l1Report.put("overallScore", overallScore);
        l1Report.put("verdict", overallVerdict);
        l1Report.put("passed", overallPassed);
        l1Report.put("submittedAt", submittedAt != null ? submittedAt.toString() + "Z" : null);
        l1Report.put("aptitude", aptitudeReport);
        l1Report.put("coding", codingReport);

        Map<String, Object> payload = new LinkedHashMap<>();
        populateBaseCandidateFields(
                payload,
                email,
                jobPrefix,
                user,
                application,
                jobPost,
                "Technical Candidate (RightPath L1 Verified)",
                summary,
                collectSkills(jobPost, null)
        );
        payload.put("jobPrefix", jobPrefix);
        payload.put("jobTitle", jobTitle);
        payload.put("assessmentCategory", "L1 Assessment — Aptitude & Coding");
        payload.put("interviewRound", "L1_ASSESSMENT");
        payload.put("interviewRoundLabel", "L1 — Aptitude & Coding");
        payload.put("overallScoreRaw", overallScore);
        payload.put("rightPathScore", overallScore);
        payload.put("resultSummary", summary);
        payload.put("recommendation", overallVerdict);
        payload.put("endedAt", submittedAt != null ? submittedAt.toString() + "Z" : null);
        payload.put("l1Report", l1Report);

        JsonNode data = postSyncPayload(payload, "L1 assessment for " + email + " (" + jobPrefix + ")");
        String strengthOutCandidateId = data.hasNonNull("candidateProfileId")
                ? data.get("candidateProfileId").asText()
                : null;
        String syncStatus = data.hasNonNull("status") ? data.get("status").asText() : "SYNCED";

        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("email", email);
        response.put("jobPrefix", jobPrefix);
        response.put("round", "L1_ASSESSMENT");
        response.put("roundLabel", "L1 — Aptitude & Coding");
        response.put("status", syncStatus);
        response.put("overallScore", overallScore);
        response.put("verdict", overallVerdict);
        response.put("strengthOutCandidateId", strengthOutCandidateId);
        response.put("movedToStrengthOutAt", nowUtc.toString() + "Z");
        response.put("message", "Candidate L1 Assessment (Aptitude & Coding) report and profile moved to StrengthOut.");
        return response;
    }

    private Map<String, Object> buildSyncPayload(CandidateInterviewSchedule schedule) {
        String email = schedule.getEmail();
        String jobPrefix = schedule.getJobPrefix();

        Users user = usersRepository.findById(email).orElse(null);
        JobApplicationForCandidate application = jobApplicationRepository
                .findByJobPost_JobPrefixAndUser_Email(jobPrefix, email)
                .orElse(null);
        JobPost jobPost = jobPostRepository.findByJobPrefix(jobPrefix).orElse(null);
        InterviewReview review = interviewReviewService.find(schedule.getId()).orElse(null);

        VoiceEvaluationResult evaluation = parseEvaluation(schedule.getEvaluationJson());
        List<VoiceConversationEntryDTO> transcript = conversationRepository
                .findByInterviewScheduleIdOrderByTimestampAsc(schedule.getId())
                .stream()
                .map(VoiceConversationEntryDTO::from)
                .toList();
        List<Map<String, Object>> proctoring = proctoringEventRepository
                .findByScheduleIdOrderByTimestampAsc(schedule.getId())
                .stream()
                .map(ev -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("eventType", ev.getEventType());
                    m.put("details", ev.getDetails());
                    m.put("timestamp", ev.getTimestamp() != null ? ev.getTimestamp().toString() + "Z" : null);
                    return m;
                })
                .toList();

        Double overallScoreRaw = evaluation != null ? evaluation.getOverallScore() : null;
        Double normalizedScore = overallScoreRaw != null
                ? (overallScoreRaw <= 10.0 ? Math.round(overallScoreRaw * 100.0) / 10.0 : overallScoreRaw)
                : null;

        List<String> cameraRefs = filterScheduleReferences(schedule.getId(), schedule.getRecordReferences());
        List<String> screenRefs = filterScheduleReferences(schedule.getId(), schedule.getScreenRecordReferences());
        List<String> mobileRefs = filterScheduleReferences(schedule.getId(), schedule.getMobileRecordReferences());

        Map<String, Object> payload = new LinkedHashMap<>();
        populateBaseCandidateFields(
                payload,
                email,
                jobPrefix,
                user,
                application,
                jobPost,
                // The round actually sat: an L3 or L4 candidate is not "L2 Verified".
                "Technical Candidate (RightPath " + schedule.getEffectiveRound().shortName() + " Verified)",
                evaluation != null ? evaluation.getSummary() : null,
                collectSkills(jobPost, evaluation)
        );

        String roundShort = schedule.getEffectiveRound().shortName();
        String roundDisplay = schedule.getEffectiveRound().getDisplayName();

        // Full Interview Result Payload (L2 Technical or L3 Behavioural)
        payload.put("rightPathScheduleId", schedule.getId());
        payload.put("jobPrefix", jobPrefix);
        payload.put("jobTitle", jobPost != null ? jobPost.getJobTitle() : jobPrefix);
        payload.put("assessmentCategory", jobPost != null ? firstNonBlank(jobPost.getJobTitle(), roundDisplay + " Interview") : roundDisplay + " Interview");
        payload.put("interviewRound", schedule.getEffectiveRound().name());
        payload.put("interviewRoundLabel", roundDisplay);
        payload.put("interviewResult", schedule.getInterviewResult() != null ? schedule.getInterviewResult().name() : null);
        if (review != null) {
            payload.put("overriddenResult", review.getOverriddenResult() != null ? review.getOverriddenResult().name() : null);
            payload.put("overriddenBy", review.getReviewerEmail());
            payload.put("reviewerNotes", review.getNotes());
            payload.put("overrideReason", review.getOverrideReason());
        }
        payload.put("completionReason", schedule.getCompletionReason() != null ? schedule.getCompletionReason().name() : null);
        payload.put("warningCount", schedule.getWarningCount());
        payload.put("startedAt", schedule.getStartedAt() != null ? schedule.getStartedAt().toString() + "Z" : null);
        payload.put("endedAt", schedule.getEndedAt() != null ? schedule.getEndedAt().toString() + "Z" : null);
        payload.put("interviewerName", schedule.getInterviewerName());
        payload.put("recommendation", evaluation != null ? evaluation.getRecommendation() : null);
        payload.put("overallScoreRaw", overallScoreRaw);
        payload.put("rightPathScore", normalizedScore);
        payload.put("resultSummary", evaluation != null ? evaluation.getSummary() : null);
        payload.put("resultReason", evaluation != null ? evaluation.getResultReason() : null);
        payload.put("evaluationJson", schedule.getEvaluationJson());
        payload.put("evaluation", evaluation);
        payload.put("transcript", transcript);
        payload.put("proctoringEvents", proctoring);

        // Video references
        payload.put("cameraRecordReferences", cameraRefs);
        payload.put("screenRecordReferences", screenRefs);
        payload.put("mobileRecordReferences", mobileRefs);
        payload.put("videoName", "RightPath_" + roundShort + "_" + jobPrefix + "_Interview.webm");

        return payload;
    }

    private void populateBaseCandidateFields(
            Map<String, Object> payload,
            String email,
            String jobPrefix,
            Users user,
            JobApplicationForCandidate application,
            JobPost jobPost,
            String defaultHeadline,
            String summary,
            List<String> skills) {
        String firstName = firstNonBlank(
                application != null ? application.getFirstName() : null,
                user != null ? user.getFirstName() : null,
                email.split("@")[0]
        );
        String lastName = firstNonBlank(
                application != null ? application.getLastName() : null,
                user != null ? user.getLastName() : null,
                "Candidate"
        );
        String phone = firstNonBlank(
                application != null ? application.getMobileNumber() : null,
                user != null ? user.getMobileNumber() : null
        );
        String location = application != null ? application.getAddress() : null;
        String headline = firstNonBlank(
                application != null ? application.getJobRole() : null,
                jobPost != null ? jobPost.getJobTitle() : null,
                defaultHeadline
        );
        Integer expMonths = parseExperienceMonths(application != null ? application.getExperience() : null);

        // StrengthOut matches people by email, so send it the way it will be compared: trimmed and lower-case. A
        // stray space or capital would otherwise be a different person to it, and a second record.
        String canonicalEmail = email.trim().toLowerCase(Locale.ROOT);
        payload.put("rightPathUserId", canonicalEmail);
        payload.put("email", canonicalEmail);
        payload.put("firstName", firstName);
        payload.put("lastName", lastName);
        payload.put("phone", phone);
        payload.put("headline", headline);
        payload.put("summary", summary);
        payload.put("currentLocation", location);
        payload.put("totalExperienceMonths", expMonths);
        payload.put("skills", skills);
        payload.put("preferredRole", jobPost != null ? firstNonBlank(jobPost.getRole(), jobPost.getJobTitle()) : headline);
        payload.put("workType", jobPost != null ? jobPost.getJobType() : null);

        if (user != null && user.getProfileImage() != null && user.getProfileImage().length > 0 && user.getProfileImage().length <= 2 * 1024 * 1024) {
            payload.put("avatarUrl", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(user.getProfileImage()));
        }

        // Only transfer the resume attached to this job application, never another job's latest resume.
        resumeService.getResumeForJobApplication(email, jobPrefix)
                .filter(resume -> resume.data().length <= MAX_RESUME_SYNC_BYTES)
                .ifPresent(resume -> {
                    payload.put("resumeName", resume.fileName());
                    payload.put("resumeContentType", resume.contentType());
                    payload.put("resumeBase64", Base64.getEncoder().encodeToString(resume.data()));
                });
    }

    static List<String> filterScheduleReferences(Long scheduleId, String stored) {
        if (stored == null || stored.isBlank()) {
            return List.of();
        }
        List<String> listed = Arrays.stream(stored.split("\\R"))
                .map(String::trim)
                .filter(ref -> !ref.isEmpty())
                .toList();
        String ownFolder = "/interview-" + scheduleId + "/";
        List<String> scoped = listed.stream()
                .filter(ref -> ("/" + ref).contains(ownFolder))
                .toList();
        if (scoped.size() != listed.size()) {
            log.warn("Ignored {} recording reference(s) not scoped to interview {}", listed.size() - scoped.size(), scheduleId);
        }
        return scoped;
    }

    private VoiceEvaluationResult parseEvaluation(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return EVALUATION_MAPPER.readValue(json, VoiceEvaluationResult.class);
        } catch (Exception e) {
            return null;
        }
    }

    private List<String> collectSkills(JobPost jobPost, VoiceEvaluationResult evaluation) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        if (jobPost != null && jobPost.getKeySkills() != null && !jobPost.getKeySkills().isBlank()) {
            for (String s : jobPost.getKeySkills().split("[,;\\n]+")) {
                if (!s.trim().isEmpty()) set.add(s.trim());
            }
        }
        if (evaluation != null && evaluation.getSkillScores() != null) {
            for (VoiceEvaluationResult.SkillScore ss : evaluation.getSkillScores()) {
                if (ss.getSkill() != null && !ss.getSkill().isBlank() && ss.isAssessed()) {
                    set.add(ss.getSkill().trim());
                }
            }
        }
        return new ArrayList<>(set);
    }

    private Integer parseExperienceMonths(String exp) {
        if (exp == null || exp.isBlank()) return 0;
        String lower = exp.toLowerCase(Locale.ROOT).trim();
        if (lower.contains("fresher") || lower.equals("0")) return 0;
        Matcher m = Pattern.compile("(\\d+(?:\\.\\d+)?)").matcher(lower);
        if (!m.find()) return 0;
        double val = Double.parseDouble(m.group(1));
        if (lower.contains("month") && !lower.contains("year")) {
            return (int) Math.round(val);
        }
        return (int) Math.round(val * 12);
    }

    private Assessment findLatestAssessment(List<Assessment> assessments, AssessmentType type) {
        Assessment latestAny = null;
        Assessment latestAttended = null;
        for (Assessment a : assessments) {
            if (a.getAssessmentType() == type) {
                latestAny = a;
                if (a.isExamAttended()) {
                    latestAttended = a;
                }
            }
        }
        return latestAttended != null ? latestAttended : latestAny;
    }

    private Result findLatestResult(List<Result> results, AssessmentType type) {
        Result latest = null;
        for (Result r : results) {
            if (r.getAssessmentType() == type) {
                latest = r;
            }
        }
        return latest;
    }

    private Map<String, Object> buildAptitudeReport(Assessment assessment, Result result, boolean present) {
        Map<String, Object> out = new LinkedHashMap<>();
        int passPercentage = assessment != null
                ? assessment.effectivePassPercentage()
                : Assessment.DEFAULT_PASS_PERCENTAGE;

        if (!present) {
            out.put("present", false);
            out.put("passPercentage", passPercentage);
            out.put("verdict", "NOT_STARTED");
            return out;
        }

        List<Map<String, Object>> rawQuestions = new ArrayList<>();
        Map<String, Object> submissionMeta = new LinkedHashMap<>();
        if (result != null && result.getResultsJson() != null && !result.getResultsJson().isBlank()) {
            splitResultsArrayAndMeta(result.getResultsJson(), rawQuestions, submissionMeta);
        }

        List<Map<String, Object>> normalizedQuestions = new ArrayList<>();
        Map<String, int[]> bandCounts = new LinkedHashMap<>(); // [total, correct, answered]
        int correctCount = 0;
        int answeredCount = 0;

        for (int i = 0; i < rawQuestions.size(); i++) {
            Map<String, Object> q = rawQuestions.get(i);
            String qText = firstNonBlank(
                    asString(q.get("questionText")),
                    asString(q.get("question")),
                    asString(q.get("title")),
                    "Question " + (i + 1)
            );
            String selected = asString(q.get("selectedAnswer"));
            String correctAns = asString(q.get("correctAnswer"));
            boolean answered = selected != null && !selected.isBlank();
            boolean isCorrect = Boolean.TRUE.equals(q.get("isCorrect")) || Boolean.TRUE.equals(q.get("correct"));
            String rawBand = firstNonBlank(asString(q.get("Difficulty")), asString(q.get("difficulty")), asString(q.get("category")));
            String band = normalizeBand(rawBand);

            if (isCorrect) correctCount++;
            if (answered) answeredCount++;

            int[] stats = bandCounts.computeIfAbsent(band, k -> new int[3]);
            stats[0]++;
            if (isCorrect) stats[1]++;
            if (answered) stats[2]++;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("number", i + 1);
            item.put("question", qText);
            if (q.get("options") != null) item.put("options", q.get("options"));
            item.put("selectedAnswer", selected);
            item.put("correctAnswer", correctAns);
            item.put("isCorrect", isCorrect);
            item.put("answered", answered);
            item.put("band", band);
            if (rawBand != null) item.put("difficulty", rawBand);
            normalizedQuestions.add(item);
        }

        int totalQuestions = normalizedQuestions.size();
        Double pct = null;
        if (result != null) {
            if (result.getPercentage() != null && !result.getPercentage().isNaN()) {
                pct = clampPercent(result.getPercentage());
            } else if (result.getTotalMarks() != null && result.getTotalMarks() > 0 && result.getScore() != null) {
                pct = clampPercent((result.getScore() / result.getTotalMarks()) * 100.0);
            } else if (totalQuestions > 0) {
                pct = clampPercent((correctCount * 100.0) / totalQuestions);
            } else if (result.getScore() != null && result.getScore() <= 100.0) {
                pct = clampPercent(result.getScore());
            }
        }
        if (pct == null) pct = 0.0;

        boolean passed = pct >= passPercentage;
        List<Map<String, Object>> bands = bandCounts.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, int[]> e) -> bandRank(e.getKey()))
                        .thenComparing(Map.Entry::getKey))
                .map(e -> {
                    int[] s = e.getValue();
                    Map<String, Object> b = new LinkedHashMap<>();
                    b.put("name", e.getKey());
                    b.put("total", s[0]);
                    b.put("correct", s[1]);
                    b.put("answered", s[2]);
                    b.put("pct", s[0] > 0 ? Math.round((s[1] * 100.0) / s[0]) : 0);
                    return b;
                })
                .toList();

        Map<String, Object> summaryMap = new LinkedHashMap<>();
        summaryMap.put("total", totalQuestions);
        summaryMap.put("correct", correctCount);
        summaryMap.put("incorrect", totalQuestions - correctCount);
        summaryMap.put("answered", answeredCount);
        summaryMap.put("unanswered", totalQuestions - answeredCount);
        summaryMap.put("accuracy", totalQuestions > 0 ? Math.round((correctCount * 100.0) / totalQuestions) : Math.round(pct));

        out.put("present", true);
        out.put("percentage", round1Decimal(pct));
        out.put("passPercentage", passPercentage);
        out.put("passed", passed);
        out.put("verdict", passed ? "PASSED" : "FAILED");
        out.put("earnedMarks", result != null ? result.getScore() : null);
        out.put("totalMarks", result != null ? result.getTotalMarks() : null);
        out.put("submittedAt", result != null && result.getSubmittedAt() != null ? result.getSubmittedAt().toString() + "Z" : null);
        out.put("submissionMeta", submissionMeta.isEmpty() ? null : submissionMeta);
        out.put("summary", summaryMap);
        out.put("bands", bands);
        out.put("questions", normalizedQuestions);
        return out;
    }

    private Map<String, Object> buildCodingReport(
            Assessment assessment,
            Result result,
            List<CodeSubmission> allSubmissions,
            boolean present) {
        Map<String, Object> out = new LinkedHashMap<>();
        int passPercentage = assessment != null
                ? assessment.effectivePassPercentage()
                : Assessment.DEFAULT_PASS_PERCENTAGE;

        if (!present) {
            out.put("present", false);
            out.put("passPercentage", passPercentage);
            out.put("verdict", "NOT_STARTED");
            return out;
        }

        List<Map<String, Object>> paperQuestions = parseJsonArray(assessment != null ? assessment.getQuestionPaper() : null);
        List<Map<String, Object>> fallbackItems = new ArrayList<>();
        Map<String, Object> submissionMeta = new LinkedHashMap<>();
        if (result != null && result.getResultsJson() != null && !result.getResultsJson().isBlank()) {
            splitResultsArrayAndMeta(result.getResultsJson(), fallbackItems, submissionMeta);
        }

        List<CodeSubmission> scopedSubmissions = allSubmissions;
        if (assessment != null && assessment.getId() != null) {
            String targetId = String.valueOf(assessment.getId());
            List<CodeSubmission> exact = allSubmissions.stream()
                    .filter(cs -> targetId.equals(cs.getAssessmentId()))
                    .toList();
            if (!exact.isEmpty()) {
                scopedSubmissions = exact;
            }
        }

        Map<String, CodeSubmission> submissionsByQuestion = new LinkedHashMap<>();
        for (CodeSubmission cs : scopedSubmissions) {
            if (cs.getQuestionId() != null) {
                submissionsByQuestion.putIfAbsent(cs.getQuestionId(), cs);
            }
        }

        List<Map<String, Object>> problemRows = new ArrayList<>();
        Set<String> matchedSubKeys = new HashSet<>();

        int sourceIdx = 0;
        for (Map<String, Object> pq : paperQuestions) {
            sourceIdx++;
            String qId = firstNonBlank(asString(pq.get("id")), asString(pq.get("questionId")), String.valueOf(sourceIdx));
            CodeSubmission sub = submissionsByQuestion.get(qId);
            if (sub == null && pq.get("title") != null) {
                sub = submissionsByQuestion.get(asString(pq.get("title")));
            }
            if (sub != null && sub.getQuestionId() != null) {
                matchedSubKeys.add(sub.getQuestionId());
            }
            problemRows.add(buildCodingProblemRow(sourceIdx, qId, pq, sub));
        }

        for (CodeSubmission cs : scopedSubmissions) {
            if (cs.getQuestionId() != null && matchedSubKeys.contains(cs.getQuestionId())) {
                continue;
            }
            sourceIdx++;
            problemRows.add(buildCodingProblemRow(sourceIdx, cs.getQuestionId(), Map.of(), cs));
        }

        int totalTests = 0;
        int passedTests = 0;
        int solvedCount = 0;
        int attemptedCount = 0;
        Map<String, int[]> bandStats = new LinkedHashMap<>(); // [totalProblems, solvedProblems, passedTests, totalTests]

        for (Map<String, Object> row : problemRows) {
            boolean rowAttempted = Boolean.TRUE.equals(row.get("attempted"));
            boolean rowSolved = Boolean.TRUE.equals(row.get("solved"));
            int rowPassed = ((Number) row.getOrDefault("passedTests", 0)).intValue();
            int rowTotal = ((Number) row.getOrDefault("totalTests", 0)).intValue();

            if (rowAttempted) attemptedCount++;
            if (rowSolved) solvedCount++;
            passedTests += rowPassed;
            totalTests += rowTotal;

            String band = String.valueOf(row.getOrDefault("band", "General"));
            int[] bs = bandStats.computeIfAbsent(band, k -> new int[4]);
            bs[0]++;
            if (rowSolved) bs[1]++;
            bs[2] += rowPassed;
            bs[3] += rowTotal;
        }

        Double pct = null;
        if (result != null && result.getPercentage() != null && !result.getPercentage().isNaN()) {
            pct = clampPercent(result.getPercentage());
        } else if (totalTests > 0) {
            pct = clampPercent((passedTests * 100.0) / totalTests);
        } else if (!problemRows.isEmpty()) {
            pct = clampPercent((solvedCount * 100.0) / problemRows.size());
        }
        if (pct == null) pct = 0.0;

        boolean passed = pct >= passPercentage;

        List<Map<String, Object>> bands = bandStats.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, int[]> e) -> bandRank(e.getKey()))
                        .thenComparing(Map.Entry::getKey))
                .map(e -> {
                    int[] s = e.getValue();
                    Map<String, Object> b = new LinkedHashMap<>();
                    b.put("name", e.getKey());
                    b.put("total", s[0]);
                    b.put("solved", s[1]);
                    b.put("passedTests", s[2]);
                    b.put("totalTests", s[3]);
                    int bPct = s[3] > 0 ? (int) Math.round((s[2] * 100.0) / s[3]) : (s[0] > 0 ? (int) Math.round((s[1] * 100.0) / s[0]) : 0);
                    b.put("pct", bPct);
                    return b;
                })
                .toList();

        Map<String, Object> summaryMap = new LinkedHashMap<>();
        summaryMap.put("problemsTotal", problemRows.size());
        summaryMap.put("problemsAttempted", attemptedCount);
        summaryMap.put("problemsSolved", solvedCount);
        summaryMap.put("passedTests", passedTests);
        summaryMap.put("totalTests", totalTests);

        LocalDateTime codingSubmittedAt = result != null && result.getSubmittedAt() != null
                ? result.getSubmittedAt()
                : scopedSubmissions.stream().map(CodeSubmission::getCreatedAt).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);

        out.put("present", true);
        out.put("percentage", round1Decimal(pct));
        out.put("passPercentage", passPercentage);
        out.put("passed", passed);
        out.put("verdict", passed ? "PASSED" : "FAILED");
        out.put("earnedMarks", result != null ? result.getScore() : null);
        out.put("totalMarks", result != null ? result.getTotalMarks() : null);
        out.put("submittedAt", codingSubmittedAt != null ? codingSubmittedAt.toString() + "Z" : null);
        out.put("submissionMeta", submissionMeta.isEmpty() ? null : submissionMeta);
        out.put("summary", summaryMap);
        out.put("bands", bands);
        out.put("problems", problemRows);
        return out;
    }

    private Map<String, Object> buildCodingProblemRow(int number, String qId, Map<String, Object> pq, CodeSubmission sub) {
        String title = firstNonBlank(
                asString(pq.get("title")),
                asString(pq.get("questionName")),
                asString(pq.get("name")),
                qId != null ? "Problem " + qId : "Problem " + number
        );
        String rawBand = firstNonBlank(asString(pq.get("Difficulty")), asString(pq.get("difficulty")), asString(pq.get("category")));
        String band = normalizeBand(rawBand);

        Object rawTestCases = pq.get("testCases") != null ? pq.get("testCases") : pq.get("test_cases");
        int paperTestCount = (rawTestCases instanceof Collection<?> col) ? col.size() : 0;

        List<TestResultEntity> testEntities = sub != null && sub.getTestResults() != null
                ? sub.getTestResults().stream()
                    .sorted(Comparator.comparing(TestResultEntity::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList()
                : List.of();

        int passedTests = 0;
        List<Map<String, Object>> testCaseRows = new ArrayList<>();
        int tcIdx = 0;
        for (TestResultEntity tr : testEntities) {
            tcIdx++;
            boolean trPassed = Boolean.TRUE.equals(tr.getPassed());
            if (trPassed) passedTests++;
            Map<String, Object> tc = new LinkedHashMap<>();
            tc.put("number", tcIdx);
            tc.put("input", tr.getInput());
            tc.put("expectedOutput", tr.getExpectedOutput());
            tc.put("actualOutput", tr.getActualOutput());
            tc.put("passed", trPassed);
            tc.put("status", firstNonBlank(tr.getStatus(), trPassed ? "PASSED" : "FAILED"));
            if (tr.getErrorMessage() != null && !tr.getErrorMessage().isBlank()) {
                tc.put("errorMessage", tr.getErrorMessage());
            }
            if (tr.getExecutionTimeMs() != null) {
                tc.put("executionTimeMs", tr.getExecutionTimeMs());
            }
            testCaseRows.add(tc);
        }

        int totalTests = Math.max(paperTestCount, testEntities.size());
        boolean attempted = sub != null && (sub.isAttempted() || (sub.getScript() != null && !sub.getScript().isBlank()) || !testEntities.isEmpty());
        boolean solved = sub != null && (Boolean.TRUE.equals(sub.getPassed()) || (totalTests > 0 && passedTests == totalTests));
        String status = solved ? "Solved" : (attempted ? "Attempted" : "Skipped");

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("number", number);
        row.put("questionId", qId);
        row.put("title", title);
        row.put("band", band);
        if (rawBand != null) row.put("difficulty", rawBand);
        row.put("language", sub != null ? sub.getLanguage() : null);
        row.put("attempted", attempted);
        row.put("solved", solved);
        row.put("status", status);
        row.put("passedTests", passedTests);
        row.put("totalTests", totalTests);
        row.put("script", sub != null ? sub.getScript() : null);
        row.put("testCases", testCaseRows);
        return row;
    }

    private void splitResultsArrayAndMeta(String rawJson, List<Map<String, Object>> itemsOut, Map<String, Object> metaOut) {
        try {
            List<Map<String, Object>> parsed = EVALUATION_MAPPER.readValue(rawJson, new TypeReference<>() {});
            for (Map<String, Object> entry : parsed) {
                if (Boolean.TRUE.equals(entry.get("__submissionMeta"))) {
                    metaOut.putAll(entry);
                } else {
                    itemsOut.add(entry);
                }
            }
        } catch (Exception e) {
            log.debug("Could not parse L1 resultsJson array: {}", e.getMessage());
        }
    }

    private List<Map<String, Object>> parseJsonArray(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) return List.of();
        try {
            return EVALUATION_MAPPER.readValue(rawJson, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private String buildL1SummaryText(
            Map<String, Object> aptitudeReport,
            Map<String, Object> codingReport,
            double overallScore,
            String overallVerdict) {
        List<String> parts = new ArrayList<>();
        if (Boolean.TRUE.equals(aptitudeReport.get("present"))) {
            parts.add("Aptitude: " + Math.round(((Number) aptitudeReport.get("percentage")).doubleValue()) + "% (" + aptitudeReport.get("verdict") + ")");
        }
        if (Boolean.TRUE.equals(codingReport.get("present"))) {
            parts.add("Coding: " + Math.round(((Number) codingReport.get("percentage")).doubleValue()) + "% (" + codingReport.get("verdict") + ")");
        }
        parts.add("Overall L1: " + Math.round(overallScore) + "% (" + overallVerdict + ")");
        return String.join(" · ", parts);
    }

    private String normalizeBand(String raw) {
        if (raw == null || raw.isBlank()) return "General";
        String key = raw.trim().toLowerCase(Locale.ROOT);
        return switch (key) {
            case "easy", "basic", "beginner", "simple", "low" -> "Basic";
            case "medium", "intermediate", "moderate" -> "Intermediate";
            case "hard", "advanced", "difficult", "expert", "complex", "high" -> "Advanced";
            default -> Character.toUpperCase(raw.trim().charAt(0)) + raw.trim().substring(1);
        };
    }

    private int bandRank(String band) {
        return switch (band) {
            case "Basic" -> 0;
            case "Intermediate" -> 1;
            case "Advanced" -> 2;
            default -> 3;
        };
    }

    private double clampPercent(double val) {
        return Math.min(100.0, Math.max(0.0, val));
    }

    private double round1Decimal(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private LocalDateTime latestTimestamp(LocalDateTime... candidates) {
        LocalDateTime best = null;
        for (LocalDateTime dt : candidates) {
            if (dt != null && (best == null || dt.isAfter(best))) {
                best = dt;
            }
        }
        return best;
    }

    private String asString(Object obj) {
        return obj == null ? null : String.valueOf(obj);
    }

    private String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }

    private String extractMessage(String rawBody, String fallback) {
        if (rawBody == null || rawBody.isBlank()) return fallback;
        try {
            JsonNode node = EVALUATION_MAPPER.readTree(rawBody);
            if (node.hasNonNull("message")) return node.get("message").asText();
            if (node.hasNonNull("error")) return node.get("error").asText();
        } catch (Exception ignored) {
            // Fall through
        }
        return fallback;
    }
}
