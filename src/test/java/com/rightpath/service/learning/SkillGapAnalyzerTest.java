package com.rightpath.service.learning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.EnumSet;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.rightpath.dto.learning.LearningDtos.SkillGap;
import com.rightpath.dto.learning.LearningDtos.SkillGapReport;
import com.rightpath.dto.learning.LearningDtos.SkillRoundScore;
import com.rightpath.dto.voice.VoiceEvaluationResult;
import com.rightpath.entity.CandidateInterviewSchedule;
import com.rightpath.entity.Result;
import com.rightpath.entity.VoiceConversationEntry;
import com.rightpath.enums.AssessmentType;
import com.rightpath.enums.AttemptStatus;
import com.rightpath.enums.ConversationRole;
import com.rightpath.enums.InterviewRound;
import com.rightpath.enums.ResultLevel;
import com.rightpath.repository.CandidateInterviewScheduleRepository;
import com.rightpath.repository.JobPostRepository;
import com.rightpath.repository.ResultRepository;
import com.rightpath.repository.VoiceConversationEntryRepository;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.service.InterviewReviewService;
import com.rightpath.service.OpenAiService;

/**
 * The gap report must trace every gap to recorded evidence, keep "never tested"
 * apart from "tested and weak", and never produce a skill the results did not name.
 */
class SkillGapAnalyzerTest {

    private static final String EMAIL = "cand@example.com";
    private static final String JOB = "JAVA01";

    private CandidateInterviewScheduleRepository schedules;
    private ResultRepository results;
    private VoiceConversationEntryRepository conversation;
    private SkillGapAnalyzer analyzer;
    private LearningAi ai;

    @BeforeEach
    void setUp() {
        schedules = mock(CandidateInterviewScheduleRepository.class);
        results = mock(ResultRepository.class);
        conversation = mock(VoiceConversationEntryRepository.class);
        JobPostRepository jobs = mock(JobPostRepository.class);
        InterviewReviewService reviews = mock(InterviewReviewService.class);
        LearningPlanRepository plans = mock(LearningPlanRepository.class);
        ai = new LearningAi(mock(OpenAiService.class));
        when(jobs.findByJobPrefix(anyString())).thenReturn(Optional.empty());
        when(reviews.find(anyLong())).thenReturn(Optional.empty());
        when(results.findByCandidateEmailAndJobPrefix(anyString(), anyString())).thenReturn(List.of());
        when(conversation.findByInterviewScheduleIdOrderByTimestampAsc(any())).thenReturn(List.of());
        // Every level released, unless a test says otherwise.
        LearningEntitlementService entitlements = mock(LearningEntitlementService.class);
        when(entitlements.visibleLevels(anyString(), anyString())).thenReturn(EnumSet.allOf(ResultLevel.class));
        analyzer = new SkillGapAnalyzer(schedules, results, jobs, conversation, reviews, plans, ai, entitlements);
    }

    private void interview(VoiceEvaluationResult eval) {
        CandidateInterviewSchedule s = CandidateInterviewSchedule.builder().id(1L).jobPrefix(JOB).email(EMAIL)
                .round(InterviewRound.L2_TECHNICAL).attemptStatus(AttemptStatus.COMPLETED)
                .endedAt(LocalDateTime.now()).evaluationJson(ai.toJson(eval)).build();
        when(schedules.findByEmailIgnoreCaseAndAttemptStatusAndEvaluationJsonIsNotNullAndDeletedAtIsNullOrderByEndedAtDesc(
                EMAIL, AttemptStatus.COMPLETED)).thenReturn(List.of(s));
    }

