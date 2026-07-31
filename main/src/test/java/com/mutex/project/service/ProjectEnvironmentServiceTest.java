package com.mutex.project.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.common.exception.ApiException;
import com.mutex.common.util.EncryptionUtil;
import com.mutex.project.model.Project;
import com.mutex.terminal.model.ProjectImage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProjectEnvironmentServiceTest {

    @Test
    void normalizesDotenvBeforeEncryptingAndRestoresDockerVariables() {
        EncryptionUtil encryptionUtil = mock(EncryptionUtil.class);
        ProjectEnvironmentService service =
                new ProjectEnvironmentService(encryptionUtil);
        String normalized = """
                DATABASE_URL=mongodb://localhost/app
                API_TOKEN=token with spaces
                EMPTY=
                """.stripTrailing();
        when(encryptionUtil.encrypt(normalized)).thenReturn("ciphertext");
        when(encryptionUtil.decrypt("ciphertext")).thenReturn(normalized);

        ProjectEnvironmentService.SecuredEnvironment secured = service.secure("""
                # Runtime configuration
                export DATABASE_URL=mongodb://localhost/app
                API_TOKEN="token with spaces" # recruiter only
                EMPTY=
                """);

        assertTrue(secured.configured());
        assertEquals("ciphertext", secured.encryptedEnvironmentFile());
        assertEquals(64, secured.revision().length());
        assertEquals(
                List.of(
                        "DATABASE_URL=mongodb://localhost/app",
                        "API_TOKEN=token with spaces",
                        "EMPTY="),
                service.resolveDockerEnvironment("ciphertext"));
    }

    @Test
    void rejectsMalformedDuplicateAndRuntimeReservedVariables() {
        ProjectEnvironmentService service =
                new ProjectEnvironmentService(mock(EncryptionUtil.class));

        assertThrows(ApiException.class, () -> service.secure("NOT_A_PAIR"));
        assertThrows(ApiException.class, () -> service.secure("TOKEN=one\nTOKEN=two"));
        assertThrows(ApiException.class, () -> service.secure("PATH=/tmp/bin"));
        assertThrows(ApiException.class, () -> service.secure("MUTEX_TOKEN=value"));
    }

    @Test
    void sensitiveEnvironmentFieldsAreNeverSerializedToProjectResponses() throws Exception {
        Project project = Project.builder()
                .id("project-1")
                .encryptedEnvironmentFile("project-ciphertext")
                .environmentRevision("project-revision")
                .environmentConfigured(true)
                .createdAt(null)
                .updatedAt(null)
                .build();
        ProjectImage image = ProjectImage.builder()
                .id("image-1")
                .encryptedEnvironmentFile("image-ciphertext")
                .environmentRevision("image-revision")
                .createdAt(null)
                .build();
        ObjectMapper objectMapper = new ObjectMapper();

        String projectJson = objectMapper.writeValueAsString(project);
        String imageJson = objectMapper.writeValueAsString(image);

        assertFalse(projectJson.contains("project-ciphertext"));
        assertFalse(projectJson.contains("environmentRevision"));
        assertTrue(projectJson.contains("\"environmentConfigured\":true"));
        assertFalse(imageJson.contains("image-ciphertext"));
    }

    @Test
    void projectEnvironmentCiphertextUsesTheRequestedMongoFieldName() throws Exception {
        org.springframework.data.mongodb.core.mapping.Field mongoField =
                Project.class
                        .getDeclaredField("encryptedEnvironmentFile")
                        .getAnnotation(
                                org.springframework.data.mongodb.core.mapping.Field.class);

        assertEquals("env", mongoField.value());
    }
}
