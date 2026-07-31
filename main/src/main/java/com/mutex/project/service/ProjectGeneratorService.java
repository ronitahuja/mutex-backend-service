package com.mutex.project.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.common.exception.ApiException;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectFile;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.storage.R2StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectGeneratorService {
    private final ProjectRepository projectRepository;
    private final RecruiterUserRepository recruiterUserRepository;
    private final ObjectMapper objectMapper;
    private final R2StorageService r2StorageService;

    public Mono<Project> generateProject(String description, String dockerImage, String difficulty, String category, String language, String ownerId, String openAiApiKey, String model) {
        return generateProject(
                description,
                dockerImage,
                difficulty,
                category,
                language,
                ownerId,
                openAiApiKey,
                model,
                null);
    }

    public Mono<Project> generateProject(
            String description,
            String dockerImage,
            String difficulty,
            String category,
            String language,
            String ownerId,
            String openAiApiKey,
            String model,
            String requestTenantId) {
        if (openAiApiKey == null || openAiApiKey.isEmpty()) {
            return Mono.error(ApiException.badRequest("OpenAI API key not configured"));
        }
        if (model == null || model.isEmpty()) {
            return Mono.error(ApiException.badRequest("OpenAI model not configured for generation"));
        }

        String systemPrompt = buildGenerationSystemPrompt();
        String userPrompt = buildGenerationUserPrompt(description, dockerImage, difficulty, category, language);

        return (requestTenantId == null || requestTenantId.isBlank()
                ? recruiterUserRepository.findById(ownerId)
                : recruiterUserRepository.findByIdAndTenantId(
                        ownerId,
                        requestTenantId))
                .map(recruiter -> recruiter.getTenantId())
                .filter(tenantId -> tenantId != null
                        && !tenantId.isBlank())
                .switchIfEmpty(Mono.error(ApiException.forbidden(
                        "Recruiter tenant scope is unavailable")))
                .flatMap(tenantId ->
                        callOpenAI(
                                systemPrompt,
                                userPrompt,
                                openAiApiKey,
                                model)
                                .flatMap(aiResponse ->
                                        parseAndSaveProject(
                                                aiResponse,
                                                dockerImage,
                                                difficulty,
                                                category,
                                                language,
                                                ownerId,
                                                tenantId)));
    }

    private String buildGenerationSystemPrompt() {
        return """
                You are an expert software engineer creating coding projects.
                When given a project description, generate a complete project structure with:
                1. A clear problem statement
                2. Starter code files with intentional bugs or incomplete implementations that candidates must fix
                3. Test cases to validate the solution
                
                Respond ONLY with a valid JSON object in this exact format:
                {
                  "name": "Project name",
                  "description": "Brief description",
                  "files": [
                    {"path": "relative/path/to/file.ext", "content": "file content here", "language": "javascript"}
                  ],
                  "testCases": {
                    "version": "1.0",
                    "tests": [
                      {"id": "t1", "name": "Test name", "type": "command", "command": "node test.js", "expectedBodyContains": "PASS"}
                    ]
                  },
                  "startCommand": "npm start"
                }
                
                Make the starter code have intentional but realistic issues that a good developer should identify and fix.
                """;
    }

    private String buildGenerationUserPrompt(String description, String dockerImage, String difficulty, String category, String language) {
        return "Create a coding project based on this description:\n\n" +
                description + "\n\n" +
                "Docker image: " + (dockerImage != null ? dockerImage : "node:20-alpine") + "\n" +
                "Difficulty: " + (difficulty != null ? difficulty : "MEDIUM") + "\n" +
                "Category: " + (category != null ? category : "fullstack") + "\n" +
                "Language: " + (language != null ? language : "javascript") + "\n\n" +
                "Generate realistic starter files with bugs that need fixing.";
    }

    @SuppressWarnings("unchecked")
    private Mono<String> callOpenAI(String systemPrompt, String userPrompt, String openAiApiKey, String model) {
        WebClient client = WebClient.builder()
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + openAiApiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();

        List<Map<String, String>> messages = List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)
        );
        Map<String, Object> requestBody = Map.of(
                "model", model,
                "messages", messages,
                "max_tokens", 4096,
                "temperature", 0.7
        );

        return client.post()
                .uri("https://api.openai.com/v1/chat/completions")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
                    Map<String, Object> message = (Map<String, Object>) choices.get(0).get("message");
                    return (String) message.get("content");
                })
                .onErrorMap(e -> ApiException.internalError("AI generation failed: " + e.getMessage()));
    }

    @SuppressWarnings("unchecked")
    private Mono<Project> parseAndSaveProject(
            String aiResponse,
            String dockerImage,
            String difficulty,
            String category,
            String language,
            String ownerId,
            String tenantId) {
        try {
            // Extract JSON from potential markdown code blocks
            String json = aiResponse;
            if (aiResponse.contains("```json")) {
                json = aiResponse.substring(aiResponse.indexOf("```json") + 7, aiResponse.lastIndexOf("```")).trim();
            } else if (aiResponse.contains("```")) {
                json = aiResponse.substring(aiResponse.indexOf("```") + 3, aiResponse.lastIndexOf("```")).trim();
            }

            Map<String, Object> parsed = objectMapper.readValue(json, Map.class);

            List<ProjectFile> projectFiles = new ArrayList<>();
            List<Map<String, Object>> filesData = (List<Map<String, Object>>) parsed.get("files");
            if (filesData != null) {
                for (Map<String, Object> fd : filesData) {
                    projectFiles.add(ProjectFile.builder()
                            .path((String) fd.get("path"))
                            .content((String) fd.get("content"))
                            .language((String) fd.get("language"))
                            .isDirectory(false)
                            .sizeBytes(fd.get("content") != null ? ((String) fd.get("content")).getBytes().length : 0)
                            .build());
                }
            }

            Project project = Project.builder()
                    .tenantId(tenantId)
                    .ownerId(ownerId)
                    .name((String) parsed.getOrDefault("name", "Generated Project"))
                    .description((String) parsed.getOrDefault("description", "AI-generated project"))
                    .readme("## AI Generated Project")
                    .difficulty(difficulty != null ? difficulty : "MEDIUM")
                    .tags(new ArrayList<>())
                    .languages(language != null ? List.of(language) : List.of("JavaScript"))
                    .category(category != null ? category : "fullstack")
                    .dockerFilePath("Dockerfile")
                    .testCases((Map<String, Object>) parsed.get("testCases"))
                    .status("ACTIVE")
                    .estimatedMinutes(60)
                    .createdAt(LocalDateTime.now())
                    .updatedAt(LocalDateTime.now())
                    .build();

            return projectRepository.save(project)
                    .flatMap(savedProject -> {
                        if (projectFiles.isEmpty()) {
                            return Mono.just(savedProject);
                        }
                        return createZipFromMemory(savedProject.getId(), projectFiles)
                                .flatMap(key -> {
                                    savedProject.setProjectArchiveKey(key);
                                    return projectRepository.save(savedProject);
                                });
                    });
        } catch (Exception e) {
            log.error("Failed to parse AI response: {}", e.getMessage());
            return Mono.error(ApiException.internalError("Failed to parse generated project: " + e.getMessage()));
        }
    }

    private Mono<String> createZipFromMemory(String id, List<ProjectFile> files) {
        return Mono.fromCallable(() -> {
            java.io.ByteArrayOutputStream output =
                    new java.io.ByteArrayOutputStream();
            try (java.util.zip.ZipOutputStream zos =
                         new java.util.zip.ZipOutputStream(output)) {
                for (ProjectFile file : files) {
                    if (file.isDirectory()) continue;
                    java.util.zip.ZipEntry zipEntry = new java.util.zip.ZipEntry(file.getPath());
                    zos.putNextEntry(zipEntry);
                    zos.write(file.getContent().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    zos.closeEntry();
                }
            }
            return output.toByteArray();
        })
                .subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic())
                .flatMap(zipBytes ->
                        r2StorageService.saveProjectZip(id, zipBytes));
    }
}
