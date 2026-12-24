package com.rightpath.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.rightpath.entity.EvaluationCategory;
import com.rightpath.enums.InterviewRound;
import com.rightpath.repository.EvaluationCategoryRepository;

class SkillWeightageSkillsTest {

    private static EvaluationCategory cat(String name, double weight) {
        return EvaluationCategory.builder().categoryName(name).weight(weight).build();
    }

    private EvaluationCategoryFormatter formatterWith(List<EvaluationCategory> configured) {
        // Only the shared list is configured; the round's own list is empty.
        var repo = (EvaluationCategoryRepository) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {EvaluationCategoryRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAllByJobPrefixAndRoundIsNull" -> configured;
                    case "findAllByJobPrefixAndRound" -> List.of();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return new EvaluationCategoryFormatter(repo);
    }

    @Test
    void weightedSkillsDecideTheListHeaviestFirstEvenWhenNotInTheSkillsField() {
        var formatter = formatterWith(List.of(cat("sql", 30), cat("Java", 50), cat("Docker", 20)));
        assertEquals(List.of("Java", "SQL", "Docker"),
                formatter.skillsFor("J1", InterviewRound.L2_TECHNICAL, List.of("Java", "SQL")));
    }

    @Test
    void aZeroWeightSkillIsNotAsked() {
        var formatter = formatterWith(List.of(cat("Java", 100), cat("HTML", 0)));
        assertEquals(List.of("Java"), formatter.skillsFor("J1", InterviewRound.L2_TECHNICAL, List.of("Java", "HTML")));
    }

    @Test
    void broadScoringCategoriesAreNotTakenForSkills() {
        var formatter = formatterWith(List.of(cat("Technical Skills", 60), cat("Communication", 40)));
        assertEquals(List.of("Java", "SQL"),
                formatter.skillsFor("J1", InterviewRound.L2_TECHNICAL, List.of("Java", "SQL")));
    }

    @Test
    void withNoConfiguredCategoriesTheJobsOwnListStands() {
        var formatter = formatterWith(List.of());
        assertEquals(List.of("Java"), formatter.skillsFor("J1", InterviewRound.L2_TECHNICAL, List.of("Java")));
    }

    @Test
    void aSkillWeightageMustNameEveryJobSkillExactlyOnce() {
        List<String> job = List.of("Java", "SQL", "HTML");
        assertEquals(null, EvaluationCategoryFormatter.skillWeightageProblem(List.of("html", "Java", "SQL"), job));
        // Not a skill weightage at all: behavioural or broad categories are left alone.
        assertEquals(null, EvaluationCategoryFormatter.skillWeightageProblem(List.of("Communication", "Ownership"), job));
        org.junit.jupiter.api.Assertions.assertNotNull(
                EvaluationCategoryFormatter.skillWeightageProblem(List.of("Java", "SQL"), job));
        org.junit.jupiter.api.Assertions.assertNotNull(
                EvaluationCategoryFormatter.skillWeightageProblem(List.of("Java", "SQL", "HTML", "Docker"), job));
        org.junit.jupiter.api.Assertions.assertNotNull(
                EvaluationCategoryFormatter.skillWeightageProblem(List.of("Java", "Java", "SQL", "HTML"), job));
    }

    @Test
    void aRoundsOwnSkillWeightageWinsOverTheSharedOne() {
        var repo = (EvaluationCategoryRepository) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {EvaluationCategoryRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findAllByJobPrefixAndRoundIsNull" -> List.of(cat("Java", 50), cat("SQL", 50));
                    case "findAllByJobPrefixAndRound" -> List.of(cat("Java", 20), cat("SQL", 80));
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        var formatter = new EvaluationCategoryFormatter(repo);
        assertEquals(List.of("SQL", "Java"),
                formatter.skillsFor("J1", InterviewRound.L3_ADVANCED_TECHNICAL, List.of("Java", "SQL")));
    }
}
