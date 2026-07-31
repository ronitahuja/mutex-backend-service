package com.mutex.ai.service.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.common.exception.ApiException;
import com.mutex.recruiter.dto.McpToolDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class McpService {
    private static final List<String> ALLOWED_COMMANDS =
            List.of("node", "npx", "python", "python3");
    private static final int MAX_ARGUMENTS = 64;
    private static final int MAX_ARGUMENT_LENGTH = 2_048;
    private static final int MAX_ENVIRONMENT_VARIABLES = 64;
    private static final int MAX_ENVIRONMENT_NAME_LENGTH = 128;
    private static final int MAX_ENVIRONMENT_VALUE_LENGTH = 16_384;

    private final ObjectMapper objectMapper;

    public void validateConfig(String rawConfig) {
        parseConfig(rawConfig);
    }

    public McpConfigSummary summarizeConfig(String rawConfig) {
        McpProcessConfig config = parseConfig(rawConfig);
        return new McpConfigSummary(
                config.command(),
                List.copyOf(config.args()),
                List.copyOf(config.env().keySet()));
    }

    public Mono<McpSession> connect(String rawConfig) {
        return Mono.fromCallable(() -> parseConfig(rawConfig))
                .flatMap(config -> {
                    McpClient client = new McpClient(
                            objectMapper,
                            config.command(),
                            config.args(),
                            config.env());
                    return client.initialize()
                            .then(client.listTools())
                            .map(tools -> new McpSession(client, tools))
                            .doOnError(ignored -> client.close());
                });
    }

    public Mono<List<McpToolDto>> discoverTools(String rawConfig) {
        return connect(rawConfig)
                .flatMap(session -> Mono.fromCallable(() -> session.tools().stream()
                                .filter(tool -> tool.get("name") instanceof String)
                                .map(tool -> new McpToolDto(
                                        (String) tool.get("name"),
                                        tool.get("description") instanceof String description
                                                ? description
                                                : ""))
                                .toList())
                        .doFinally(ignored -> session.close()));
    }

    @SuppressWarnings("unchecked")
    private McpProcessConfig parseConfig(String rawConfig) {
        if (rawConfig == null || rawConfig.isBlank()) {
            throw ApiException.badRequest("MCP configuration is required.");
        }

        final Map<String, Object> config;
        try {
            config = objectMapper.readValue(
                    rawConfig,
                    new TypeReference<Map<String, Object>>() {
                    });
        } catch (Exception exception) {
            throw ApiException.badRequest("MCP configuration must be valid JSON.");
        }

        if (!"stdio".equals(config.get("transport"))) {
            throw ApiException.badRequest("Only the MCP stdio transport is supported.");
        }

        Object rawCommand = config.get("command");
        if (!(rawCommand instanceof String command)
                || !ALLOWED_COMMANDS.contains(command.toLowerCase(Locale.ROOT))) {
            throw ApiException.badRequest("The MCP command is not allowed.");
        }

        List<String> args = new ArrayList<>();
        Object rawArgs = config.get("args");
        if (rawArgs != null) {
            if (!(rawArgs instanceof List<?> argumentList)
                    || argumentList.size() > MAX_ARGUMENTS) {
                throw ApiException.badRequest("MCP args must be a JSON array of safe size.");
            }
            for (Object argument : argumentList) {
                if (!(argument instanceof String value)
                        || value.length() > MAX_ARGUMENT_LENGTH
                        || value.indexOf('\0') >= 0) {
                    throw ApiException.badRequest("MCP args must contain valid strings.");
                }
                args.add(value);
            }
        }

        Map<String, String> env = new LinkedHashMap<>();
        Object rawEnv = config.get("env");
        if (rawEnv != null) {
            if (!(rawEnv instanceof Map<?, ?> environment)
                    || environment.size()
                            > MAX_ENVIRONMENT_VARIABLES) {
                throw ApiException.badRequest(
                        "MCP env must be a JSON object of safe size.");
            }
            environment.forEach((key, value) -> {
                if (!(key instanceof String name)
                        || name.length() > MAX_ENVIRONMENT_NAME_LENGTH
                        || !name.matches("[A-Za-z_][A-Za-z0-9_]*")
                        || !(value instanceof String text)
                        || text.length()
                                > MAX_ENVIRONMENT_VALUE_LENGTH
                        || text.indexOf('\0') >= 0) {
                    throw ApiException.badRequest(
                            "MCP env contains an invalid name or value.");
                }
                env.put(name, text);
            });
        }

        return new McpProcessConfig(command, args, env);
    }

    private record McpProcessConfig(
            String command,
            List<String> args,
            Map<String, String> env) {
    }

    public record McpConfigSummary(
            String command,
            List<String> args,
            List<String> environmentVariables) {
    }

    public record McpSession(
            McpClient client,
            List<Map<String, Object>> tools) implements AutoCloseable {
        @Override
        public void close() {
            client.close();
        }
    }
}
