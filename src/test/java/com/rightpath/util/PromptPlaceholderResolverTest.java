package com.rightpath.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import com.rightpath.entity.JobPost;
import com.rightpath.enums.InterviewRound;
import com.rightpath.repository.JobPostRepository;

class PromptPlaceholderResolverTest {
    @Test
    void weightsAreIncludedOnceWithOrWithoutPlaceholderForEveryRound() {
        var jobs = mock(JobPostRepository.class);
        when(jobs.findByJobPrefix("JOB")).thenReturn(Optional.of(JobPost.builder().build()));
        var categories = mock(EvaluationCategoryFormatter.class);
        var resolver = new PromptPlaceholderResolver(jobs, categories, null, null);
        for (var round : InterviewRound.values()) {
            when(categories.buildStartPromptCategorySection("JOB", round)).thenReturn("Java 80%, SQL 20%");
            for (String template : new String[] {"Interview {{interviewerName}}", "Interview {{categories}}"}) {
                String resolved = resolver.resolveAllInterviewPlaceholders(template, "JOB", "candidate", "Alex", round);
                assertTrue(resolved.contains("Java 80%, SQL 20%"));
                assertEquals(resolved.indexOf("Java 80%"), resolved.lastIndexOf("Java 80%"));
            }
        }
    }
}