    /** Several rounds, newest first, the way the repository returns them. */
    private void rounds(List<InterviewRound> order, List<VoiceEvaluationResult> evals) {
        List<CandidateInterviewSchedule> list = new java.util.ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            list.add(CandidateInterviewSchedule.builder().id((long) (i + 1)).jobPrefix(JOB).email(EMAIL)
                    .round(order.get(i)).attemptStatus(AttemptStatus.COMPLETED)
                    .endedAt(LocalDateTime.now().minusDays(i)).evaluationJson(ai.toJson(evals.get(i))).build());
        }
        when(schedules.findByEmailIgnoreCaseAndAttemptStatusAndEvaluationJsonIsNotNullAndDeletedAtIsNullOrderByEndedAtDesc(
                EMAIL, AttemptStatus.COMPLETED)).thenReturn(list);
    }

    private static VoiceEvaluationResult.SkillScore skill(String name, double score, boolean assessed,
            List<Integer> questions) {
        return VoiceEvaluationResult.SkillScore.builder().skill(name).score(score).assessed(assessed)
                .questionNumbers(questions).feedback(name + " feedback").build();
    }

    @Test
    void weakSkillCarriesItsScoreQuestionsAndWhatWasMissed() {
        interview(VoiceEvaluationResult.builder().overallScore(5)
                .skillScores(List.of(skill("Spring Boot", 3.5, true, List.of(2, 4))))
                .answerNotes(List.of(VoiceEvaluationResult.AnswerNote.builder().questionNumber(2)
                        .missed("did not explain auto-configuration").build()))
                .build());

        SkillGapReport report = analyzer.analyze(EMAIL, JOB);

        SkillGap gap = report.gaps().get(0);
        assertEquals("Spring Boot", gap.skillName());
        assertEquals(35, gap.currentScore());
        assertEquals("WEAK", gap.status());
        assertEquals("HIGH", gap.priority());
        assertEquals(List.of(2, 4), gap.questionNumbers());
        assertTrue(gap.evidence().contains("Q2: did not explain auto-configuration"));
    }

    @Test
    void untestedSkillIsNotAssessedWithNoScoreRatherThanAZero() {
        interview(VoiceEvaluationResult.builder().overallScore(6)
                .skillScores(List.of(skill("Kafka", 0, false, List.of()))).build());

        SkillGap gap = analyzer.analyze(EMAIL, JOB).gaps().get(0);

        assertEquals("NOT_ASSESSED", gap.status());
        assertNull(gap.currentScore());
    }

    @Test
    void skillAtTheTargetIsAStrengthNotAGap() {
        interview(VoiceEvaluationResult.builder().overallScore(8)
                .skillScores(List.of(skill("SQL", 8, true, List.of(1)))).build());

        SkillGapReport report = analyzer.analyze(EMAIL, JOB);

        assertTrue(report.gaps().isEmpty());
        assertEquals("SQL", report.strengths().get(0).skillName());
        assertEquals(80, report.strengths().get(0).score());
    }

    @Test
    void aWithheldLevelContributesNothing() {
        interview(VoiceEvaluationResult.builder().overallScore(4)
                .skillScores(List.of(skill("Spring Boot", 3, true, List.of(1)))).build());
        Result l1 = new Result();
        l1.setAssessmentType(AssessmentType.APTITUDE);
        l1.setPercentage(85.0);
        l1.setJobPrefix(JOB);
        when(results.findByCandidateEmailAndJobPrefix(EMAIL, JOB)).thenReturn(List.of(l1));

        // L2 withheld, L1 released: the L2 interview leaves no score, gap or evidence behind.
        SkillGapReport report = analyzer.analyze(EMAIL, JOB, EnumSet.of(ResultLevel.L1));

        assertTrue(report.gaps().isEmpty());
        assertEquals(1, report.sources().size());
        assertEquals("L1_APTITUDE", report.sources().get(0).stage());
        assertEquals("Aptitude and reasoning", report.strengths().get(0).skillName());

        assertTrue(analyzer.analyze(EMAIL, JOB, EnumSet.noneOf(ResultLevel.class)).sources().isEmpty(),
                "nothing released, nothing shown");
    }

    @Test
    void onlySkillsNamedInTheResultsAppear() {
        interview(VoiceEvaluationResult.builder().overallScore(5)
                .skillScores(List.of(skill("REST APIs", 5, true, List.of(1)))).build());
        Result l1 = new Result();
        l1.setAssessmentType(AssessmentType.CODING);
        l1.setPercentage(40.0);
        l1.setJobPrefix(JOB);
        when(results.findByCandidateEmailAndJobPrefix(EMAIL, JOB)).thenReturn(List.of(l1));

        List<String> names = analyzer.analyze(EMAIL, JOB).gaps().stream().map(SkillGap::skillName).toList();

        assertEquals(2, names.size());
        assertTrue(names.contains("REST APIs"));
        assertTrue(names.contains("Coding and problem solving"));
    }

    @Test
    void skippedQuestionsAreCountedOnTheSource() {
        interview(VoiceEvaluationResult.builder().overallScore(5).skillScores(List.of()).build());
        VoiceConversationEntry asked = new VoiceConversationEntry();
        asked.setRole(ConversationRole.INTERVIEWER);
        asked.setTopic("Docker");
        VoiceConversationEntry skipped = new VoiceConversationEntry();
        skipped.setRole(ConversationRole.CANDIDATE);
        skipped.setContent("[NO RESPONSE - SKIPPED]");
        when(conversation.findByInterviewScheduleIdOrderByTimestampAsc(1L)).thenReturn(List.of(asked, skipped));

        var source = analyzer.analyze(EMAIL, JOB).sources().get(0);

        assertEquals(1, source.unansweredCount());
        assertEquals(List.of("Docker"), source.unansweredTopics());
        assertFalse(source.humanReviewed());
    }

    @Test
    void aSkillScoredInTwoRoundsKeepsBothReadingsSoTheRoadmapCanShowTheTrend() {
        rounds(List.of(InterviewRound.L3_ADVANCED_TECHNICAL, InterviewRound.L2_TECHNICAL),
                List.of(VoiceEvaluationResult.builder().overallScore(6)
                        .skillScores(List.of(skill("Data Structures", 4.1, true, List.of(1)))).build(),
                        VoiceEvaluationResult.builder().overallScore(6)
                                .skillScores(List.of(skill("Data Structures", 5.5, true, List.of(1)))).build()));

        SkillGapReport report = analyzer.analyze(EMAIL, JOB);

        // The gap shows the newest reading only, as before.
        assertEquals(41, report.gaps().get(0).currentScore());
        assertEquals("L3_ADVANCED_TECHNICAL", report.gaps().get(0).sourceStage());
        // The round scores keep both, so a falling skill is visible.
        assertEquals(List.of(new SkillRoundScore("Data Structures", "L3_ADVANCED_TECHNICAL", 41),
                new SkillRoundScore("Data Structures", "L2_TECHNICAL", 55)), report.roundScores());
    }

    @Test
    void anUntestedSkillGetsNoRoundScore() {
        interview(VoiceEvaluationResult.builder().overallScore(6)
                .skillScores(List.of(skill("Kafka", 0, false, List.of()))).build());

        assertTrue(analyzer.analyze(EMAIL, JOB).roundScores().isEmpty());
    }

    @Test
    void aWithheldRoundContributesNoRoundScore() {
        interview(VoiceEvaluationResult.builder().overallScore(6)
                .skillScores(List.of(skill("Spring Boot", 4, true, List.of(1)))).build());

        assertTrue(analyzer.analyze(EMAIL, JOB, EnumSet.of(ResultLevel.L1)).roundScores().isEmpty());
    }

    @Test
    void savedRoadmapsShowTheCurrentWordingForSkillsNoInterviewScored() {
        String old = "No question in the L2 technical interview tested this, so there is no score for it — it is a gap in coverage, not a low mark.";
        assertEquals(SkillGapAnalyzer.TO_IMPROVE, SkillGapAnalyzer.currentWording(old));
        assertEquals("Q2: weak. " + SkillGapAnalyzer.TO_IMPROVE, SkillGapAnalyzer.currentWording("Q2: weak. " + old));
        assertEquals("Q2: did not explain joins", SkillGapAnalyzer.currentWording("Q2: did not explain joins"));
        assertEquals(null, SkillGapAnalyzer.currentWording(null));
    }
}
