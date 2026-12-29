package com.rightpath.service.learning.practice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rightpath.entity.learning.PracticeItem;
import com.rightpath.enums.AssessmentType;
import com.rightpath.repository.learning.PracticeItemRepository;
import com.rightpath.service.QuestionBankTracker;
import com.rightpath.service.learning.LearningAi;
import com.rightpath.service.learning.practice.PracticeCatalog.Subject;
import com.rightpath.service.learning.practice.PracticeCatalog.Topic;
import com.rightpath.service.learning.practice.PracticeGenerator.CodingAnswer;
import com.rightpath.service.learning.practice.PracticeGenerator.CodingContent;
import com.rightpath.service.learning.practice.PracticeGenerator.Draft;

/**
 * Adds coding questions to the question bank when a candidate has practised everything in it, or it is empty.
 *
 * <p>First, problems the practice hub already wrote for other candidates, which cost nothing. Then new ones for the
 * job's skills; each new problem's solution is run before it is kept. Both stay in the bank, so the next candidate
 * uses them without another AI call.</p>
 */
@Service
public class CodingQuestionSupply {

    private static final Logger log = LoggerFactory.getLogger(CodingQuestionSupply.class);

    /** Who the bank says added these questions. */
    static final String ACTOR = "learning-coding-practice";

    private static final int REUSE_LIMIT = 20;
    private static final int MAX_AI_CALLS = 2;

    private final PracticeItemRepository items;
    private final PracticeGenerator generator;
    private final QuestionBankTracker tracker;
    private final LearningAi ai;
    private final ObjectMapper json;

    public CodingQuestionSupply(PracticeItemRepository items, PracticeGenerator generator, QuestionBankTracker tracker,
            LearningAi ai, ObjectMapper json) {
        this.items = items;
        this.generator = generator;
        this.tracker = tracker;
        this.ai = ai;
        this.json = json;
    }

    /** Problems the practice hub wrote for other candidates. */
    public void reuse(String email, String job, List<String> skills) {
        ArrayNode paper = json.createArrayNode();
        for (Subject s : subjects(skills)) {
            List<PracticeItem> found = new ArrayList<>(
                    items.findTop200ByKindAndSubjectKeyOrderByIdDesc(PracticeItem.CODING, s.key()));
            // The candidate's own are left out: they may have solved them already.
            found.removeIf(i -> email.equalsIgnoreCase(i.getCandidateEmail()));
            Collections.shuffle(found);
            for (PracticeItem i : found) {
                if (paper.size() >= REUSE_LIMIT) {
                    break;
                }
                paper.add(question(i.getTitle(), i.getDifficulty(), ai.fromJson(i.getContentJson(), CodingContent.class),
                        ai.fromJson(i.getAnswerJson(), CodingAnswer.class)));
            }
        }
        keep(job, paper);
    }

    /** Writes new problems until there are {@code needed}, or the calls run out. Can take a few minutes. */
    public void write(String job, List<String> skills, int needed, List<String> knownTitles) {
        List<Subject> subjects = new ArrayList<>(subjects(skills));
        Collections.shuffle(subjects);
        int added = 0;
        for (int call = 0; call < MAX_AI_CALLS && added < needed; call++) {
            Subject s = subjects.get(call % subjects.size());
            List<Topic> topics = s.topics().stream().filter(t -> !PracticeGenerator.THEORY_ONLY.contains(t.key()))
                    .toList();
            Topic topic = topics.get(ThreadLocalRandom.current().nextInt(topics.size()));
            try {
                ArrayNode paper = json.createArrayNode();
                for (Draft d : generator.generate(s, topic, 1, knownTitles)) {
                    if (PracticeItem.CODING.equals(d.kind())) {
                        paper.add(question(d.title(), d.difficulty(), (CodingContent) d.content(),
                                (CodingAnswer) d.answer()));
                    }
                }
                added += keep(job, paper);
            } catch (RuntimeException e) {
                log.warn("Could not write coding questions on {}/{} for {}: {}", s.key(), topic.key(), job,
                        e.getMessage());
            }
        }
    }

    private int keep(String job, ArrayNode paper) {
        return paper.isEmpty() ? 0 : tracker.recordGenerated(job, AssessmentType.CODING, paper.toString(), ACTOR);
    }

    /** The job's programming subjects, or problem solving when it lists none. */
    static Set<Subject> subjects(List<String> skills) {
        Set<Subject> out = new LinkedHashSet<>();
        for (String skill : skills) {
            Subject s = PracticeService.subjectFor(skill);
            if (s != null && s.hasCoding()) {
                out.add(s);
            }
        }
        if (out.isEmpty()) {
            out.add(PracticeCatalog.subject("dsa").orElseThrow());
        }
        return out;
    }

    /** A practice problem in the shape of an L1 coding question. */
    private ObjectNode question(String title, String difficulty, CodingContent c, CodingAnswer a) {
        StringBuilder text = new StringBuilder(c.statement());
        section(text, "Input format", c.inputFormat());
        section(text, "Output format", c.outputFormat());
        section(text, "Constraints", c.constraints());
        ObjectNode q = json.createObjectNode();
        q.put("title", title);
        q.put("description", text.toString());
        q.put("Difficulty", difficulty);
        ArrayNode cases = q.putArray("testCases");
        c.samples().forEach(s -> cases.addObject().put("input", s.input()).put("expectedOutput", s.output()));
        a.tests().forEach(t -> cases.addObject().put("input", t.input()).put("expectedOutput", t.output()));
        if (!c.samples().isEmpty()) {
            q.put("sampleInput", c.samples().get(0).input());
            q.put("sampleOutput", c.samples().get(0).output());
        }
        return q;
    }

    private static void section(StringBuilder text, String heading, String body) {
        if (body != null && !body.isBlank()) {
            text.append("\n\n").append(heading).append(":\n").append(body);
        }
    }
}
