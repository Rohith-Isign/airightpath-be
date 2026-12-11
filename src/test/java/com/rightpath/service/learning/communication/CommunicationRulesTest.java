package com.rightpath.service.learning.communication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rightpath.dto.learning.CommunicationDtos.SkillProgress;
import com.rightpath.entity.learning.CommunicationAttempt;
import com.rightpath.exceptions.AiServiceException;
import com.rightpath.service.learning.LearningAi;
import com.rightpath.service.learning.communication.CommunicationCatalog.Level;
import com.rightpath.service.learning.communication.CommunicationCatalog.Skill;

class CommunicationRulesTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final CommunicationGenerator generator = generator();

    private CommunicationGenerator generator() {
        LearningAi ai = mock(LearningAi.class);
        when(ai.mapper()).thenReturn(mapper);
        return new CommunicationGenerator(ai);
    }

    @Test
    void cefrBands() {
        assertThat(CommunicationCatalog.cefr(null)).isNull();
        assertThat(CommunicationCatalog.cefr(20)).isEqualTo("A1");
        assertThat(CommunicationCatalog.cefr(49)).isEqualTo("A2");
        assertThat(CommunicationCatalog.cefr(64)).isEqualTo("B1");
        assertThat(CommunicationCatalog.cefr(79)).isEqualTo("B2");
        assertThat(CommunicationCatalog.cefr(85)).isEqualTo("C1");
        assertThat(CommunicationCatalog.cefr(95)).isEqualTo("C2");
    }

    @Test
    void everySkillHasExercisesAtEveryLevelAndKeysAreUnique() {
        assertThat(CommunicationCatalog.TASKS).extracting(CommunicationCatalog.TaskType::key).doesNotHaveDuplicates();
        for (Skill s : Skill.values()) {
            for (Level l : Level.values()) {
                assertThat(CommunicationCatalog.TASKS.stream()
                        .anyMatch(t -> t.skill() == s && t.levels().contains(l)))
                        .as(s + " at " + l).isTrue();
            }
        }
    }

    @Test
    void onlyWellFormedQuestionsAreKeptAndOptionsKeepTheirAnswer() throws Exception {
        JsonNode source = mapper.readTree("""
                [{"question":"Pick the verb","options":["run","blue","fast","table"],"answerIndex":0,"explanation":"run is a verb"},
                 {"question":"Bad: 3 options","options":["a","b","c"],"answerIndex":0},
                 {"question":"Bad: duplicate","options":["a","a","b","c"],"answerIndex":1},
                 {"question":"Bad: index","options":["a","b","c","d"],"answerIndex":7}]""");
        ObjectNode task = mapper.createObjectNode();
        ObjectNode key = mapper.createObjectNode();
        int kept = generator.addQuestions(source, 1, task.putArray("q"), key.putArray("answers"),
                key.putArray("explanations"));
        assertThat(kept).isEqualTo(1);
        int answer = key.get("answers").get(0).asInt();
        assertThat(task.get("q").get(0).get("options").get(answer).asText()).isEqualTo("run");
        assertThatThrownBy(() -> generator.addQuestions(source, 2, mapper.createArrayNode(), mapper.createArrayNode(),
                mapper.createArrayNode())).isInstanceOf(AiServiceException.class);
    }

    @Test
    void questionsAreGradedOnTheServerAndBlanksAreWrong() throws Exception {
        JsonNode questions = mapper.readTree("[{\"question\":\"q1\",\"options\":[\"a\",\"b\",\"c\",\"d\"]},"
                + "{\"question\":\"q2\",\"options\":[\"a\",\"b\",\"c\",\"d\"]}]");
        JsonNode key = mapper.readTree("{\"answers\":[9,9,2,1],\"explanations\":[\"\",\"\",\"x\",\"y\"]}");
        ObjectNode r = generator.gradeQuestions(questions, key, Arrays.asList(0, 0, 2, -1), 2);
        assertThat(r.get("correct").asInt()).isEqualTo(1);
        assertThat(r.get("score").asInt()).isEqualTo(50);
        assertThat(r.get("review").get(1).get("selected").isNull()).isTrue();
    }

    @Test
    void speechMetricsAreCountedFromTheTranscript() {
        ObjectNode m = generator.speechMetrics("Um I am basically a developer, you know, and um I like Java", 30);
        assertThat(m.get("words").asInt()).isEqualTo(13);
        assertThat(m.get("wpm").asInt()).isEqualTo(26);
        assertThat(m.get("fillers").asInt()).isEqualTo(5); // um, basically, you know, um, like
        assertThat(m.get("fillerWords")).extracting(JsonNode::asText).contains("um", "basically", "you know");
    }

    @Test
    void feedbackScoreIsTheMeanOfClampedCriteria() throws Exception {
        JsonNode ai = mapper.readTree("""
                {"scores":{"grammar":150,"tone":50},"corrections":[{"original":"I is","better":"I am","why":"agreement"},
                {"original":"same","better":"same"}],"improved":"Better text"}""");
        ObjectNode r = generator.feedback(ai, List.of("grammar", "tone"));
        assertThat(r.get("score").asInt()).isEqualTo(75); // (100 + 50) / 2
        assertThat(r.get("corrections")).hasSize(1);
        assertThatThrownBy(() -> generator.feedback(ai, List.of("grammar", "missing")))
                .isInstanceOf(AiServiceException.class);
    }

    @Test
    void progressUsesTheLastFiveScoresAndCountsExamSections() {
        List<CommunicationAttempt> all = new ArrayList<>(); // newest first
        all.add(attempt("EXAM", 70));
        for (int s : new int[] { 90, 80, 70, 60, 50, 10 }) {
            all.add(attempt("SPEAKING", s));
        }
        all.add(attempt("WRITING", null)); // not submitted: ignored
        List<SkillProgress> p = CommunicationService.progress(all,
                exam -> Map.of("SPEAKING", 100, "READING", 40, "GRAMMAR", 99));

        SkillProgress speaking = p.stream().filter(x -> x.skill().equals("SPEAKING")).findFirst().orElseThrow();
        assertThat(speaking.attempts()).isEqualTo(7);
        assertThat(speaking.averageScore()).isEqualTo(80); // 100, 90, 80, 70, 60
        assertThat(speaking.bestScore()).isEqualTo(100);
        assertThat(speaking.trend().get(speaking.trend().size() - 1)).isEqualTo(100); // oldest → newest
        assertThat(p.stream().filter(x -> x.skill().equals("READING")).findFirst().orElseThrow().averageScore())
                .isEqualTo(40);
        assertThat(p.stream().filter(x -> x.skill().equals("WRITING")).findFirst().orElseThrow().attempts()).isZero();
        assertThat(p).extracting(SkillProgress::skill).doesNotContain("GRAMMAR");
    }

    private static CommunicationAttempt attempt(String skill, Integer score) {
        CommunicationAttempt a = new CommunicationAttempt();
        a.setSkill(skill);
        a.setScore(score);
        a.setStatus(score == null ? CommunicationAttempt.CREATED : CommunicationAttempt.SUBMITTED);
        a.setCreatedAt(LocalDateTime.now());
        a.setSubmittedAt(LocalDateTime.now());
        return a;
    }
}
