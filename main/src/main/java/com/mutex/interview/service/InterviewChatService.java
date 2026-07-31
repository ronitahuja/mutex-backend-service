package com.mutex.interview.service;

import com.mutex.common.exception.ApiException;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.pagination.PageSpec;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.interview.model.InterviewChat;
import com.mutex.interview.repository.InterviewChatRepository;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.ProjectSessionService;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Collections;

@Service
@RequiredArgsConstructor
public class InterviewChatService {
    private static final int MAX_MESSAGE_LENGTH = 2_000;

    private final InterviewChatRepository chatRepository;
    private final ProjectRepository projectRepository;
    private final ProjectSessionRepository projectSessionRepository;
    private final ProjectAccessRepository projectAccessRepository;
    private final ReactivePageService reactivePageService;
    private final ReactiveMongoTemplate mongoTemplate;

    public Flux<InterviewChat> getRecruiterNotifications(
            String recruiterId,
            String tenantId,
            Instant after) {
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(Criteria.where("active").is(1)
                        .and("tenantId").is(tenantId)
                        .and("sender").is(
                                InterviewChat.Sender.CANDIDATE)
                        .and("timestamp").gt(after)),
                Aggregation.sort(org.springframework.data.domain.Sort.by(
                        org.springframework.data.domain.Sort.Order.asc(
                                "timestamp"),
                        org.springframework.data.domain.Sort.Order.asc(
                                "_id"))),
                Aggregation.lookup(
                        "projects",
                        "projectId",
                        "_id",
                        "ownedProject"),
                Aggregation.unwind("ownedProject"),
                Aggregation.match(Criteria.where("ownedProject.active")
                        .is(1)
                        .and("ownedProject.ownerId")
                        .is(recruiterId)),
                Aggregation.limit(100));
        return mongoTemplate.aggregate(
                aggregation,
                "interview_chats",
                InterviewChat.class);
    }

    public Mono<PageResponse<InterviewChat>> getHistory(
            String projectId,
            String candidateEmail,
            String actorEmail,
            boolean recruiter,
            String tenantId,
            PageSpec pageSpec
    ) {
        String normalizedCandidate = normalizeEmail(candidateEmail);
        return authorizePair(
                        projectId,
                        normalizedCandidate,
                        actorEmail,
                        recruiter,
                        tenantId)
                .flatMap(authorizedTenantId -> Mono.defer(() -> {
                    Query query = new Query(new Criteria().andOperator(
                            Criteria.where("active").is(1),
                            Criteria.where("tenantId")
                                    .is(authorizedTenantId),
                            Criteria.where("projectId").is(projectId),
                            Criteria.where("candidateEmail")
                                    .is(normalizedCandidate)));
                    if (!pageSpec.search().isBlank()) {
                        query.addCriteria(Criteria.where("message")
                                .regex(pageSpec.searchPattern()));
                    }
                    return reactivePageService.find(
                            query,
                            pageSpec,
                            InterviewChat.class);
                }))
                .map(result -> {
                    ArrayList<InterviewChat> chronological =
                            new ArrayList<>(result.items());
                    if (pageSpec.sortDirection().isDescending()) {
                        Collections.reverse(chronological);
                    }
                    return result.withItems(chronological);
                });
    }

    public Mono<InterviewChat> saveMessage(
            InterviewChat request,
            String actorEmail,
            boolean recruiter,
            String tenantId
    ) {
        if (request == null
                || request.getProjectId() == null
                || request.getProjectId().isBlank()) {
            return Mono.error(ApiException.badRequest("Project is required"));
        }
        String message = request.getMessage() == null
                ? ""
                : request.getMessage().trim();
        if (message.isEmpty() || message.length() > MAX_MESSAGE_LENGTH) {
            return Mono.error(ApiException.badRequest(
                    "Message must contain between 1 and 2000 characters"));
        }

        String normalizedCandidate = recruiter
                ? normalizeEmail(request.getCandidateEmail())
                : normalizeEmail(actorEmail);
        if (!recruiter
                && request.getCandidateEmail() != null
                && !normalizedCandidate.equals(
                        normalizeEmail(request.getCandidateEmail()))) {
            return Mono.error(ApiException.forbidden(
                    "Candidate chat identity does not match the authenticated user"));
        }

        InterviewChat chat = InterviewChat.builder()
                .active(1)
                .tenantId(tenantId)
                .projectId(request.getProjectId())
                .candidateEmail(normalizedCandidate)
                .sender(recruiter
                        ? InterviewChat.Sender.RECRUITER
                        : InterviewChat.Sender.CANDIDATE)
                .message(message)
                .timestamp(Instant.now())
                .build();
        return authorizePair(
                        chat.getProjectId(),
                        normalizedCandidate,
                        actorEmail,
                        recruiter,
                        tenantId)
                .then(Mono.defer(() -> chatRepository.save(chat)));
    }

    private Mono<String> authorizePair(
            String projectId,
            String candidateEmail,
            String actorEmail,
            boolean recruiter,
            String tenantId
    ) {
        if (projectId == null || projectId.isBlank()) {
            return Mono.error(ApiException.badRequest("Project is required"));
        }
        if (recruiter) {
            return projectRepository
                    .findByIdAndTenantIdAndOwnerId(
                            projectId,
                            tenantId,
                            actorEmail)
                    .switchIfEmpty(Mono.error(ApiException.notFound(
                            "Project or candidate chat not found")))
                    .then(projectAccessRepository
                            .existsByTenantIdAndProjectIdAndCandidateEmail(
                                    tenantId,
                                    projectId,
                                    candidateEmail))
                    .flatMap(exists -> exists
                            ? Mono.just(tenantId)
                            : Mono.error(ApiException.notFound(
                                    "Project or candidate chat not found")));
        }

        String normalizedActor = normalizeEmail(actorEmail);
        if (!candidateEmail.equals(normalizedActor)) {
            return Mono.error(ApiException.forbidden(
                    "Access denied to this candidate chat"));
        }
        return projectSessionRepository
                .findFirstByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
                        tenantId,
                        projectId,
                        normalizedActor,
                        1)
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Candidate session not found")))
                .flatMap(this::requireActiveSession)
                .thenReturn(tenantId);
    }

    private Mono<ProjectSession> requireActiveSession(ProjectSession session) {
        if (!ProjectSessionService.isActiveAt(session, LocalDateTime.now())) {
            return Mono.error(ApiException.forbidden(
                    "Candidate chat is no longer active"));
        }
        return Mono.just(session);
    }

    private static String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            throw ApiException.badRequest("Candidate email is required");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
