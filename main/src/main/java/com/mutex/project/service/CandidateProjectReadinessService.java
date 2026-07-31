package com.mutex.project.service;

import com.mutex.ai.service.CodeIndexingService;
import com.mutex.common.exception.ApiException;
import com.mutex.project.model.Project;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
@RequiredArgsConstructor
public class CandidateProjectReadinessService {
    public static final String ERROR_CODE = "CANDIDATE_PROJECT_NOT_READY";
    public static final String ERROR_MESSAGE =
            "This interview is temporarily unavailable because the project setup is incomplete. "
                    + "Please contact the recruiter.";

    private final CodeIndexingService codeIndexingService;

    public Mono<Project> requireReady(Project project) {
        if (project == null
                || project.getActive() != 1
                || !"ACTIVE".equals(project.getStatus())) {
            return Mono.error(unavailable(HttpStatus.CONFLICT));
        }
        return codeIndexingService.hasReadyIndex(project)
                .onErrorMap(ignored -> unavailable(HttpStatus.SERVICE_UNAVAILABLE))
                .flatMap(ready -> ready
                        ? Mono.just(project)
                        : Mono.error(unavailable(HttpStatus.CONFLICT)));
    }

    private ApiException unavailable(HttpStatus status) {
        return new ApiException(ERROR_MESSAGE, status, ERROR_CODE);
    }
}
