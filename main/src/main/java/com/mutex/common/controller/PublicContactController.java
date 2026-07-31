package com.mutex.common.controller;

import com.mutex.common.dto.ApiResponse;
import com.mutex.common.dto.PublicContactRequest;
import com.mutex.common.service.PublicContactService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/public")
@RequiredArgsConstructor
public class PublicContactController {
    private final PublicContactService publicContactService;

    @PostMapping("/contact")
    public Mono<ApiResponse<Void>> submitContact(
            @Valid @RequestBody PublicContactRequest request) {
        return publicContactService.submit(request)
                .thenReturn(ApiResponse.successMessage(
                        "Your message has been sent."));
    }
}
