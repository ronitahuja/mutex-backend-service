package com.mutex.terminal.service;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CopyArchiveToContainerCmd;
import com.mutex.config.LocalStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DockerTerminalServiceTest {

    @Mock
    private DockerClient dockerClient;

    @Mock
    private LocalStorageService localStorageService;

    @InjectMocks
    private DockerTerminalService dockerTerminalService;

    @BeforeEach
    void setUp() {
    }

    @Test
    void createAndStartContainerShouldHandleLongFileNames() throws Exception {
        // Arrange
        String projectId = "proj123";
        String s3Key = "projects/proj123/source.zip";
        
        // Create a zip file in memory with a very long filename (over 100 chars, which breaks default TarArchiveOutputStream)
        ByteArrayOutputStream zipBaos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(zipBaos)) {
            String longFileName = "a".repeat(120) + ".txt";
            zos.putNextEntry(new ZipEntry(longFileName));
            zos.write("test content".getBytes());
            zos.closeEntry();
        }
        
        InputStream zipInputStream = new ByteArrayInputStream(zipBaos.toByteArray());
        when(localStorageService.getFileStream(s3Key)).thenReturn(zipInputStream);
        
        // Mock docker container creation
        com.github.dockerjava.api.command.CreateContainerCmd createCmd = mock(com.github.dockerjava.api.command.CreateContainerCmd.class, RETURNS_DEEP_STUBS);
        when(dockerClient.createContainerCmd(anyString())).thenReturn(createCmd);
        
        com.github.dockerjava.api.command.CreateContainerResponse createResp = new com.github.dockerjava.api.command.CreateContainerResponse();
        createResp.setId("container123");
        when(createCmd.withHostConfig(any()).exec()).thenReturn(createResp);
        
        // Mock start container
        com.github.dockerjava.api.command.StartContainerCmd startCmd = mock(com.github.dockerjava.api.command.StartContainerCmd.class, RETURNS_DEEP_STUBS);
        when(dockerClient.startContainerCmd(any())).thenReturn(startCmd);
        
        // Mock copy archive
        CopyArchiveToContainerCmd copyCmd = mock(CopyArchiveToContainerCmd.class, RETURNS_DEEP_STUBS);
        when(dockerClient.copyArchiveToContainerCmd(any())).thenReturn(copyCmd);
        // It's a void method so we do nothing, actually Mockito handles void methods on deep stubs by doing nothing by default!
        // We just need to mock the method chain to return the mock.
        when(copyCmd.withTarInputStream(any())).thenReturn(copyCmd);
        when(copyCmd.withRemotePath(anyString())).thenReturn(copyCmd);
        
        // Mock terminalSessionRepository
        com.mutex.terminal.repository.TerminalSessionRepository terminalSessionRepository = mock(com.mutex.terminal.repository.TerminalSessionRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(dockerTerminalService, "terminalSessionRepository", terminalSessionRepository);
        when(terminalSessionRepository.save(any())).thenReturn(reactor.core.publisher.Mono.just(new com.mutex.terminal.model.TerminalSession()));
        
        // Act - this will throw IllegalArgumentException if LONGFILE_POSIX is not set inside the lambda
        // Since it's a Mono.fromCallable, we can just block to execute it
        try {
            dockerTerminalService.createAndStartContainer(projectId, "user1", "node:20-alpine", s3Key).block();
        } catch (Exception e) {
            // Depending on how Mono handles it, the error might be wrapped
            throw e;
        }
        
        // Assert
        verify(dockerClient, times(1)).copyArchiveToContainerCmd("container123");
    }
}
