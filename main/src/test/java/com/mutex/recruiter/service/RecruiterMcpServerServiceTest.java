package com.mutex.recruiter.service;

import com.mutex.ai.service.mcp.McpService;
import com.mutex.common.util.EncryptionUtil;
import com.mutex.recruiter.dto.McpServerSaveRequest;
import com.mutex.recruiter.dto.McpToolDto;
import com.mutex.recruiter.model.RecruiterMcpServer;
import com.mutex.recruiter.repository.RecruiterMcpServerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecruiterMcpServerServiceTest {
    private static final String TENANT_ID = "tenant-1";
    private static final String OWNER_ID = "recruiter-1";
    private static final String RAW_CONFIG = """
            {"transport":"stdio","command":"npx","args":["-y","server"],"env":{"TOKEN":"secret"}}
            """;

    private RecruiterMcpServerRepository repository;
    private McpService mcpService;
    private EncryptionUtil encryptionUtil;
    private RecruiterMcpServerService service;

    @BeforeEach
    void setUp() {
        repository = mock(RecruiterMcpServerRepository.class);
        mcpService = mock(McpService.class);
        encryptionUtil = mock(EncryptionUtil.class);
        service = new RecruiterMcpServerService(
                repository,
                mcpService,
                encryptionUtil);
    }

    @Test
    void registersMultipleSelectedToolsAndReturnsOnlySafeConnectionMetadata() {
        when(repository
                .findByTenantIdAndOwnerIdAndNormalizedLabelAndActive(
                        TENANT_ID,
                        OWNER_ID,
                        "github server",
                        1))
                .thenReturn(Mono.empty());
        mockDiscovery();
        when(encryptionUtil.encrypt(RAW_CONFIG))
                .thenReturn("encrypted-config");
        when(repository.save(any(RecruiterMcpServer.class)))
                .thenAnswer(invocation -> {
                    RecruiterMcpServer server = invocation.getArgument(0);
                    server.setId("server-1");
                    return Mono.just(server);
                });

        StepVerifier.create(service.create(
                        new McpServerSaveRequest(
                                " GitHub Server ",
                                RAW_CONFIG,
                                List.of("search_issues", "get_issue")),
                        TENANT_ID,
                        OWNER_ID))
                .assertNext(response -> {
                    assertEquals("server-1", response.id());
                    assertEquals("GitHub Server", response.serverLabel());
                    assertEquals("npx", response.command());
                    assertEquals(List.of("TOKEN"), response.environmentVariables());
                    assertEquals(
                            List.of("search_issues", "get_issue"),
                            response.tools().stream()
                                    .map(McpToolDto::name)
                                    .toList());
                    assertFalse(response.toString().contains("secret"));
                    assertFalse(response.toString().contains("encrypted-config"));
                })
                .verifyComplete();

        verify(encryptionUtil).encrypt(RAW_CONFIG);
    }

    @Test
    void editingToolsReusesTheEncryptedServerEnvironmentWithoutReentry() {
        RecruiterMcpServer existing = savedServer();
        when(repository.findByIdAndTenantIdAndOwnerIdAndActive(
                "server-1",
                TENANT_ID,
                OWNER_ID,
                1))
                .thenReturn(Mono.just(existing));
        when(encryptionUtil.decrypt("encrypted-config"))
                .thenReturn(RAW_CONFIG);
        when(encryptionUtil.encrypt(RAW_CONFIG))
                .thenReturn("rotated-encrypted-config");
        mockDiscovery();
        when(repository.save(any(RecruiterMcpServer.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        StepVerifier.create(service.update(
                        "server-1",
                        new McpServerSaveRequest(
                                "GitHub Server",
                                null,
                                List.of("get_issue")),
                        TENANT_ID,
                        OWNER_ID))
                .assertNext(response -> assertEquals(
                        List.of("get_issue"),
                        response.tools().stream()
                                .map(McpToolDto::name)
                                .toList()))
                .verifyComplete();

        verify(encryptionUtil).decrypt("encrypted-config");
        verify(mcpService).discoverTools(RAW_CONFIG);
        verify(encryptionUtil).encrypt(RAW_CONFIG);
    }

    @Test
    void runtimeUsesTheSavedEnvironmentAndIntersectsTheChallengeAllowlist() {
        when(repository.findByIdAndTenantIdAndOwnerIdAndActive(
                "server-1",
                TENANT_ID,
                OWNER_ID,
                1))
                .thenReturn(Mono.just(savedServer()));
        when(encryptionUtil.decrypt("encrypted-config"))
                .thenReturn(RAW_CONFIG);

        StepVerifier.create(service.resolveRuntime(
                        "server-1",
                        TENANT_ID,
                        OWNER_ID,
                        List.of("search_issues", "not_registered", "search_issues")))
                .assertNext(runtime -> {
                    assertEquals(RAW_CONFIG, runtime.mcpConfig());
                    assertEquals(List.of("search_issues"), runtime.allowedTools());
                })
                .verifyComplete();
    }

    private void mockDiscovery() {
        when(mcpService.summarizeConfig(RAW_CONFIG))
                .thenReturn(new McpService.McpConfigSummary(
                        "npx",
                        List.of("-y", "server"),
                        List.of("TOKEN")));
        when(mcpService.discoverTools(RAW_CONFIG))
                .thenReturn(Mono.just(List.of(
                        new McpToolDto(
                                "search_issues",
                                "Search repository issues."),
                        new McpToolDto(
                                "get_issue",
                                "Load one issue."))));
    }

    private RecruiterMcpServer savedServer() {
        return RecruiterMcpServer.builder()
                .id("server-1")
                .tenantId(TENANT_ID)
                .ownerId(OWNER_ID)
                .serverLabel("GitHub Server")
                .normalizedLabel("github server")
                .command("npx")
                .args(List.of("-y", "server"))
                .environmentVariables(List.of("TOKEN"))
                .tools(List.of(
                        new McpToolDto(
                                "search_issues",
                                "Search repository issues."),
                        new McpToolDto(
                                "get_issue",
                                "Load one issue.")))
                .encryptedMcpConfig("encrypted-config")
                .verifiedAt(LocalDateTime.now())
                .build();
    }
}
