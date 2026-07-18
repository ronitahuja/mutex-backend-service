package com.mutex.admin;

import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.model.UserRole;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.model.TenantUser;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.service.OtpService;
import com.mutex.auth.service.JwtService;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.config.LocalStorageService;
import com.mutex.project.model.Project;
import com.mutex.project.service.ProjectGeneratorService;
import com.mutex.project.service.ProjectService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@Slf4j
public class AdminController {

    private final ProjectService projectService;
    private final ProjectGeneratorService projectGeneratorService;
    private final RecruiterUserRepository recruiterUserRepository;
    private final TenantUserRepository tenantUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final LocalStorageService localStorageService;
    private final OtpService otpService;
    private final JwtService jwtService;

    // ─── PROJECTS (Formerly Templates) ────────────────────────────────────────────────

    @PostMapping(value = "/projects/{id}/upload", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ApiResponse<Map<String, String>>> uploadProjectFiles(
            @PathVariable String id,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart file) {
        return localStorageService.saveProjectZip(id, file)
                .flatMap(key ->
                        projectService.getProjectById(id, true, null)
                                .flatMap(existing -> {
                                    existing.setProjectS3Key(key);
                                    return projectService.saveProject(existing);
                                })
                                .thenReturn(ApiResponse.success("Files uploaded", Map.of("key", key)))
                );
    }

    @GetMapping("/projects/{id}/files-tree")
    public Mono<ApiResponse<List<String>>> getProjectFilesTree(@PathVariable String id) {
        String key = "projects/" + id + ".zip";
        List<String> tree = localStorageService.getZipFileTree(key);
        return Mono.just(ApiResponse.success("File tree retrieved", tree));
    }

    @PostMapping("/projects/generate")
    public Mono<ApiResponse<Project>> generateProject(@RequestBody Map<String, String> request) {
        String description = request.get("description");
        String dockerImage = request.get("dockerImage");
        String difficulty = request.get("difficulty");
        String category = request.get("category");
        String language = request.get("language");
        String apiKey = request.get("apiKey");
        String model = request.getOrDefault("model", "gpt-4o");
        // isPublic = true, ownerId = null for Admins
        return projectGeneratorService.generateProject(description, dockerImage, difficulty, category, language, true, null, apiKey, model)
                .map(ApiResponse::success);
    }

    @GetMapping("/projects/{id}/file-content")
    public Mono<ApiResponse<String>> getProjectFileContent(
            @PathVariable String id,
            @RequestParam String path) {
        String key = "projects/" + id + ".zip";
        String content = localStorageService.getZipFileContent(key, path);
        if (content == null) {
            return Mono.just(ApiResponse.success("Not found or binary file", ""));
        }
        return Mono.just(ApiResponse.success("File content", content));
    }

    @GetMapping("/projects")
    public Flux<Project> listAllProjects() {
        return projectService.getAdminTemplatesIncludingInactive();
    }

    @GetMapping("/projects/{id}")
    public Mono<Project> getProject(@PathVariable String id) {
        return projectService.getProjectById(id, true, null);
    }

    @PostMapping("/projects")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<Project>> createProject(@RequestBody Project project) {
        if (project.getId() == null || project.getId().isBlank()) {
            project.setId(UUID.randomUUID().toString());
        }
        if (project.getTestCases() == null) project.setTestCases(new HashMap<>());
        if (project.getTags() == null) project.setTags(new ArrayList<>());

        project.setPublic(true);
        project.setOwnerId(null);

        log.info("Admin creating public project: {}", project.getName());
        return projectService.saveProject(project)
                .map(saved -> ApiResponse.success("Project created", saved));
    }

    @PutMapping("/projects/{id}")
    public Mono<ApiResponse<Project>> updateProject(
            @PathVariable String id,
            @RequestBody Project project) {
        return projectService.getProjectById(id, true, null)
                .flatMap(existing -> {
                    if (project.getName() != null) existing.setName(project.getName());
                    if (project.getDescription() != null) existing.setDescription(project.getDescription());
                    if (project.getReadme() != null) existing.setReadme(project.getReadme());
                    if (project.getDifficulty() != null) existing.setDifficulty(project.getDifficulty());
                    if (project.getTags() != null) existing.setTags(project.getTags());
                    if (project.getLanguages() != null) existing.setLanguages(project.getLanguages());
                    if (project.getCategory() != null) existing.setCategory(project.getCategory());
                    if (project.getProjectS3Key() != null) existing.setProjectS3Key(project.getProjectS3Key());
                    if (project.getTestCases() != null) existing.setTestCases(project.getTestCases());
                    if (project.getDockerFilePath() != null) existing.setDockerFilePath(project.getDockerFilePath());
                    if (project.getEstimatedMinutes() > 0) existing.setEstimatedMinutes(project.getEstimatedMinutes());
                    if (project.getOrder() >= 0) existing.setOrder(project.getOrder());
                    if (project.getStatus() != null) existing.setStatus(project.getStatus());
                    return projectService.saveProject(existing);
                })
                .map(saved -> ApiResponse.success("Project updated", saved));
    }

    @PatchMapping("/projects/{id}/toggle")
    public Mono<ApiResponse<Project>> toggleActive(@PathVariable String id) {
        return projectService.getProjectById(id, true, null)
                .flatMap(p -> {
                    p.setStatus(p.getStatus().equals("ACTIVE") ? "ARCHIVED" : "ACTIVE");
                    return projectService.saveProject(p);
                })
                .map(p -> ApiResponse.success("Project status toggled", p));
    }

    @DeleteMapping("/projects/{id}")
    public Mono<ApiResponse<Void>> deleteProject(@PathVariable String id) {
        return projectService.deleteProject(id, true, null)
                .thenReturn(ApiResponse.success("Project deleted", null));
    }

    @PutMapping("/projects/{id}/testcases/{tcId}")
    public Mono<ApiResponse<Project>> upsertTestCase(
            @PathVariable String id, @PathVariable String tcId,
            @RequestBody Map<String, Object> testCase) {
        return projectService.getProjectById(id, true, null)
                .flatMap(p -> {
                    Map<String, Object> tcs = p.getTestCases();
                    if (tcs == null) tcs = new HashMap<>();
                    testCase.put("id", tcId);
                    tcs.put(tcId, testCase);
                    p.setTestCases(tcs);
                    return projectService.saveProject(p);
                })
                .map(saved -> ApiResponse.success("Test case saved", saved));
    }

    @DeleteMapping("/projects/{id}/testcases/{tcId}")
    public Mono<ApiResponse<Project>> deleteTestCase(
            @PathVariable String id, @PathVariable String tcId) {
        return projectService.getProjectById(id, true, null)
                .flatMap(p -> {
                    if (p.getTestCases() != null) p.getTestCases().remove(tcId);
                    return projectService.saveProject(p);
                })
                .map(saved -> ApiResponse.success("Test case deleted", saved));
    }

    // ─── RECRUITER ENDPOINTS ────────────────────────────────────────────────────────

    @GetMapping("/recruiters")
    public Flux<RecruiterUser> listRecruiters() {
        return recruiterUserRepository.findAll()
                .map(r -> {
                    r.setPasswordHash(null);
                    return r;
                });
    }

    @PostMapping("/recruiters")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<RecruiterUser>> createRecruiter(
            @RequestBody CreateRecruiterRequest req) {
        return recruiterUserRepository.existsByCompanyEmail(req.companyEmail())
                .flatMap(exists -> {
                    if (exists) return Mono.error(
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
                .map(saved -> {
                    saved.setPasswordHash(null);
                    return ApiResponse.success("Recruiter created", saved);
                });
    }

    @DeleteMapping("/recruiters/{id}")
    public Mono<ApiResponse<Void>> deleteRecruiter(@PathVariable String id) {
        return recruiterUserRepository.findById(id)
                .doOnNext(r -> {
                    r.setActive(0);
                    r.setCompanyEmail(r.getCompanyEmail() + "_deleted_" + System.currentTimeMillis());
                })
                .flatMap(recruiterUserRepository::save)
                .thenReturn(ApiResponse.success("Recruiter removed", null));
    }

    // ─── TENANT ADMIN ENDPOINTS ───────────────────────────────────────────────────

    @GetMapping("/tenant-admins")
    public Flux<TenantUser> listTenantAdmins() {
        return tenantUserRepository.findAll()
                .map(t -> {
                    t.setPasswordHash(null);
                    return t;
                });
    }

    @PostMapping(value = "/tenant-admins", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<TenantUser>> createTenantAdmin(
            @RequestPart("email") org.springframework.http.codec.multipart.FormFieldPart emailPart,
            @RequestPart("phone") org.springframework.http.codec.multipart.FormFieldPart phonePart,
            @RequestPart("companyName") org.springframework.http.codec.multipart.FormFieldPart companyNamePart,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart filePart) {
        
        String email = emailPart.value();
        String phone = phonePart.value();
        String companyName = companyNamePart.value();

        return tenantUserRepository.existsByEmail(email)
                .flatMap(exists -> {
                    if (exists) return Mono.error(ApiException.conflict("Email already registered"));
                    String tenantId = UUID.randomUUID().toString();
                    String originalFilename = filePart.filename();
                    String extension = originalFilename.contains(".") ? originalFilename.substring(originalFilename.lastIndexOf(".")) : "";
                    
                    return localStorageService.saveLogo(tenantId, filePart, extension)
                            .flatMap(logoKey -> {
                                String resetToken = jwtService.generateToken(tenantId, email, "ONBOARDING");
                                TenantUser user = TenantUser.builder()
                                        .id(tenantId)
                                        .email(email)
                                        .phone(phone)
                                        .companyName(companyName)
                                        .companyLogoKey(logoKey)
                                        .role(UserRole.TENANT_ADMIN)
                                        .emailVerified(false)
                                        .createdAt(LocalDateTime.now())
                                        .updatedAt(LocalDateTime.now())
                                        .build();
                                return tenantUserRepository.save(user)
                                        .flatMap(saved -> otpService.sendTenantOnboardingEmail(email, resetToken).thenReturn(saved));
                            });
                })
                .map(saved -> {
                    saved.setPasswordHash(null);
                    return ApiResponse.success("Tenant Admin created successfully", saved);
                });
    }

    @PutMapping(value = "/tenant-admins/{id}", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ApiResponse<TenantUser>> updateTenantAdmin(
            @PathVariable String id,
            @RequestPart("email") org.springframework.http.codec.multipart.FormFieldPart emailPart,
            @RequestPart("phone") org.springframework.http.codec.multipart.FormFieldPart phonePart,
            @RequestPart("companyName") org.springframework.http.codec.multipart.FormFieldPart companyNamePart,
            @RequestPart(value = "file", required = false) org.springframework.http.codec.multipart.FilePart filePart) {

        String email = emailPart.value();
        String phone = phonePart.value();
        String companyName = companyNamePart.value();

        return tenantUserRepository.findById(id)
                .switchIfEmpty(Mono.error(ApiException.notFound("Tenant Admin not found")))
                .flatMap(tenant -> {
                    tenant.setPhone(phone);
                    tenant.setCompanyName(companyName);

                    Mono<TenantUser> updateLogic = Mono.just(tenant);

                    // Update email if changed
                    if (!email.equals(tenant.getEmail())) {
                        updateLogic = tenantUserRepository.existsByEmail(email)
                                .flatMap(exists -> {
                                    if (exists) return Mono.error(ApiException.conflict("Email already in use"));
                                    tenant.setEmail(email);
                                    return Mono.just(tenant);
                                });
                    }

                    // Update logo if provided
                    if (filePart != null) {
                        String originalFilename = filePart.filename();
                        String extension = originalFilename.contains(".") ? originalFilename.substring(originalFilename.lastIndexOf(".")) : "";
                        updateLogic = updateLogic.flatMap(t -> 
                                localStorageService.saveLogo(id, filePart, extension)
                                        .map(logoKey -> {
                                            t.setCompanyLogoKey(logoKey);
                                            return t;
                                        })
                        );
                    }

                    return updateLogic.flatMap(tenantUserRepository::save);
                })
                .map(saved -> {
                    saved.setPasswordHash(null);
                    return ApiResponse.success("Tenant Admin updated", saved);
                });
    }

    public record CreateRecruiterRequest(
            String name, String companyEmail, String password,
            String companyName, String companyWebsite) {
    }
}
