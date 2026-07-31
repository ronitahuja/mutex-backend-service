package com.mutex.terminal.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerminalCommandPolicyTest {
    private final TerminalCommandPolicy policy = new TerminalCommandPolicy();

    @Test
    void allowsRoutineWorkspaceCommandsWithoutApproval() {
        assertTrue(policy.isAlwaysAllowed("ls -la"));
        assertTrue(policy.isAlwaysAllowed("cd src"));
        assertTrue(policy.isAlwaysAllowed("npm test"));
        assertTrue(policy.isAlwaysAllowed("./gradlew test"));
        assertTrue(policy.isAlwaysAllowed("git status"));
        assertTrue(policy.isAlwaysAllowed("git diff -- src/App.tsx"));
    }

    @Test
    void requiresApprovalForDestructivePrivilegedAndNetworkCommands() {
        assertFalse(policy.isAlwaysAllowed("rm -rf build"));
        assertFalse(policy.isAlwaysAllowed("sudo apk add curl"));
        assertFalse(policy.isAlwaysAllowed("curl https://example.test"));
        assertFalse(policy.isAlwaysAllowed("npx unknown-package"));
        assertFalse(policy.isAlwaysAllowed("git reset --hard"));
        assertFalse(policy.isAlwaysAllowed("git checkout -- package.json"));
        assertFalse(policy.isAlwaysAllowed("git branch -D old-work"));
    }

    @Test
    void compoundShellSyntaxCannotHideBehindAnAllowedCommand() {
        assertFalse(policy.isAlwaysAllowed("echo ready && rm -rf build"));
        assertFalse(policy.isAlwaysAllowed("echo ready & rm -rf build"));
        assertFalse(policy.isAlwaysAllowed("cat package.json | sh"));
        assertFalse(policy.isAlwaysAllowed("echo value > .env"));
        assertFalse(policy.isAlwaysAllowed("echo $(whoami)"));
        assertFalse(policy.isAlwaysAllowed("ls; curl https://example.test"));
    }

    @Test
    void environmentInspectionAlwaysRequiresRecruiterReview() {
        assertFalse(policy.isAlwaysAllowed("env"));
        assertFalse(policy.isAlwaysAllowed("printenv API_TOKEN"));
        assertFalse(policy.isAlwaysAllowed("cat /proc/1/environ"));
        assertFalse(policy.isAlwaysAllowed("node -e console.log(process.env)"));
        assertFalse(policy.isAlwaysAllowed("python -c print(os.environ)"));
    }
}
