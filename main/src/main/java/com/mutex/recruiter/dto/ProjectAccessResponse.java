package com.mutex.recruiter.dto;

import com.mutex.project.model.ProjectSession;
import com.mutex.recruiter.model.InvitationDeliveryStatus;
import com.mutex.recruiter.model.ProjectAccess;

import java.time.LocalDateTime;

public record ProjectAccessResponse(
        String id,
        String userEmail,
        String status,
        boolean active,
        LocalDateTime grantedAt,
        LocalDateTime invitedAt,
        LocalDateTime joinedAt,
        LocalDateTime completedAt,
        String sessionStatus,
        boolean screenLive,
        LocalDateTime lastAccessedAt,
        LocalDateTime lastSubmissionAt,
        Integer lastSubmissionPassedTests,
        Integer lastSubmissionTotalTests,
        Long lastSubmissionElapsedSeconds
) {
    public static ProjectAccessResponse from(ProjectAccess access) {
        return from(access, null, null, false);
    }

    public static ProjectAccessResponse from(
            ProjectAccess access,
            LocalDateTime completedAt) {
        return from(access, completedAt, null, false);
    }

    public static ProjectAccessResponse from(
            ProjectAccess access,
            LocalDateTime completedAt,
            String sessionStatus) {
        return from(access, completedAt, sessionStatus, false);
    }

    public static ProjectAccessResponse from(
            ProjectAccess access,
            LocalDateTime completedAt,
            String sessionStatus,
            boolean screenLive) {
        return from(
                access,
                completedAt,
                sessionStatus,
                screenLive,
                null);
    }

    public static ProjectAccessResponse from(
            ProjectAccess access,
            LocalDateTime completedAt,
            String sessionStatus,
            boolean screenLive,
            ProjectSession latestSubmission) {
        return new ProjectAccessResponse(
                access.getId(),
                access.getCandidateEmail(),
                resolveStatus(access, completedAt, sessionStatus),
                access.getActive() == 1,
                access.getGrantedAt(),
                resolveInvitedAt(access),
                access.getStartedAt(),
                completedAt,
                sessionStatus,
                screenLive,
                access.getLastAccessedAt(),
                latestSubmission == null
                        ? null
                        : latestSubmission.getLastSubmissionAt(),
                latestSubmission == null
                        ? null
                        : latestSubmission.getLastSubmissionPassedTests(),
                latestSubmission == null
                        ? null
                        : latestSubmission.getLastSubmissionTotalTests(),
                latestSubmission == null
                        ? null
                        : latestSubmission.getLastSubmissionElapsedSeconds());
    }

    private static String resolveStatus(
            ProjectAccess access,
            LocalDateTime completedAt,
            String sessionStatus) {
        if (access.getActive() != 1) {
            return "REVOKED";
        }
        if ("ACTIVE".equals(sessionStatus)) {
            return "JOINED";
        }
        if ("SUBMITTED".equals(sessionStatus)
                || "COMPLETED".equals(sessionStatus)) {
            return "COMPLETED";
        }
        if ("EXPIRED".equals(sessionStatus)) {
            return "EXPIRED";
        }
        if (completedAt != null) {
            return "COMPLETED";
        }
        if (access.isOtpVerified() || access.getStartedAt() != null) {
            return "JOINED";
        }
        if (access.getInvitationStatus() == InvitationDeliveryStatus.DELIVERY_FAILED) {
            return "DELIVERY_FAILED";
        }
        if (access.getInvitationStatus() == InvitationDeliveryStatus.PENDING) {
            return "SENDING";
        }
        if (access.getInvitationTokenHash() == null
                || access.getInvitationTokenHash().isBlank()) {
            return "LINK_UPDATE_REQUIRED";
        }
        return "INVITED";
    }

    private static LocalDateTime resolveInvitedAt(ProjectAccess access) {
        if (access.getInvitationSentAt() != null) {
            return access.getInvitationSentAt();
        }
        if (access.getInvitationStatus() == null
                || access.getInvitationStatus() == InvitationDeliveryStatus.INVITED) {
            return access.getGrantedAt();
        }
        return null;
    }
}
