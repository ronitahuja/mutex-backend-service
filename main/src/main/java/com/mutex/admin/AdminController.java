package com.mutex.admin;

import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.model.UserRole;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.project.model.Template;
import com.mutex.project.service.TemplateService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.*;

import com.mutex.config.LocalStorageService;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@Slf4j
public class AdminController {

    private final TemplateService templateService;
    private final RecruiterUserRepository recruiterUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final LocalStorageService localStorageService;

    // ══════════════════════════════════════════════════════════════
    //  TEMPLATE ENDPOINTS
    // ══════════════════════════════════════════════════════════════

    @PostMapping(value = "/templates/{id}/upload", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ApiResponse<Map<String, String>>> uploadTemplateFiles(
            @PathVariable String id,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart file) {
        return localStorageService.saveProjectZip(id, file)
                .flatMap(key ->
                    templateService.getTemplateById(id)
                        .flatMap(existing -> {
                            existing.setS3Key(key);
                            return templateService.saveTemplate(existing);
                        })
                        .thenReturn(ApiResponse.success("Files uploaded", Map.of("key", key)))
                );
    }

    @GetMapping("/templates/{id}/files-tree")
    public Mono<ApiResponse<List<String>>> getTemplateFilesTree(@PathVariable String id) {
        String key = "projects/" + id + ".zip";
        List<String> tree = localStorageService.getZipFileTree(key);
        return Mono.just(ApiResponse.success("File tree retrieved", tree));
    }

    
    @GetMapping("/templates/{id}/file-content")
    public Mono<ApiResponse<String>> getTemplateFileContent(
            @PathVariable String id,
            @RequestParam String path) {
        String key = "projects/" + id + ".zip";
        String content = localStorageService.getZipFileContent(key, path);
        if (content == null) {
            return Mono.just(ApiResponse.success("Not found or binary file", ""));
        }
        return Mono.just(ApiResponse.success("File content", content));
    }
@GetMapping("/templates")
    public Flux<Template> listAllTemplates() {
        return templateService.getAllTemplatesIncludingInactive();
    }

    @GetMapping("/templates/{id}")
    public Mono<Template> getTemplate(@PathVariable String id) {
        return templateService.getTemplateById(id);
    }

    @PostMapping("/templates")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<Template>> createTemplate(@RequestBody Template template) {
        if (template.getId() == null || template.getId().isBlank()) {
            template.setId(UUID.randomUUID().toString());
        }

        if (template.getTestCases() == null) template.setTestCases(new HashMap<>());
        if (template.getTags()      == null) template.setTags(new ArrayList<>());
        template.setActive(true);
        log.info("Admin creating template: {}", template.getName());
        return templateService.saveTemplate(template)
                .map(saved -> ApiResponse.success("Template created", saved));
    }

    @PutMapping("/templates/{id}")
    public Mono<ApiResponse<Template>> updateTemplate(
            @PathVariable String id,
            @RequestBody Template template) {
        return templateService.getTemplateById(id)
                .flatMap(existing -> {
                    if (template.getName()            != null) existing.setName(template.getName());
                    if (template.getDescription()     != null) existing.setDescription(template.getDescription());
                    if (template.getReadme()          != null) existing.setReadme(template.getReadme());
                    if (template.getDifficulty()      != null) existing.setDifficulty(template.getDifficulty());
                    if (template.getTags()            != null) existing.setTags(template.getTags());
                    if (template.getLanguage()        != null) existing.setLanguage(template.getLanguage());
                    if (template.getCategory()        != null) existing.setCategory(template.getCategory());
                    if (template.getS3Key()           != null) existing.setS3Key(template.getS3Key());
                    if (template.getTestCases()       != null) existing.setTestCases(template.getTestCases());
                    if (template.getDockerImage()     != null) existing.setDockerImage(template.getDockerImage());
                    if (template.getStartCommand()    != null) existing.setStartCommand(template.getStartCommand());
                    if (template.getEstimatedMinutes() > 0)   existing.setEstimatedMinutes(template.getEstimatedMinutes());
                    if (template.getOrder()           >= 0)   existing.setOrder(template.getOrder());
                    existing.setActive(template.isActive());
                    return templateService.saveTemplate(existing);
                })
                .map(saved -> ApiResponse.success("Template updated", saved));
    }

    @PatchMapping("/templates/{id}/toggle")
    public Mono<ApiResponse<Template>> toggleActive(@PathVariable String id) {
        return templateService.getTemplateById(id)
                .flatMap(t -> { t.setActive(!t.isActive()); return templateService.saveTemplate(t); })
                .map(t -> ApiResponse.success(t.isActive() ? "Template published" : "Template unpublished", t));
    }

    @DeleteMapping("/templates/{id}")
    public Mono<ApiResponse<Void>> deleteTemplate(@PathVariable String id) {
        return templateService.deleteTemplate(id)
                .thenReturn(ApiResponse.<Void>success("Template deleted", null));
    }

    @PutMapping("/templates/{id}/testcases/{tcId}")
    public Mono<ApiResponse<Template>> upsertTestCase(
            @PathVariable String id, @PathVariable String tcId,
            @RequestBody Map<String, Object> testCase) {
        return templateService.getTemplateById(id)
                .flatMap(t -> {
                    Map<String, Object> tcs = t.getTestCases();
                    if (tcs == null) tcs = new HashMap<>();
                    testCase.put("id", tcId);
                    tcs.put(tcId, testCase);
                    t.setTestCases(tcs);
                    return templateService.saveTemplate(t);
                })
                .map(saved -> ApiResponse.success("Test case saved", saved));
    }

    @DeleteMapping("/templates/{id}/testcases/{tcId}")
    public Mono<ApiResponse<Template>> deleteTestCase(
            @PathVariable String id, @PathVariable String tcId) {
        return templateService.getTemplateById(id)
                .flatMap(t -> {
                    if (t.getTestCases() != null) t.getTestCases().remove(tcId);
                    return templateService.saveTemplate(t);
                })
                .map(saved -> ApiResponse.success("Test case deleted", saved));
    }

    // ══════════════════════════════════════════════════════════════
    //  RECRUITER ENDPOINTS
    // ══════════════════════════════════════════════════════════════

    public record CreateRecruiterRequest(
            String name, String companyEmail, String password,
            String companyName, String companyWebsite) {}

    /** List all recruiters (password hash stripped) */
    @GetMapping("/recruiters")
    public Flux<RecruiterUser> listRecruiters() {
        return recruiterUserRepository.findAll()
                .map(r -> { r.setPasswordHash(null); return r; });
    }

    /** Admin creates a recruiter account directly */
    @PostMapping("/recruiters")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<RecruiterUser>> createRecruiter(
            @RequestBody CreateRecruiterRequest req) {
        return recruiterUserRepository.existsByCompanyEmail(req.companyEmail())
                .flatMap(exists -> {
                    if (exists) return Mono.<RecruiterUser>error(
                            ApiException.conflict("Email already registered"));
                    RecruiterUser r = RecruiterUser.builder()
                            .id(UUID.randomUUID().toString())
                            .name(req.name())
                            .companyEmail(req.companyEmail())
                            .passwordHash(passwordEncoder.encode(req.password()))
                            .companyName(req.companyName() != null ? req.companyName() : "")
                            .companyWebsite(req.companyWebsite() != null ? req.companyWebsite() : "")
                            .role(UserRole.RECRUITER)
                            .emailVerified(true)
                            .createdAt(LocalDateTime.now())
                            .updatedAt(LocalDateTime.now())
                            .build();
                    return recruiterUserRepository.save(r);
                })
                .map(saved -> { saved.setPasswordHash(null); return ApiResponse.success("Recruiter created", saved); });
    }

    /** Delete a recruiter */
    @DeleteMapping("/recruiters/{id}")
    public Mono<ApiResponse<Void>> deleteRecruiter(@PathVariable String id) {
        return recruiterUserRepository.deleteById(id)
                .thenReturn(ApiResponse.<Void>success("Recruiter removed", null));
    }
}
