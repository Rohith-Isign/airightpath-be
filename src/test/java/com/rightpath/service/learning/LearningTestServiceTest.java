package com.rightpath.service.learning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.entity.learning.LearningTopic;
import com.rightpath.entity.learning.LearningTopicTest;
import com.rightpath.exceptions.AiServiceException;
import com.rightpath.repository.learning.LearningTopicTestRepository;
import com.rightpath.service.OpenAiService;

/** The marking and generation rules of topic tests, re-tests and the final test. */
class LearningTestServiceTest {

    private static LearningTestService.StoredQuestion q(String id, String topic, int correct) {
        return new LearningTestService.StoredQuestion(id, topic, "Topic " + topic, "Question " + id,
                List.of("a", "b", "c", "d"), correct, "because", "STANDARD");
    }

    @Test
    void unansweredQuestionsCountAsWrong() {
        var questions = List.of(q("1", "t", 0), q("2", "t", 1), q("3", "t", 2), q("4", "t", 3));
        var marked = LearningTestService.mark(questions, Map.of("1", 0, "2", 1));
        assertEquals(2, marked.correct());
        assertEquals(50, marked.score(), "two right out of four asked, not two out of two answered");
    }

    @Test
    void passMarkIsTheSameLineAsTheGapReport() {
        assertEquals(SkillGapAnalyzer.TARGET_SCORE, LearningTestService.PASS_MARK);
        var questions = List.of(q("1", "t", 0), q("2", "t", 0), q("3", "t", 0), q("4", "t", 0), q("5", "t", 0),
                q("6", "t", 0), q("7", "t", 0), q("8", "t", 0), q("9", "t", 0), q("10", "t", 0));
        Map<String, Integer> seven = new HashMap<>();
        for (int i = 1; i <= 7; i++) {
            seven.put(String.valueOf(i), 0);
        }
        assertTrue(LearningTestService.mark(questions, seven).perTopic().get(0).passed(), "7/10 passes");
        seven.remove("7");
        assertFalse(LearningTestService.mark(questions, seven).perTopic().get(0).passed(), "6/10 does not");
    }

    @Test
    void finalTestIsBrokenDownPerTopic() {
        var questions = List.of(q("1", "a", 0), q("2", "a", 0), q("3", "b", 0), q("4", "b", 0));
        var marked = LearningTestService.mark(questions, Map.of("1", 0, "2", 0, "3", 0));
        assertEquals(2, marked.perTopic().size());
        assertEquals(100, marked.perTopic().get(0).score());
        assertEquals(50, marked.perTopic().get(1).score());
        assertFalse(marked.perTopic().get(1).passed(), "topic b is named as one to revise");
    }

    @Test
    void answersOutsideTheTestAreRefused() {
        var questions = List.of(q("1", "t", 0));
        assertThrows(IllegalArgumentException.class,
                () -> LearningTestService.validAnswers(questions, Map.of("someone-elses", 0)));
        assertThrows(IllegalArgumentException.class,
                () -> LearningTestService.validAnswers(questions, Map.of("1", 7)));
    }

    @Test
    void anOpenTestIsResumedNotRerolled() {
        LearningTopicTest done = new LearningTopicTest();
        done.setKind(LearningTopicTest.KIND_TOPIC);
        done.setStatus(LearningTopicTest.SUBMITTED);
        LearningTopicTest open = new LearningTopicTest();
        open.setKind(LearningTopicTest.KIND_TOPIC);
        open.setStatus(LearningTopicTest.GENERATED);
        assertSame(open, LearningTestService.openTest(List.of(open, done), LearningTopicTest.KIND_TOPIC));
        assertNull(LearningTestService.openTest(List.of(open, done), LearningTopicTest.KIND_RETEST));
    }

    @Test
    void finalTestNeedsTheMcqPassMarkAndHalfTheCodingProblems() {
        org.junit.jupiter.api.Assertions.assertTrue(LearningTestService.finalPassed(80, 1, 2));
        org.junit.jupiter.api.Assertions.assertFalse(LearningTestService.finalPassed(80, 0, 2));
        org.junit.jupiter.api.Assertions.assertFalse(LearningTestService.finalPassed(60, 2, 2));
        org.junit.jupiter.api.Assertions.assertTrue(LearningTestService.finalPassed(70, 0, 0));
        org.junit.jupiter.api.Assertions.assertEquals(1, LearningTestService.codingToPass(1));
    }

    @Test
    void brokenAndDuplicateQuestionsAreDroppedAndTheAnswerSurvivesTheShuffle() throws Exception {
        LearningTestService service = new LearningTestService(null, null, mock(LearningTopicTestRepository.class),
                new LearningAi(mock(OpenAiService.class)), null);
        LearningTopic topic = new LearningTopic();
        topic.setTopicKey("topic-1");
        topic.setTitle("Inheritance");
        JsonNode root = new ObjectMapper().readTree("""
                {"questions":[
                  {"prompt":"Which keyword extends a class?","options":["extends","implements","super","this"],"correctIndex":0},
                  {"prompt":"Which keyword extends a class?","options":["extends","implements","super","this"],"correctIndex":0},
                  {"prompt":"Broken","options":["only one"],"correctIndex":0},
                  {"prompt":"Out of range","options":["a","b"],"correctIndex":5}
                ]}""");
        var questions = service.parseQuestions(root, Map.of(0, topic), 2);
        assertEquals(1, questions.size());
        var kept = questions.get(0);
        assertEquals("extends", kept.options().get(kept.correctIndex()));
        assertEquals("topic-1", kept.topicKey());

        JsonNode empty = new ObjectMapper().readTree("{\"questions\":[]}");
        assertThrows(AiServiceException.class, () -> service.parseQuestions(empty, Map.of(0, topic), 10));
    }
}
