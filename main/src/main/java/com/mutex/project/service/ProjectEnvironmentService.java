package com.mutex.project.service;

import com.mutex.common.exception.ApiException;
import com.mutex.common.util.EncryptionUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class ProjectEnvironmentService {
    static final int MAX_ENVIRONMENT_BYTES = 32 * 1024;
    static final int MAX_ENVIRONMENT_VARIABLES = 100;
    static final int MAX_ENVIRONMENT_VALUE_LENGTH = 8 * 1024;

    private static final Pattern VARIABLE_NAME =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Set<String> RESERVED_VARIABLES = Set.of(
            "BASH_ENV",
            "DOCKER_HOST",
            "ENV",
            "HOME",
            "HOSTNAME",
            "LD_LIBRARY_PATH",
            "LD_PRELOAD",
            "PATH",
            "PWD",
            "SHELL",
            "TERM",
            "USER");

    private final EncryptionUtil encryptionUtil;

    public SecuredEnvironment secure(String dotenv) {
        String normalized = normalize(dotenv);
        if (normalized.isBlank()) {
            return SecuredEnvironment.empty();
        }
        return new SecuredEnvironment(
                encryptionUtil.encrypt(normalized),
                sha256(normalized),
                true);
    }

    public List<String> resolveDockerEnvironment(String encryptedEnvironmentFile) {
        if (encryptedEnvironmentFile == null || encryptedEnvironmentFile.isBlank()) {
            return List.of();
        }
        String normalized;
        try {
            normalized = encryptionUtil.decrypt(encryptedEnvironmentFile);
        } catch (RuntimeException error) {
            throw new IllegalStateException(
                    "The prepared project environment could not be decrypted",
                    error);
        }
        if (normalized == null || normalized.isBlank()) {
            return List.of();
        }
        return normalized.lines().filter(line -> !line.isBlank()).toList();
    }

    static String normalize(String dotenv) {
        if (dotenv == null || dotenv.isBlank()) {
            return "";
        }
        if (dotenv.getBytes(StandardCharsets.UTF_8).length > MAX_ENVIRONMENT_BYTES) {
            throw ApiException.badRequest(
                    "Environment configuration must be 32 KB or smaller.");
        }

        Map<String, String> variables = new LinkedHashMap<>();
        Set<String> seenVariables = new HashSet<>();
        String normalizedNewlines = dotenv
                .replace("\r\n", "\n")
                .replace('\r', '\n');

        for (String rawLine : normalizedNewlines.split("\n", -1)) {
            String line = rawLine.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("export ")) {
                line = line.substring("export ".length()).stripLeading();
            }

            int separator = line.indexOf('=');
            if (separator <= 0) {
                throw ApiException.badRequest(
                        "Each environment line must use KEY=VALUE format.");
            }

            String name = line.substring(0, separator).trim();
            if (!VARIABLE_NAME.matcher(name).matches()) {
                throw ApiException.badRequest(
                        "Environment variable names must contain only letters, numbers, and underscores.");
            }
            if (name.startsWith("MUTEX_") || RESERVED_VARIABLES.contains(name)) {
                throw ApiException.badRequest(
                        "The environment variable " + name + " is reserved by the runtime.");
            }
            if (!seenVariables.add(name)) {
                throw ApiException.badRequest(
                        "Environment variable " + name + " is declared more than once.");
            }

            String value = parseValue(line.substring(separator + 1));
            if (value.length() > MAX_ENVIRONMENT_VALUE_LENGTH) {
                throw ApiException.badRequest(
                        "Each environment value must be 8 KB or smaller.");
            }
            if (value.indexOf('\0') >= 0 || value.indexOf('\n') >= 0) {
                throw ApiException.badRequest(
                        "Environment values cannot contain null bytes or line breaks.");
            }

            variables.put(name, value);
            if (variables.size() > MAX_ENVIRONMENT_VARIABLES) {
                throw ApiException.badRequest(
                        "Environment configuration supports at most 100 variables.");
            }
        }

        List<String> normalized = new ArrayList<>(variables.size());
        variables.forEach((name, value) -> normalized.add(name + "=" + value));
        return String.join("\n", normalized);
    }

    private static String parseValue(String rawValue) {
        String value = rawValue.strip();
        if (value.isEmpty()) {
            return "";
        }
        char quote = value.charAt(0);
        if (quote != '\'' && quote != '"') {
            int commentStart = inlineCommentStart(value);
            return (commentStart >= 0 ? value.substring(0, commentStart) : value)
                    .stripTrailing();
        }

        StringBuilder parsed = new StringBuilder();
        boolean escaped = false;
        int closingQuote = -1;
        for (int index = 1; index < value.length(); index++) {
            char current = value.charAt(index);
            if (quote == '"' && escaped) {
                if (current == '"' || current == '\\') {
                    parsed.append(current);
                } else {
                    parsed.append('\\').append(current);
                }
                escaped = false;
                continue;
            }
            if (quote == '"' && current == '\\') {
                escaped = true;
                continue;
            }
            if (current == quote) {
                closingQuote = index;
                break;
            }
            parsed.append(current);
        }
        if (escaped) {
            parsed.append('\\');
        }
        if (closingQuote < 0) {
            throw ApiException.badRequest(
                    "Quoted environment values must close on the same line.");
        }

        String trailing = value.substring(closingQuote + 1).strip();
        if (!trailing.isEmpty() && !trailing.startsWith("#")) {
            throw ApiException.badRequest(
                    "Only a comment may follow a quoted environment value.");
        }
        return parsed.toString();
    }

    private static int inlineCommentStart(String value) {
        for (int index = 1; index < value.length(); index++) {
            if (value.charAt(index) == '#'
                    && Character.isWhitespace(value.charAt(index - 1))) {
                return index;
            }
        }
        return -1;
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException(
                    "Could not fingerprint project environment configuration",
                    error);
        }
    }

    public record SecuredEnvironment(
            String encryptedEnvironmentFile,
            String revision,
            boolean configured) {
        static SecuredEnvironment empty() {
            return new SecuredEnvironment(null, null, false);
        }
    }
}
