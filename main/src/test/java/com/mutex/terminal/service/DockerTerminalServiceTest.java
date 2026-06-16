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
        com.github.dockerjava.api.command.CreateContainerCmd createCmd = mock(com.github.dockerjava.api.command.CreateContainerCmd.class);
        when(dockerClient.createContainerCmd(anyString())).thenReturn(createCmd);
        when(createCmd.withName(anyString())).thenReturn(createCmd);
        when(createCmd.withTty(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withStdinOpen(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withAttachStdin(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withAttachStdout(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withAttachStderr(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withWorkingDir(anyString())).thenReturn(createCmd);
        when(createCmd.withHostConfig(any())).thenReturn(createCmd);
        
        com.github.dockerjava.api.command.CreateContainerResponse createResp = mock(com.github.dockerjava.api.command.CreateContainerResponse.class);
        when(createResp.getId()).thenReturn("container123");
        when(createCmd.exec()).thenReturn(createResp);

        // Mock start container
        com.github.dockerjava.api.command.StartContainerCmd startCmd = mock(com.github.dockerjava.api.command.StartContainerCmd.class, RETURNS_DEEP_STUBS);
        when(dockerClient.startContainerCmd(any())).thenReturn(startCmd);

        com.github.dockerjava.api.command.ExecCreateCmd execCreateCmd = mock(com.github.dockerjava.api.command.ExecCreateCmd.class);
        when(dockerClient.execCreateCmd(anyString())).thenReturn(execCreateCmd);
        org.mockito.Mockito.lenient().when(execCreateCmd.withCmd(any(String[].class))).thenReturn(execCreateCmd);
        org.mockito.Mockito.lenient().when(execCreateCmd.withAttachStdout(anyBoolean())).thenReturn(execCreateCmd);
        org.mockito.Mockito.lenient().when(execCreateCmd.withAttachStderr(anyBoolean())).thenReturn(execCreateCmd);
        com.github.dockerjava.api.command.ExecCreateCmdResponse execResp = mock(com.github.dockerjava.api.command.ExecCreateCmdResponse.class);
        when(execResp.getId()).thenReturn("exec123");
        when(execCreateCmd.exec()).thenReturn(execResp);

        com.github.dockerjava.api.command.ExecStartCmd execStartCmd = mock(com.github.dockerjava.api.command.ExecStartCmd.class);
        when(dockerClient.execStartCmd(anyString())).thenReturn(execStartCmd);
        when(execStartCmd.exec(any())).thenReturn(null);
        
        com.github.dockerjava.api.command.InspectImageCmd inspectImageCmd = mock(com.github.dockerjava.api.command.InspectImageCmd.class);
        when(dockerClient.inspectImageCmd(anyString())).thenReturn(inspectImageCmd);
        when(inspectImageCmd.exec()).thenReturn(new com.github.dockerjava.api.command.InspectImageResponse());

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
            dockerTerminalService.createAndStartContainer(projectId, "user1", "node:20-alpine", "Dockerfile", s3Key).block();
        } catch (Exception e) {
            // Depending on how Mono handles it, the error might be wrapped
            throw e;
        }

        // Assert
        verify(dockerClient, times(1)).copyArchiveToContainerCmd("container123");
    }
}
