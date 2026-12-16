package com.rightpath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import com.rightpath.entity.*;
import com.rightpath.enums.*;
import com.rightpath.repository.*;
import com.rightpath.util.*;

class L3RecordedEvaluationTest {
    @Test
    void inflatedModelScoreIsReplacedByRecordedL3Answers() {
        var schedules = mock(CandidateInterviewScheduleRepository.class);
        var entries = mock(VoiceConversationEntryRepository.class);
        var ai = mock(OpenAiStreamingService.class);
        var formatter = mock(EvaluationCategoryFormatter.class);
        var resolver = mock(PromptPlaceholderResolver.class);
        var schedule = new CandidateInterviewSchedule();
        schedule.setId(17L);
        schedule.setJobPrefix("JOB");
        schedule.setRound(InterviewRound.L3_ADVANCED_TECHNICAL);
        when(schedules.findById(17L)).thenReturn(Optional.of(schedule));
        when(resolver.resolveJobPlaceholders(anyString(), eq("JOB"))).thenReturn("Java, SQL");
        when(resolver.resolveJobPlaceholders("{{skills}}", "JOB")).thenReturn("Java, SQL");
        when(formatter.getCategories("JOB", InterviewRound.L3_ADVANCED_TECHNICAL))
                .thenReturn(List.of(EvaluationCategory.builder().categoryName("Technical Skills").weight(100).build()));
        when(entries.findByInterviewScheduleIdOrderByTimestampAsc(17L)).thenReturn(List.of(
                VoiceConversationEntry.builder().role(ConversationRole.INTERVIEWER).content("Java internals?")
                        .skill("Java").level("ADVANCED").build(),
                VoiceConversationEntry.builder().role(ConversationRole.CANDIDATE).content("An incomplete explanation")
                        .answerScore(4).build(),
                VoiceConversationEntry.builder().role(ConversationRole.INTERVIEWER).content("SQL isolation?")
                        .skill("SQL").level("EXPERT").build(),
                VoiceConversationEntry.builder().role(ConversationRole.CANDIDATE).content("Another incomplete answer")
                        .answerScore(2).build()));
        when(ai.chatCompletion(anyList(), anyInt(), anyDouble(), anyBoolean(), any()))
                .thenReturn("""
                    {"overallScore":9,"recommendation":"HIRE","confidence":0.9,
                    "categoryScores":[{"category":"Technical Skills","score":9,"weight":1,"questionNumbers":[1,2]}]}
                    """);
        var service = new InterviewEvaluationService(ai, schedules, entries, mock(JobPromptService.class),
                formatter, mock(JobPromptRepository.class), resolver, new PromptInjectionGuard(),
                new InterviewReviewTriage());
        ReflectionTestUtils.setField(service, "levelProgression", new InterviewLevelProgression());
        var result = service.evaluateInterview(17L);
        assertThat(result.getScoreBasis()).isEqualTo("JD_SKILLS");
        assertThat(result.getOverallScore()).isEqualTo(3.0);
        assertThat(result.getSkillScores()).hasSize(2);
        assertThat(result.getMeetsPassMark()).isFalse();
        assertThat(schedule.getEvaluationJson()).contains("JD_SKILLS");
    }
}
