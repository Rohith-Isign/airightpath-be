package com.rightpath.service.learning;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.rightpath.dto.learning.LearningDtos.JobResultVisibility;
import com.rightpath.dto.learning.LearningDtos.ResultVisibility;
import com.rightpath.entity.learning.LearningEntitlement;
import com.rightpath.entity.learning.ResultVisibilityOverride;
import com.rightpath.enums.LearningTier;
import com.rightpath.enums.ResultLevel;
import com.rightpath.exceptions.LearningAccessException;
import com.rightpath.repository.UsersRepository;
import com.rightpath.repository.learning.LearningEntitlementRepository;
import com.rightpath.repository.learning.ResultVisibilityOverrideRepository;

/** Plans are independent switches; results are released per level, per candidate, optionally per job. */
class LearningEntitlementServiceTest {

    private static final String EMAIL = "c@x.com";

    private final LearningEntitlementRepository repo = mock(LearningEntitlementRepository.class);
    private final ResultVisibilityOverrideRepository overrides = mock(ResultVisibilityOverrideRepository.class);
    private final LearningEntitlementService service = new LearningEntitlementService(repo, overrides,
            mock(UsersRepository.class), false);

    private LearningEntitlement row() {
        LearningEntitlement e = new LearningEntitlement();
        e.setCandidateEmail(EMAIL);
        when(repo.findByCandidateEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(e));
        when(overrides.findByCandidateEmailIgnoreCaseAndJobPrefix(anyString(), anyString()))
                .thenReturn(Optional.empty());
        return e;
    }

    @Test
    void noRecordMeansNoPlanAndNoReleasedResult() {
        when(repo.findByCandidateEmailIgnoreCase(EMAIL)).thenReturn(Optional.empty());
        assertThrows(LearningAccessException.class, () -> service.require(EMAIL, LearningTier.LEARN));
        assertDoesNotThrow(() -> service.require(EMAIL, LearningTier.FREE));
        assertTrue(service.visibleLevels(EMAIL, null).isEmpty(), "nothing is released until an admin says so");
    }

    @Test
    void plansAreIndependentSwitches() {
        LearningEntitlement e = row();
        e.setLearnEnabled(true);
        e.setGrowEnabled(false);
        e.setCareerEnabled(true);
        assertDoesNotThrow(() -> service.require(EMAIL, LearningTier.LEARN));
        assertDoesNotThrow(() -> service.require(EMAIL, LearningTier.CAREER));
        LearningAccessException denied = assertThrows(LearningAccessException.class,
                () -> service.require(EMAIL, LearningTier.GROW));
        assertEquals(LearningTier.GROW, denied.getRequiredTier());
    }

    @Test
    void theRoadmapOpensWithEitherLearnOrGrow() {
        LearningEntitlement e = row();
        e.setLearnEnabled(false);
        e.setGrowEnabled(true);
        assertDoesNotThrow(() -> service.requireAny(EMAIL, LearningTier.LEARN, LearningTier.GROW));
        e.setGrowEnabled(false);
        assertThrows(LearningAccessException.class,
                () -> service.requireAny(EMAIL, LearningTier.LEARN, LearningTier.GROW));
    }

    @Test
    void aRowFromTheTierEraKeepsItsMeaning() {
        LearningEntitlement e = row();
        e.setTier(LearningTier.GROW); // switches never set
        assertTrue(service.isEnabled(EMAIL, LearningTier.LEARN));
        assertTrue(service.isEnabled(EMAIL, LearningTier.GROW));
        assertFalse(service.isEnabled(EMAIL, LearningTier.CAREER));
    }

    @Test
    void anExpiredEndDateTurnsEveryPlanOffButNotResults() {
        LearningEntitlement e = row();
        e.setLearnEnabled(true);
        e.setShowL1(true);
        e.setExpiresAt(LocalDateTime.now().minusDays(1));
        assertFalse(service.isEnabled(EMAIL, LearningTier.LEARN));
        assertTrue(service.view(EMAIL).expired());
        assertTrue(service.visibleLevels(EMAIL, "JOB").contains(ResultLevel.L1));
    }

    @Test
    void resultLevelsFollowTheCandidateSettingAndAJobOverrideWins() {
        LearningEntitlement e = row();
        e.setShowL1(true);
        e.setShowL2(true);
        e.setShowL3(false);
        assertEquals(EnumSet.of(ResultLevel.L1, ResultLevel.L2), service.visibleLevels(EMAIL, "JAVA1"));

        ResultVisibilityOverride o = new ResultVisibilityOverride();
        o.setJobPrefix("JAVA1");
        o.setShowL2(false); // hide L2 for this job only
        o.setShowL3(true); // release L3 for this job only
        when(overrides.findByCandidateEmailIgnoreCaseAndJobPrefix(EMAIL, "JAVA1")).thenReturn(Optional.of(o));
        assertEquals(EnumSet.of(ResultLevel.L1, ResultLevel.L3), service.visibleLevels(EMAIL, "JAVA1"));
    }

    @Test
    void anEmptyOverrideLevelFollowsTheCandidate() {
        var base = new ResultVisibility(true, false, false, true);
        var override = new JobResultVisibility("J", null, null, true, null, null);
        assertEquals(EnumSet.of(ResultLevel.L1, ResultLevel.L2, ResultLevel.L4),
                LearningEntitlementService.resolve(base, override));
    }

    @Test
    void stageNamesMapToTheirLevel() {
        assertEquals(ResultLevel.L1, ResultLevel.ofStage("L1_CODING"));
        assertEquals(ResultLevel.L3, ResultLevel.ofStage("L3_ADVANCED_TECHNICAL"));
        assertEquals(null, ResultLevel.ofStage("OTHER"));
        assertTrue(LearningPlanService.isWithheld("L3_ADVANCED_TECHNICAL", EnumSet.of(ResultLevel.L1)));
        assertFalse(LearningPlanService.isWithheld(null, EnumSet.noneOf(ResultLevel.class)));
    }
}
