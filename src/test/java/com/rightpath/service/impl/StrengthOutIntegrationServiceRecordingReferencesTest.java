package com.rightpath.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class StrengthOutIntegrationServiceRecordingReferencesTest {

    @Test
    void onlyReturnsRecordingsStoredUnderTheRequestedInterview() {
        String stored = String.join("\n",
                "interview-42/camera.webm",
                "interview-41/old-camera.webm",
                "https://example.com/old-camera.webm");

        assertEquals(
                List.of("interview-42/camera.webm"),
                StrengthOutIntegrationService.filterScheduleReferences(42L, stored));
    }

    @Test
    void doesNotFallBackToForeignRecordingsWhenNoMatchingReferenceExists() {
        assertEquals(
                List.of(),
                StrengthOutIntegrationService.filterScheduleReferences(42L, "interview-41/old-camera.webm"));
    }
}
