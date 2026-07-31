package com.mutex.storage;

import com.mutex.common.dto.PageResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.PageSpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

@Service
@Slf4j
public class R2StorageService {
    private static final String PROJECTS_PREFIX = "projects/";
    private static final String SKILLS_PREFIX = "skills/";
    private static final String LOGOS_PREFIX = "logos/";
    private static final String RECORDINGS_PREFIX = "recordings/";
    private static final int DELETE_BATCH_SIZE = 1_000;
    private static final int MAX_PROJECT_FILE_COUNT = 5_000;
    private static final long MAX_PROJECT_ARCHIVE_BYTES =
            100L * 1024 * 1024;
    private static final long MAX_SKILL_ARCHIVE_BYTES =
            50L * 1024 * 1024;
    private static final long MAX_LOGO_BYTES =
            5L * 1024 * 1024;
    private static final long MAX_RECORDING_SEGMENT_BYTES =
            10L * 1024 * 1024;

    private final S3Client r2Client;
    private final String bucket;

    public R2StorageService(
            S3Client r2Client,
            @Value("${cloudflare.r2.bucket}") String bucket) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException(
                    "cloudflare.r2.bucket must be configured");
        }
        this.r2Client = r2Client;
        this.bucket = bucket.trim();
    }

    public Mono<String> saveProjectZip(String id, FilePart filePart) {
        return saveFilePart(
                PROJECTS_PREFIX + safeIdentifier(id) + ".zip",
                filePart,
                "application/zip",
                MAX_PROJECT_ARCHIVE_BYTES,
                "Project ZIPs must be 100 MB or smaller after dependency "
                        + "and generated folders are removed");
    }

    public Mono<String> saveProjectZip(String id, byte[] zipBytes) {
        String key = PROJECTS_PREFIX + safeIdentifier(id) + ".zip";
        return putBytes(key, zipBytes, "application/zip").thenReturn(key);
    }

    public Mono<String> saveSkillZip(String id, FilePart filePart) {
        return saveFilePart(
                SKILLS_PREFIX + safeIdentifier(id) + ".zip",
                filePart,
                "application/zip",
                MAX_SKILL_ARCHIVE_BYTES,
                "Skill ZIPs must be 50 MB or smaller");
    }

    public Mono<String> saveLogo(
            String id,
            FilePart filePart,
            String extension) {
        String safeExtension = safeLogoExtension(extension);
        return saveFilePart(
                LOGOS_PREFIX + safeIdentifier(id) + safeExtension,
                filePart,
                logoContentType(safeExtension),
                MAX_LOGO_BYTES,
                "Company logos must be 5 MB or smaller");
    }

    public Mono<Void> putBytes(
            String key,
            byte[] content,
            String contentType) {
        requireSafeKey(key);
        byte[] safeContent = content == null ? new byte[0] : content;
        return blocking(() -> {
            putFileContent(
                    key,
                    RequestBody.fromBytes(safeContent),
                    contentType);
            return null;
        }).then();
    }

    public InputStream getFileStream(String key) {
        requireSafeKey(key);
        try {
            return r2Client.getObject(GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .build());
        } catch (RuntimeException error) {
            throw mapStorageError("read", error);
        }
    }

    public Mono<StoredObject> openObject(
            String key,
            String range) {
        requireSafeKey(key);
        return blocking(() -> {
            try {
                GetObjectRequest.Builder request = GetObjectRequest.builder()
                        .bucket(bucket)
                        .key(key);
                if (range != null && !range.isBlank()) {
                    request.range(range.trim());
                }
                ResponseInputStream<GetObjectResponse> stream =
                        r2Client.getObject(request.build());
                GetObjectResponse response = stream.response();
                return new StoredObject(
                        stream,
                        response.contentLength(),
                        response.contentType(),
                        response.contentRange(),
                        response.eTag());
            } catch (RuntimeException error) {
                throw mapStorageError("read", error);
            }
        });
    }

    public Mono<List<String>> getZipFileTree(String key) {
        return blocking(() -> {
            List<String> files = new ArrayList<>();
            try (InputStream storedObject = getFileStream(key);
                 ZipInputStream zipInput = new ZipInputStream(storedObject)) {
                ZipEntry entry;
                int scannedFiles = 0;
                while ((entry = zipInput.getNextEntry()) != null) {
                    if (!entry.isDirectory()) {
                        if (scannedFiles >= MAX_PROJECT_FILE_COUNT) {
                            throw ApiException.badRequest(
                                    "Project archives may contain at most "
                                            + MAX_PROJECT_FILE_COUNT
                                            + " files");
                        }
                        scannedFiles++;
                        if (!isHiddenProjectFile(entry.getName())) {
                            files.add(entry.getName());
                        }
                    }
                    zipInput.closeEntry();
                }
            }
            return files;
        });
    }

    public Mono<PageResponse<String>> getZipFileTree(
            String key,
            PageSpec pageSpec) {
        return blocking(() -> {
            List<String> pageItems = new ArrayList<>(pageSpec.size());
            long pageStart = (long) pageSpec.page() * pageSpec.size();
            long pageEnd = pageStart + pageSpec.size();
            long totalFiles = 0;
            int scannedFiles = 0;
            try (InputStream storedObject = getFileStream(key);
                 ZipInputStream zipInput = new ZipInputStream(storedObject)) {
                ZipEntry entry;
                while ((entry = zipInput.getNextEntry()) != null) {
                    if (!entry.isDirectory()) {
                        if (scannedFiles >= MAX_PROJECT_FILE_COUNT) {
                            throw ApiException.badRequest(
                                    "Project archives may contain at most "
                                            + MAX_PROJECT_FILE_COUNT
                                            + " files");
                        }
                        scannedFiles++;
                        if (!isHiddenProjectFile(entry.getName())) {
                            if (totalFiles >= pageStart
                                    && totalFiles < pageEnd) {
                                pageItems.add(entry.getName());
                            }
                            totalFiles++;
                        }
                    }
                    zipInput.closeEntry();
                }
            }
            return PageResponse.of(
                    pageItems,
                    pageSpec.page(),
                    pageSpec.size(),
                    totalFiles);
        });
    }

    private static boolean isHiddenProjectFile(String entryName) {
        if (entryName == null || entryName.isBlank()) {
            return true;
        }
        String normalized = entryName
                .replace('\\', '/')
                .toLowerCase(java.util.Locale.ROOT);
        String filename = normalized.substring(
                normalized.lastIndexOf('/') + 1);
        String[] segments = normalized.split("/");
        for (int index = 0; index < segments.length - 1; index++) {
            if (isIgnoredProjectDirectory(segments[index])) {
                return true;
            }
        }
        return filename.equals(".mutex-runtime.dockerfile")
                || filename.equals(".env")
                || filename.startsWith(".env.")
                || filename.endsWith(".env")
                || filename.equals(".ds_store")
                || filename.endsWith(".pyc")
                || filename.endsWith(".pyo");
    }

    public Mono<String> getZipFileContent(
            String key,
            String filePath) {
        return blocking(() -> {
            try (InputStream storedObject = getFileStream(key);
                 ZipInputStream zipInput = new ZipInputStream(storedObject)) {
                ZipEntry entry;
                while ((entry = zipInput.getNextEntry()) != null) {
                    if (!entry.isDirectory()
                            && entry.getName().equals(filePath)) {
                        ByteArrayOutputStream output =
                                new ByteArrayOutputStream();
                        zipInput.transferTo(output);
                        return output.toString(StandardCharsets.UTF_8);
                    }
                    zipInput.closeEntry();
                }
            }
            return null;
        });
    }

    public Mono<Void> updateFileInZip(
            String key,
            String filePath,
            String content) {
        requireSafeKey(key);
        return mutateZip(key, filePath, content, false);
    }

    public Mono<Void> deleteFileFromZip(
            String key,
            String filePath) {
        requireSafeKey(key);
        return mutateZip(key, filePath, null, true);
    }

    /**
     * Stores each browser segment under an R2-only staging prefix. Mongo keeps
     * the final recording key only. Completion assembles these ordered parts
     * into the single WebM object referenced by the recording document.
     */
    public Mono<Long> appendRecordingSegment(
            String storageKey,
            int partIndex,
            FilePart filePart) {
        requireRecordingKey(storageKey);
        if (partIndex < 0) {
            return Mono.error(ApiException.badRequest(
                    "Recording part index must not be negative"));
        }
        String partKey = recordingPartKey(storageKey, partIndex);
        Mono<Void> reset = partIndex == 0
                ? deleteRecordingArtifacts(storageKey)
                : Mono.empty();
        return reset
                .then(saveFilePart(
                        partKey,
                        filePart,
                        "video/webm",
                        MAX_RECORDING_SEGMENT_BYTES,
                        "Recording segments must be 10 MB or smaller"))
                .then(recordingParts(storageKey))
                .map(parts -> parts.stream()
                        .mapToLong(S3Object::size)
                        .sum());
    }

    public Mono<Long> completeRecording(String storageKey) {
        requireRecordingKey(storageKey);
        return blocking(() -> completeRecordingBlocking(storageKey));
    }

    public Mono<Void> deleteObject(String key) {
        requireSafeKey(key);
        return blocking(() -> {
            r2Client.deleteObject(request -> request
                    .bucket(bucket)
                    .key(key));
            return null;
        }).then();
    }

    private Mono<String> saveFilePart(
            String key,
            FilePart filePart,
            String contentType) {
        return saveFilePart(
                key,
                filePart,
                contentType,
                Long.MAX_VALUE,
                "Uploaded file is too large");
    }

    private Mono<String> saveFilePart(
            String key,
            FilePart filePart,
            String contentType,
            long maximumBytes,
            String maximumBytesMessage) {
        requireSafeKey(key);
        return Mono.usingWhen(
                blocking(() -> Files.createTempFile(
                        "mutex-r2-upload-",
                        ".tmp")),
                temporaryFile -> filePart.transferTo(temporaryFile)
                        .then(blocking(() -> {
                            if (Files.size(temporaryFile) > maximumBytes) {
                                throw ApiException.badRequest(
                                        maximumBytesMessage);
                            }
                            putFileContent(
                                    key,
                                    RequestBody.fromFile(temporaryFile),
                                    contentType);
                            return key;
                        })),
                this::deleteTemporaryFile,
                (temporaryFile, ignored) ->
                        deleteTemporaryFile(temporaryFile),
                this::deleteTemporaryFile);
    }

    private static boolean isIgnoredProjectDirectory(String segment) {
        return segment.equals(".git")
                || segment.equals(".idea")
                || segment.equals(".next")
                || segment.equals(".nuxt")
                || segment.equals(".pytest_cache")
                || segment.equals(".mypy_cache")
                || segment.equals(".ruff_cache")
                || segment.equals(".venv")
                || segment.equals(".vscode")
                || segment.equals("__macosx")
                || segment.equals("__pycache__")
                || segment.equals("build")
                || segment.equals("coverage")
                || segment.equals("dist")
                || segment.equals("env")
                || segment.equals("node_modules")
                || segment.equals("target")
                || segment.equals("venv");
    }

    private Mono<Void> mutateZip(
            String key,
            String filePath,
            String content,
            boolean delete) {
        return blocking(() -> {
            Path source = Files.createTempFile(
                    "mutex-r2-source-",
                    ".zip");
            Path replacement = Files.createTempFile(
                    "mutex-r2-replacement-",
                    ".zip");
            try {
                try (InputStream input = getFileStream(key)) {
                    Files.copy(
                            input,
                            source,
                            java.nio.file.StandardCopyOption
                                    .REPLACE_EXISTING);
                }
                rewriteZip(
                        source,
                        replacement,
                        filePath,
                        content,
                        delete);
                putFileContent(
                        key,
                        RequestBody.fromFile(replacement),
                        "application/zip");
                return null;
            } catch (RuntimeException error) {
                throw mapStorageError("update", error);
            } finally {
                Files.deleteIfExists(source);
                Files.deleteIfExists(replacement);
            }
        }).then();
    }

    private void rewriteZip(
            Path source,
            Path replacement,
            String filePath,
            String content,
            boolean delete) throws IOException {
        boolean replaced = false;
        try (ZipInputStream input =
                     new ZipInputStream(Files.newInputStream(source));
             ZipOutputStream output =
                     new ZipOutputStream(Files.newOutputStream(replacement))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                boolean exactMatch = entry.getName().equals(filePath);
                boolean childOfDeletedPath = delete
                        && entry.getName().startsWith(filePath + "/");
                if (delete && (exactMatch || childOfDeletedPath)) {
                    input.closeEntry();
                    continue;
                }
                ZipEntry replacementEntry = new ZipEntry(entry.getName());
                replacementEntry.setTime(entry.getTime());
                output.putNextEntry(replacementEntry);
                if (exactMatch) {
                    output.write(content.getBytes(StandardCharsets.UTF_8));
                    replaced = true;
                } else {
                    input.transferTo(output);
                }
                output.closeEntry();
                input.closeEntry();
            }
            if (!delete && !replaced) {
                output.putNextEntry(new ZipEntry(filePath));
                output.write(content.getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
    }

    private long completeRecordingBlocking(String storageKey)
            throws IOException {
        List<S3Object> parts = recordingPartsBlocking(storageKey);
        if (parts.isEmpty()) {
            try {
                return r2Client.headObject(HeadObjectRequest.builder()
                                .bucket(bucket)
                                .key(storageKey)
                                .build())
                        .contentLength();
            } catch (RuntimeException error) {
                throw mapStorageError("complete recording", error);
            }
        }

        Path assembled = Files.createTempFile(
                "mutex-recording-",
                ".webm");
        try (OutputStream output = new BufferedOutputStream(
                Files.newOutputStream(assembled))) {
            for (S3Object part : parts) {
                try (InputStream input =
                             getFileStream(part.key())) {
                    input.transferTo(output);
                }
            }
        }

        try {
            putFileContent(
                    storageKey,
                    RequestBody.fromFile(assembled),
                    "video/webm");
            long size = Files.size(assembled);
            deleteKeys(parts.stream().map(S3Object::key).toList());
            return size;
        } finally {
            Files.deleteIfExists(assembled);
        }
    }

    private Mono<List<S3Object>> recordingParts(String storageKey) {
        return blocking(() -> recordingPartsBlocking(storageKey));
    }

    private List<S3Object> recordingPartsBlocking(String storageKey) {
        String prefix = recordingPartsPrefix(storageKey);
        List<S3Object> parts = new ArrayList<>();
        r2Client.listObjectsV2Paginator(request -> request
                        .bucket(bucket)
                        .prefix(prefix))
                .stream()
                .flatMap(response -> response.contents().stream())
                .sorted(Comparator.comparing(S3Object::key))
                .forEach(parts::add);
        return parts;
    }

    private Mono<Void> deleteRecordingArtifacts(String storageKey) {
        return blocking(() -> {
            List<String> keys = recordingPartsBlocking(storageKey)
                    .stream()
                    .map(S3Object::key)
                    .collect(java.util.stream.Collectors.toCollection(
                            ArrayList::new));
            keys.add(storageKey);
            deleteKeys(keys);
            return null;
        }).then();
    }

    private void deleteKeys(List<String> keys) {
        for (int start = 0; start < keys.size();
             start += DELETE_BATCH_SIZE) {
            int end = Math.min(start + DELETE_BATCH_SIZE, keys.size());
            List<ObjectIdentifier> objects = keys
                    .subList(start, end)
                    .stream()
                    .map(key -> ObjectIdentifier.builder()
                            .key(key)
                            .build())
                    .toList();
            if (objects.isEmpty()) {
                continue;
            }
            r2Client.deleteObjects(DeleteObjectsRequest.builder()
                    .bucket(bucket)
                    .delete(Delete.builder()
                            .objects(objects)
                            .quiet(true)
                            .build())
                    .build());
        }
    }

    private void putFileContent(
            String key,
            RequestBody body,
            String contentType) {
        try {
            r2Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(bucket)
                            .key(key)
                            .contentType(contentType)
                            .build(),
                    body);
        } catch (RuntimeException error) {
            throw mapStorageError("write", error);
        }
    }

    private <T> Mono<T> blocking(Callable<T> task) {
        return Mono.fromCallable(task)
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorMap(
                        error -> !(error instanceof ApiException),
                        error -> mapStorageError(
                                "operation",
                                error));
    }

    private Mono<Void> deleteTemporaryFile(Path path) {
        return blocking(() -> {
            Files.deleteIfExists(path);
            return null;
        }).then();
    }

    private RuntimeException mapStorageError(
            String operation,
            Throwable error) {
        if (error instanceof ApiException apiException) {
            return apiException;
        }
        if (error instanceof NoSuchKeyException
                || error instanceof S3Exception s3Exception
                && s3Exception.statusCode() == 404) {
            return ApiException.notFound(
                    "The requested stored object was not found");
        }
        log.error(
                "Cloudflare R2 {} failed for bucket {}: {}",
                operation,
                bucket,
                error.getClass().getSimpleName());
        return ApiException.badGateway(
                "Object storage is temporarily unavailable");
    }

    private void requireRecordingKey(String key) {
        requireSafeKey(key);
        if (!key.startsWith(RECORDINGS_PREFIX)) {
            throw ApiException.badRequest(
                    "Invalid recording storage key");
        }
    }

    private void requireSafeKey(String key) {
        if (key == null
                || key.isBlank()
                || key.startsWith("/")
                || key.indexOf('\0') >= 0
                || key.contains("\\")) {
            throw ApiException.badRequest("Invalid storage key");
        }
        for (String segment : key.split("/")) {
            if (segment.isBlank()
                    || ".".equals(segment)
                    || "..".equals(segment)) {
                throw ApiException.badRequest("Invalid storage key");
            }
        }
    }

    private static String recordingPartsPrefix(String storageKey) {
        return storageKey + ".parts/";
    }

    private static String recordingPartKey(
            String storageKey,
            int partIndex) {
        return recordingPartsPrefix(storageKey)
                + String.format("%010d.part", partIndex);
    }

    private static String safeIdentifier(String value) {
        if (value == null || value.isBlank()) {
            throw ApiException.badRequest(
                    "Storage object identifier is required");
        }
        return value.trim()
                .toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9_-]", "-");
    }

    private static String safeLogoExtension(String extension) {
        if (extension == null || extension.isBlank()) {
            throw ApiException.badRequest(
                    "Company logo must use a supported image file type");
        }
        String normalized = extension.toLowerCase(
                java.util.Locale.ROOT);
        if (!normalized.matches("\\.(png|jpe?g|gif|webp|svg)")) {
            throw ApiException.badRequest(
                    "Unsupported logo file type");
        }
        return normalized;
    }

    private static String logoContentType(String extension) {
        return switch (extension) {
            case ".png" -> MediaType.IMAGE_PNG_VALUE;
            case ".jpg", ".jpeg" -> MediaType.IMAGE_JPEG_VALUE;
            case ".gif" -> MediaType.IMAGE_GIF_VALUE;
            case ".webp" -> "image/webp";
            case ".svg" -> "image/svg+xml";
            default -> throw ApiException.badRequest(
                    "Unsupported logo file type");
        };
    }

    public record StoredObject(
            InputStream stream,
            long contentLength,
            String contentType,
            String contentRange,
            String eTag) {
    }
}
