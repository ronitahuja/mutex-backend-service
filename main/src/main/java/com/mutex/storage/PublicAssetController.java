package com.mutex.storage;

import com.mutex.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/public")
@RequiredArgsConstructor
public class PublicAssetController {
    private final R2StorageService r2StorageService;

    @GetMapping("/logos/{filename}")
    public Mono<ResponseEntity<Resource>> getTenantLogo(
            @PathVariable String filename) {
        if (filename == null
                || !filename.matches(
                        "[a-zA-Z0-9_-]+\\.(png|jpe?g|gif|webp|svg)")) {
            return Mono.error(ApiException.notFound(
                    "Tenant logo not found"));
        }
        return r2StorageService
                .openObject("logos/" + filename, null)
                .map(storedObject -> {
                    MediaType contentType =
                            storedObject.contentType() == null
                                    ? MediaTypeFactory
                                            .getMediaType(filename)
                                            .orElse(MediaType
                                                    .APPLICATION_OCTET_STREAM)
                                    : MediaType.parseMediaType(
                                            storedObject.contentType());
                    return ResponseEntity.ok()
                            .header(
                                    "X-Content-Type-Options",
                                    "nosniff")
                            .header(
                                    "Content-Security-Policy",
                                    "default-src 'none'; "
                                            + "style-src 'unsafe-inline'; "
                                            + "sandbox")
                            .header(
                                    HttpHeaders.CACHE_CONTROL,
                                    "public, max-age=300")
                            .contentLength(storedObject.contentLength())
                            .contentType(contentType)
                            .body((Resource) new InputStreamResource(
                                    storedObject.stream()));
                });
    }
}
