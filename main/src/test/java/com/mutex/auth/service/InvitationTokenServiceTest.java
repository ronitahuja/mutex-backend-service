package com.mutex.auth.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InvitationTokenServiceTest {
    private final InvitationTokenService invitationTokenService =
            new InvitationTokenService();

    @Test
    void generatesOpaqueUrlSafeTokensAndStableNonRawHashes() {
        String firstToken = invitationTokenService.generateToken();
        String secondToken = invitationTokenService.generateToken();

        assertTrue(invitationTokenService.isValidToken(firstToken));
        assertTrue(invitationTokenService.isValidToken(secondToken));
        assertNotEquals(firstToken, secondToken);
        assertNotEquals(firstToken, invitationTokenService.hashToken(firstToken));
        assertEquals(
                invitationTokenService.hashToken(firstToken),
                invitationTokenService.hashToken(firstToken));
    }
}
