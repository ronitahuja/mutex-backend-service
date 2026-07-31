package com.mutex.interview.controller;

import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.auth.security.TenantRequestScope;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.pagination.PageSpec;
import com.mutex.interview.model.InterviewChat;
import com.mutex.interview.service.InterviewChatService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/interview/chat")
@RequiredArgsConstructor
public class InterviewChatController {

    private final InterviewChatService interviewChatService;

    @GetMapping("/recruiter/notifications")
    @PreAuthorize("hasRole('RECRUITER')")
    public Flux<InterviewChat> getRecruiterNotifications(
            @RequestParam
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            Instant after,
            Authentication authentication) {
        return interviewChatService.getRecruiterNotifications(
                authentication.getName(),
                TenantRequestScope.requireTenantId(authentication),
                after);
    }

    @GetMapping("/{projectId}/{candidateEmail}")
    @PreAuthorize("hasAnyRole('RECRUITER', 'CANDIDATE')")
    public Mono<ApiResponse<PageResponse<InterviewChat>>> getChatHistory(
            @PathVariable String projectId,
            @PathVariable String candidateEmail,
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "50") Integer size,
            @RequestParam(defaultValue = "") String search) {
        requireCandidateProjectScope(projectId, authentication);
        PageSpec spec = PageSpec.of(
                page,
                size,
                search,
                "timestamp",
                "desc",
                Map.of("timestamp", "timestamp"),
                "timestamp",
                Sort.Direction.DESC);
        return interviewChatService.getHistory(
                projectId,
                candidateEmail,
                authentication.getName(),
                isRecruiter(authentication),
                TenantRequestScope.requireTenantId(authentication),
                spec)
                .map(ApiResponse::success);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('RECRUITER', 'CANDIDATE')")
    public Mono<InterviewChat> saveMessage(
            @RequestBody InterviewChat chat,
            Authentication authentication) {
        requireCandidateProjectScope(chat.getProjectId(), authentication);
        return interviewChatService.saveMessage(
                chat,
                authentication.getName(),
                isRecruiter(authentication),
                TenantRequestScope.requireTenantId(authentication));
    }

    private static boolean isRecruiter(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_RECRUITER".equals(
                        authority.getAuthority()));
    }

    private static void requireCandidateProjectScope(
            String projectId,
            Authentication authentication) {
        if (!isRecruiter(authentication)) {
            CandidateRequestScope.require(authentication)
                    .requireProject(projectId);
        }
    }
}
