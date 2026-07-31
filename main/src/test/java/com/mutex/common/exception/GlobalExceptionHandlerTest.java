package com.mutex.common.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import reactor.test.StepVerifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class GlobalExceptionHandlerTest {

    @Test
    void exposesStableApiExceptionCodeToClients() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ApiException exception = new ApiException(
                "Verify this interview invitation before continuing.",
                HttpStatus.FORBIDDEN,
                "CANDIDATE_VERIFICATION_REQUIRED");

        StepVerifier.create(handler.handleApiException(exception))
                .assertNext(response -> {
                    assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
                    assertNotNull(response.getBody());
                    assertEquals(false, response.getBody().isSuccess());
                    assertEquals(
                            "CANDIDATE_VERIFICATION_REQUIRED",
                            response.getBody().getCode());
                })
                .verifyComplete();
    }
}
