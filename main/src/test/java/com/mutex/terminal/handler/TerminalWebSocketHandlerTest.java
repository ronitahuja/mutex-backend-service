package com.mutex.terminal.handler;

import com.mutex.common.exception.ApiException;
import com.mutex.tenant.service.TenantAccessService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TerminalWebSocketHandlerTest {

    @Test
    void mapsExpiredCandidateSessionToNonRetryableWebSocketCloseCode() {
        var status = TerminalWebSocketHandler.terminalCloseStatusFor(
                new ApiException(
                        "This interview link has expired.",
                        HttpStatus.GONE));

        assertEquals(4001, status.getCode());
    }

    @Test
    void leavesInfrastructureErrorsRetryable() {
        assertNull(TerminalWebSocketHandler.terminalCloseStatusFor(
                new IllegalStateException("Docker unavailable")));
    }

    @Test
    void mapsInactiveTenantToForcedLogoutWebSocketCode() {
        ApiException inactive = TenantAccessService.inactiveTenant();

        assertEquals(
                4008,
                TerminalWebSocketHandler
                        .terminalCloseStatusFor(inactive)
                        .getCode());
        assertEquals(
                4008,
                ScreenStreamWebSocketHandler
                        .closeStatusFor(inactive)
                        .getCode());
    }
}
