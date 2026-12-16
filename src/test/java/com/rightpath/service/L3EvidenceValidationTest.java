package com.rightpath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import com.rightpath.dto.voice.VoiceEvaluationResult;
import com.rightpath.entity.*;
import com.rightpath.enums.*;
import com.rightpath.repository.*;
import com.rightpath.util.*;

class L3EvidenceValidationTest {
    final CandidateInterviewScheduleRepository schedules = mock(CandidateInterviewScheduleRepository.class);
    final VoiceConversationEntryRepository repository = mock(VoiceConversationEntryRepository.class);
    final OpenAiStreamingService ai = mock(OpenAiStreamingService.class);
    final InterviewEvaluationService service;
    final CandidateInterviewSchedule schedule = new CandidateInterviewSchedule();
    L3EvidenceValidationTest() {
        var resolver = mock(PromptPlaceholderResolver.class);
        when(resolver.resolveJobPlaceholders("{{skills}}", "JOB")).thenReturn("Java");
        service = new InterviewEvaluationService(ai, schedules, repository, mock(JobPromptService.class),
                mock(EvaluationCategoryFormatter.class), mock(JobPromptRepository.class), resolver,
                new PromptInjectionGuard(), new InterviewReviewTriage());
        ReflectionTestUtils.setField(service, "levelProgression", new InterviewLevelProgression());
        schedule.setId(17L);
        schedule.setJobPrefix("JOB");
        schedule.setRound(InterviewRound.L3_ADVANCED_TECHNICAL);
        schedule.setInterviewResult(InterviewResult.PASSED);
    }
    VoiceEvaluationResult claimed() {
        return VoiceEvaluationResult.builder().overallScore(9).recommendation("HIRE").confidence(0.95)
                .skillScores(new ArrayList<>(List.of(VoiceEvaluationResult.SkillScore.builder().skill("java")
                        .score(9).assessed(true).highestLevel("EXPERT").build())))
                .categoryScores(new ArrayList<>()).build();
    }
    List<VoiceConversationEntry> qa(String level, String skill, int rating) {
        return List.of(VoiceConversationEntry.builder().role(ConversationRole.INTERVIEWER).content("question")
                        .skill(skill).level(level).build(),
                VoiceConversationEntry.builder().role(ConversationRole.CANDIDATE).content("answer")
                        .answerScore(rating).build());
    }
    @Test void advancedOnlyCannotBecomeAFinalSuitableResult() {
        var result = claimed();
        assertThat(service.validateL3Evidence(schedule, result, qa("ADVANCED", "Java", 9))).isFalse();
        assertThat(result.getAssessedScore()).isEqualTo(9.0);
        assertThat(result.getSkillScores().getFirst().getHighestLevel()).isEqualTo("ADVANCED");
        assertThat(result.getEvidenceLevel()).isEqualTo("INSUFFICIENT");
        assertThat(result.getMeetsPassMark()).isNull();
        assertThat(result.getRecommendation()).isNull();
        assertThat(result.getConfidence()).isNull();
        assertThat(schedule.getInterviewResult()).isEqualTo(InterviewResult.PENDING);
    }
    @Test void unrecordedLevelsCannotKeepTheGradersExpertClaim() {
        var result = claimed();
        assertThat(service.validateL3Evidence(schedule, result, qa(null, "Java", 9))).isFalse();
        assertThat(result.getSkillScores().getFirst().getHighestLevel()).isNull();
        assertThat(result.getAssessedScore()).isNull();
        assertThat(result.getCoverage()).isZero();
    }
    @Test void expertQuestionsOutsideTheJobDoNotEstablishJobSuitability() {
        var entries = new ArrayList<>(qa("ADVANCED", "Java", 9));
        entries.addAll(qa("EXPERT", "Photoshop", 10));
        assertThat(service.validateL3Evidence(schedule, claimed(), entries)).isFalse();
    }
    @Test void bothDepthsUseRecordedScoresAndReviewerCorrections() {
        var entries = new ArrayList<>(qa("ADVANCED", "Java", 8));
        entries.addAll(qa("EXPERT", "Java", 9));
        entries.getLast().setReviewedScore(2);
        var result = claimed();
        assertThat(service.validateL3Evidence(schedule, result, entries)).isTrue();
        assertThat(result.getOverallScore()).isEqualTo(5.0);
        assertThat(result.getMeetsPassMark()).isFalse();
        assertThat(result.getSkillScores().getFirst().getHighestLevel()).isEqualTo("ADVANCED");
    }
    @Test void cachedHighScoreIsValidatedWithoutAnotherModelCall() throws Exception {
        schedule.setEvaluationJson(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(claimed()));
        when(schedules.findById(17L)).thenReturn(Optional.of(schedule));
        when(repository.findByInterviewScheduleIdOrderByTimestampAsc(17L)).thenReturn(qa(null, "Java", 9));
        var result = service.evaluateInterview(17L);
        assertThat(result.getEvidenceLevel()).isEqualTo("INSUFFICIENT");
        assertThat(schedule.getInterviewResult()).isEqualTo(InterviewResult.PENDING);
        assertThat(schedule.getEvaluationJson()).contains("INSUFFICIENT");
        verifyNoInteractions(ai);
    }
}
