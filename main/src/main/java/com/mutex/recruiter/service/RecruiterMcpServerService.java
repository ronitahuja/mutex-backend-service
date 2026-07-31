package com.mutex.recruiter.service;

import com.mutex.ai.service.mcp.McpService;
import com.mutex.common.exception.ApiException;
import com.mutex.common.util.EncryptionUtil;
import com.mutex.recruiter.dto.McpServerResponse;
import com.mutex.recruiter.dto.McpServerSaveRequest;
import com.mutex.recruiter.dto.McpToolDto;
import com.mutex.recruiter.model.RecruiterMcpServer;
import com.mutex.recruiter.repository.RecruiterMcpServerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class RecruiterMcpServerService {
    private final RecruiterMcpServerRepository repository;
    private final McpService mcpService;
    private final EncryptionUtil encryptionUtil;

    public Flux<McpServerResponse> list(String tenantId, String ownerId) {
        return repository
                .findAllByTenantIdAndOwnerIdAndActiveOrderByServerLabelAsc(
                        tenantId,
                        ownerId,
                        1)
                .map(this::toResponse);
    }

    public Mono<McpServerResponse> create(
            McpServerSaveRequest request,
            String tenantId,
            String ownerId) {
        if (request.mcpConfig() == null || request.mcpConfig().isBlank()) {
            return Mono.error(ApiException.badRequest(
                    "MCP connection values are required when registering a server."));
        }
        String label = normalizeLabel(request.serverLabel());
        String normalizedLabel = label.toLowerCase(Locale.ROOT);
        return repository
                .findByTenantIdAndOwnerIdAndNormalizedLabelAndActive(
                        tenantId,
                        ownerId,
                        normalizedLabel,
                        1)
                .flatMap(existing -> Mono.<McpServerResponse>error(
                        ApiException.conflict(
                                "An MCP server with this label is already registered.")))
                .switchIfEmpty(Mono.defer(() -> verifyAndBuild(
                                null,
                                request,
                                request.mcpConfig(),
                                tenantId,
                                ownerId,
                                label,
                                normalizedLabel)
                        .flatMap(repository::save)
                        .map(this::toResponse)));
    }

    public Mono<McpServerResponse> update(
            String serverId,
            McpServerSaveRequest request,
            String tenantId,
            String ownerId) {
        return requireOwned(serverId, tenantId, ownerId)
                .flatMap(existing -> {
                    String label = normalizeLabel(request.serverLabel());
                    String normalizedLabel = label.toLowerCase(Locale.ROOT);
                    Mono<Void> uniqueLabelCheck =
                            normalizedLabel.equals(existing.getNormalizedLabel())
                                    ? Mono.empty()
                                    : repository
                                            .findByTenantIdAndOwnerIdAndNormalizedLabelAndActive(
                                                    tenantId,
                                                    ownerId,
                                                    normalizedLabel,
                                                    1)
                                            .flatMap(duplicate -> Mono.<Void>error(
                                                    ApiException.conflict(
                                                            "An MCP server with this label is already registered.")))
                                            .then();
                    String rawConfig = request.mcpConfig() == null
                            || request.mcpConfig().isBlank()
                                    ? decryptConfig(existing)
                                    : request.mcpConfig();
                    return uniqueLabelCheck.then(verifyAndBuild(
                                    existing,
                                    request,
                                    rawConfig,
                                    tenantId,
                                    ownerId,
                                    label,
                                    normalizedLabel))
                            .flatMap(repository::save)
                            .map(this::toResponse);
                });
    }

    public Mono<List<McpToolDto>> discoverSaved(
            String serverId,
            String tenantId,
            String ownerId) {
        return requireOwned(serverId, tenantId, ownerId)
                .flatMap(server -> mcpService.discoverTools(
                        decryptConfig(server)));
    }

    public Mono<Void> delete(
            String serverId,
            String tenantId,
            String ownerId) {
        return requireOwned(serverId, tenantId, ownerId)
                .flatMap(server -> {
                    server.setActive(0);
                    server.setUpdatedAt(LocalDateTime.now());
                    return repository.save(server);
                })
                .then();
    }

    public Mono<RuntimeMcpConfig> resolveRuntime(
            String serverId,
            String tenantId,
            String ownerId,
            List<String> requestedTools) {
        return requireOwned(serverId, tenantId, ownerId)
                .map(server -> {
                    Set<String> registeredNames = server.getTools().stream()
                            .map(McpToolDto::name)
                            .collect(java.util.stream.Collectors.toSet());
                    List<String> approvedTools = requestedTools == null
                            ? List.of()
                            : requestedTools.stream()
                                    .filter(registeredNames::contains)
                                    .distinct()
                                    .toList();
                    if (approvedTools.isEmpty()) {
                        throw ApiException.badRequest(
                                "The challenge does not select any registered MCP tools.");
                    }
                    return new RuntimeMcpConfig(
                            decryptConfig(server),
                            approvedTools);
                });
    }

    private Mono<RecruiterMcpServer> verifyAndBuild(
            RecruiterMcpServer existing,
            McpServerSaveRequest request,
            String rawConfig,
            String tenantId,
            String ownerId,
            String label,
            String normalizedLabel) {
        List<String> requestedNames = uniqueSelectedTools(
                request.selectedTools());
        McpService.McpConfigSummary summary =
                mcpService.summarizeConfig(rawConfig);
        return mcpService.discoverTools(rawConfig)
                .map(discoveredTools -> {
                    var discoveredByName = discoveredTools.stream()
                            .collect(java.util.stream.Collectors.toMap(
                                    McpToolDto::name,
                                    tool -> tool,
                                    (first, ignored) -> first));
                    List<McpToolDto> selectedTools = requestedNames.stream()
                            .map(discoveredByName::get)
                            .filter(java.util.Objects::nonNull)
                            .toList();
                    if (selectedTools.size() != requestedNames.size()) {
                        throw ApiException.badRequest(
                                "One or more selected tools are no longer exposed by this MCP server.");
                    }

                    LocalDateTime now = LocalDateTime.now();
                    RecruiterMcpServer server = existing != null
                            ? existing
                            : RecruiterMcpServer.builder()
                                    .tenantId(tenantId)
                                    .ownerId(ownerId)
                                    .createdAt(now)
                                    .build();
                    server.setServerLabel(label);
                    server.setNormalizedLabel(normalizedLabel);
                    server.setTransport("stdio");
                    server.setCommand(summary.command());
                    server.setArgs(summary.args());
                    server.setEnvironmentVariables(
                            summary.environmentVariables());
                    server.setTools(selectedTools);
                    server.setEncryptedMcpConfig(
                            encryptionUtil.encrypt(rawConfig));
                    server.setVerifiedAt(now);
                    server.setUpdatedAt(now);
                    return server;
                });
    }

    private Mono<RecruiterMcpServer> requireOwned(
            String serverId,
            String tenantId,
            String ownerId) {
        return repository.findByIdAndTenantIdAndOwnerIdAndActive(
                        serverId,
                        tenantId,
                        ownerId,
                        1)
                .switchIfEmpty(Mono.error(
                        ApiException.notFound("MCP server not found.")));
    }

    private String decryptConfig(RecruiterMcpServer server) {
        try {
            return encryptionUtil.decrypt(server.getEncryptedMcpConfig());
        } catch (RuntimeException error) {
            throw ApiException.internalError(
                    "The saved MCP connection could not be loaded.");
        }
    }

    private List<String> uniqueSelectedTools(List<String> selectedTools) {
        if (selectedTools == null || selectedTools.isEmpty()) {
            throw ApiException.badRequest(
                    "Select at least one MCP tool.");
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String name : selectedTools) {
            String normalized = name == null ? "" : name.trim();
            if (normalized.isEmpty()) {
                throw ApiException.badRequest(
                        "Selected MCP tool names cannot be blank.");
            }
            unique.add(normalized);
        }
        return List.copyOf(unique);
    }

    private String normalizeLabel(String value) {
        String label = value == null ? "" : value.trim();
        if (label.isEmpty()) {
            throw ApiException.badRequest("Add an MCP server label.");
        }
        return label;
    }

    private McpServerResponse toResponse(RecruiterMcpServer server) {
        return new McpServerResponse(
                server.getId(),
                server.getServerLabel(),
                server.getTransport(),
                server.getCommand(),
                List.copyOf(server.getArgs()),
                List.copyOf(server.getEnvironmentVariables()),
                List.copyOf(server.getTools()),
                server.getVerifiedAt());
    }

    public record RuntimeMcpConfig(
            String mcpConfig,
            List<String> allowedTools) {
    }
}
