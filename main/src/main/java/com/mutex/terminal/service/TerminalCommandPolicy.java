package com.mutex.terminal.service;

import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class TerminalCommandPolicy {
    private static final Pattern SHELL_CONTROL = Pattern.compile(
            "(\\|\\||[;&|<>`\\n\\r]|\\$\\()");
    private static final Pattern ENVIRONMENT_INSPECTION = Pattern.compile(
            "(^|\\s)(env|printenv|set)(\\s|$)"
                    + "|/proc/(self|1|[0-9]+)/environ"
                    + "|process\\.env"
                    + "|os\\.environ"
                    + "|system\\.getenv"
                    + "|getenv\\s*\\(",
            Pattern.CASE_INSENSITIVE);

    private static final Set<String> ALWAYS_ALLOWED = Set.of(
            "ls", "pwd", "cd", "clear",
            "echo", "printf", "cat", "head", "tail", "wc", "grep", "rg",
            "mkdir", "touch", "cp", "mv",
            "node", "python", "python3", "java", "javac",
            "go", "cargo", "mvn", "mvnw", "gradle", "gradlew",
            "npm", "yarn", "pnpm"
    );

    private static final Set<String> READ_ONLY_GIT_COMMANDS = Set.of(
            "status", "diff", "log", "show", "rev-parse", "ls-files"
    );

    private static final Set<String> READ_ONLY_GIT_BRANCH_FLAGS = Set.of(
            "--show-current", "--list", "-a", "-r", "-v", "-vv"
    );

    public boolean isAlwaysAllowed(String command) {
        if (command == null || command.isBlank()) {
            return true;
        }

        String normalized = command.trim();
        if (SHELL_CONTROL.matcher(normalized).find()
                || ENVIRONMENT_INSPECTION.matcher(normalized).find()) {
            return false;
        }

        String[] parts = normalized.split("\\s+");
        String executable = normalizeExecutable(parts[0]);
        if ("git".equals(executable)) {
            return isReadOnlyGitCommand(parts);
        }
        return ALWAYS_ALLOWED.contains(executable);
    }

    private boolean isReadOnlyGitCommand(String[] parts) {
        if (parts.length < 2) {
            return false;
        }
        String subcommand = parts[1].toLowerCase(Locale.ROOT);
        if (READ_ONLY_GIT_COMMANDS.contains(subcommand)) {
            return true;
        }
        if (!"branch".equals(subcommand)) {
            return false;
        }
        if (parts.length == 2) {
            return true;
        }
        for (int index = 2; index < parts.length; index++) {
            if (!READ_ONLY_GIT_BRANCH_FLAGS.contains(
                    parts[index].toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        return true;
    }

    private String normalizeExecutable(String rawExecutable) {
        String executable = rawExecutable;
        int slash = executable.lastIndexOf('/');
        if (slash >= 0) {
            executable = executable.substring(slash + 1);
        }
        return executable.toLowerCase(Locale.ROOT);
    }
}
