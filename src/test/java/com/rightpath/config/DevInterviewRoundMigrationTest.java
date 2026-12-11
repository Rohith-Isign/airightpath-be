package com.rightpath.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Profiles;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

class DevInterviewRoundMigrationTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final DevInterviewRoundMigration migration = new DevInterviewRoundMigration(jdbc);

    private void schema(String type, int length, String nullable) {
        when(jdbc.queryForList(anyString(), anyString(), anyString())).thenReturn(List.of(Map.of(
                "DATA_TYPE", type, "CHARACTER_MAXIMUM_LENGTH", length, "IS_NULLABLE", nullable)));
    }

    @Test
    void widensLegacyEnumsBeforeRenamingRoundsAndPrompts() {
        schema("enum", 20, "YES");
        migration.run(null);
        var order = inOrder(jdbc);
        order.verify(jdbc).queryForList(anyString(), eq("candidate_interview_schedule"), eq("interview_round"));
        order.verify(jdbc).execute("ALTER TABLE `candidate_interview_schedule` MODIFY `interview_round` varchar(32) NULL");
        order.verify(jdbc).update("UPDATE `candidate_interview_schedule` SET `interview_round` = ? WHERE `interview_round` = ?",
                "L4_MANAGERIAL", "L3_BEHAVIORAL");
        verify(jdbc).update("UPDATE `job_prompt` SET `prompt_type` = ? WHERE `prompt_type` = ?",
                "INTERVIEW_L4_MANAGERIAL", "INTERVIEW_L3_BEHAVIORAL");
        verify(jdbc, times(5)).execute(anyString());
        verify(jdbc, times(5)).update(anyString(), anyString(), anyString());
    }

    @Test
    void preservesNotNullAndExpandsShortTextColumns() {
        schema("varchar", 16, "NO");
        migration.run(null);
        verify(jdbc).execute("ALTER TABLE `interview_template` MODIFY `interview_round` varchar(32) NOT NULL");
    }

    @Test
    void repeatedStartupDoesNotAlterAlreadyWideTextColumns() {
        schema("varchar", 128, "YES");
        migration.run(null);
        migration.run(null);
        verify(jdbc, never()).execute(anyString());
        verify(jdbc, times(10)).update(anyString(), anyString(), anyString());
    }

    @Test
    void conflictingConfigurationsStopStartupWithoutDeletingData() {
        schema("varchar", 64, "YES");
        when(jdbc.update(anyString(), anyString(), anyString())).thenThrow(new DuplicateKeyException("conflict"));
        var error = assertThrows(IllegalStateException.class, () -> migration.run(null));
        assertTrue(error.getMessage().contains("candidate_interview_schedule.interview_round"));
        assertInstanceOf(DuplicateKeyException.class, error.getCause());
        verify(jdbc, times(1)).update(anyString(), anyString(), anyString());
        verify(jdbc, never()).execute(anyString());
    }

    @Test
    void missingSchemaFailsWithActionableError() {
        when(jdbc.queryForList(anyString(), anyString(), anyString())).thenReturn(List.of());
        assertThrows(IllegalStateException.class, () -> migration.run(null));
        verify(jdbc, never()).update(anyString(), anyString(), anyString());
    }

    @Test
    void migrationRunsForDevStageAndProdIncludingDefaultProfiles() {
        var profiles = Profiles.of(DevInterviewRoundMigration.class.getAnnotation(Profile.class).value());
        for (String allowed : List.of("dev", "stage", "prod")) {
            var environment = new StandardEnvironment();
            environment.setActiveProfiles(allowed);
            assertTrue(environment.acceptsProfiles(profiles));
            environment.setActiveProfiles();
            environment.setDefaultProfiles(allowed);
            assertTrue(environment.acceptsProfiles(profiles));
            environment.setActiveProfiles("uat");
            assertFalse(environment.acceptsProfiles(profiles));
        }
    }

    @Test
    void uatRemainsExcludedEvenWithMixedProfiles() {
        var profiles = Profiles.of(DevInterviewRoundMigration.class.getAnnotation(Profile.class).value());
        var environment = new StandardEnvironment();
        for (String blocked : List.of("uat")) {
            environment.setActiveProfiles(blocked);
            assertFalse(environment.acceptsProfiles(profiles));
            for (String allowed : List.of("dev", "stage", "prod")) {
                environment.setActiveProfiles(allowed, blocked);
                assertFalse(environment.acceptsProfiles(profiles));
            }
        }
        environment.setActiveProfiles();
        assertFalse(environment.acceptsProfiles(profiles));
    }
}
