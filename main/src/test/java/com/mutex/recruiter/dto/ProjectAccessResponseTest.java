package com.mutex.recruiter.dto;

import com.mutex.recruiter.model.InvitationDeliveryStatus;
import com.mutex.recruiter.model.ProjectAccess;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectAccessResponseTest {

    @Test
    void marksLegacyInvitationLinksForUpgradeAndPreservesJoinedStatus() {
        LocalDateTime grantedAt = LocalDateTime.now().minusHours(1);
        ProjectAccess legacy = ProjectAccess.builder()
                .id("legacy")
                .candidateEmail("legacy@example.com")
                .active(1)
                .grantedAt(grantedAt)
                .build();

        ProjectAccessResponse legacyResponse = ProjectAccessResponse.from(legacy);
        assertEquals("LINK_UPDATE_REQUIRED", legacyResponse.status());
        assertEquals(grantedAt, legacyResponse.invitedAt());

        LocalDateTime joinedAt = LocalDateTime.now();
        legacy.setOtpVerified(true);
        legacy.setStartedAt(joinedAt);

        ProjectAccessResponse joinedResponse = ProjectAccessResponse.from(legacy);
        assertEquals("JOINED", joinedResponse.status());
        assertEquals(joinedAt, joinedResponse.joinedAt());
        assertNull(joinedResponse.completedAt());
    }

    @Test
    void mapsSecureInvitationToInvited() {
        ProjectAccess invited = ProjectAccess.builder()
                .id("invited")
                .candidateEmail("invited@example.com")
                .active(1)
                .grantedAt(LocalDateTime.now())
                .invitationStatus(InvitationDeliveryStatus.INVITED)
                .invitationTokenHash("secure-token-hash")
                .build();

        ProjectAccessResponse response = ProjectAccessResponse.from(invited);

        assertEquals("INVITED", response.status());
    }

    @Test
    void mapsLatestSubmissionTimeAsCompletedAt() {
        LocalDateTime completedAt = LocalDateTime.now();
        ProjectAccess access = ProjectAccess.builder()
                .id("completed")
                .candidateEmail("completed@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(completedAt.minusMinutes(30))
                .build();

        ProjectAccessResponse response = ProjectAccessResponse.from(
                access,
                completedAt,
                "SUBMITTED");

        assertEquals(completedAt, response.completedAt());
        assertEquals("SUBMITTED", response.sessionStatus());
        assertEquals("COMPLETED", response.status());
        assertFalse(response.screenLive());
    }

    @Test
    void mapsElapsedCandidateSessionToExpired() {
        ProjectAccess access = ProjectAccess.builder()
                .id("expired")
                .candidateEmail("expired@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(LocalDateTime.now().minusHours(1))
                .build();

        ProjectAccessResponse response = ProjectAccessResponse.from(
                access,
                null,
                "EXPIRED");

        assertEquals("EXPIRED", response.status());
        assertEquals("EXPIRED", response.sessionStatus());
    }

    @Test
    void exposesCurrentScreenSenderPresenceIndependentlyFromHistoricalSessionState() {
        ProjectAccess access = ProjectAccess.builder()
                .id("live")
                .candidateEmail("live@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(LocalDateTime.now())
                .build();

        ProjectAccessResponse response = ProjectAccessResponse.from(
                access,
                LocalDateTime.now().minusDays(1),
                "SUBMITTED",
                true);

        assertTrue(response.screenLive());
        assertEquals("SUBMITTED", response.sessionStatus());
    }

    @Test
    void doesNotClaimAFailedDeliveryWasInvited() {
        ProjectAccess failed = ProjectAccess.builder()
                .id("failed")
                .candidateEmail("failed@example.com")
                .active(1)
                .grantedAt(LocalDateTime.now())
                .invitationStatus(InvitationDeliveryStatus.DELIVERY_FAILED)
                .build();

        ProjectAccessResponse response = ProjectAccessResponse.from(failed);

        assertEquals("DELIVERY_FAILED", response.status());
        assertNull(response.invitedAt());
    }
}
