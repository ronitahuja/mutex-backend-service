package com.mutex.storage;

import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.PageSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import reactor.test.StepVerifier;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.paginators.ListObjectsV2Iterable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.data.domain.Sort;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class R2StorageServiceTest {
    @Mock
    private S3Client r2Client;

    private R2StorageService storageService;

    @BeforeEach
    void setUp() {
        storageService = new R2StorageService(
                r2Client,
                "mutex-test-bucket");
    }

    @Test
    void generatedProjectArchiveIsWrittenToConfiguredBucket() {
        when(r2Client.putObject(
                any(PutObjectRequest.class),
                any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder()
                        .eTag("etag")
                        .build());

        StepVerifier.create(storageService.saveProjectZip(
                        "Project 42",
                        "zip".getBytes(StandardCharsets.UTF_8)))
                .expectNext("projects/project-42.zip")
                .verifyComplete();

        ArgumentCaptor<PutObjectRequest> request =
                ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(r2Client).putObject(
                request.capture(),
                any(RequestBody.class));
        assertEquals(
                "mutex-test-bucket",
                request.getValue().bucket());
        assertEquals(
                "projects/project-42.zip",
                request.getValue().key());
        assertEquals(
                "application/zip",
                request.getValue().contentType());
    }

    @Test
    void projectArchiveTreeIsPagedAndHidesEnvironmentFiles()
            throws Exception {
        byte[] archive = zipArchive(
                "src/App.java",
                ".env",
                ".mutex-runtime.Dockerfile",
                ".venv/lib/python3.11/site-packages/torch/__init__.py",
                "build/generated.js",
                "src/Service.java");
        when(r2Client.getObject(any(GetObjectRequest.class)))
                .thenAnswer(ignored -> new ResponseInputStream<>(
                        GetObjectResponse.builder()
                                .contentLength((long) archive.length)
                                .build(),
                        AbortableInputStream.create(
                                new ByteArrayInputStream(archive))));
        PageSpec firstFile = PageSpec.of(
                0,
                1,
                "",
                "path",
                "asc",
                Map.of("path", "path"),
                "path",
                Sort.Direction.ASC);

        StepVerifier.create(storageService.getZipFileTree(
                        "projects/project-1.zip",
                        firstFile))
                .assertNext(page -> {
                    assertEquals(
                            java.util.List.of("src/App.java"),
                            page.items());
                    assertEquals(2, page.totalElements());
                    assertEquals(2, page.totalPages());
                })
                .verifyComplete();
    }

    @Test
    void traversalKeyIsRejectedBeforeCallingR2() {
        ApiException error = assertThrows(
                ApiException.class,
                () -> storageService.openObject(
                        "../secret",
                        null));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
    }

    @Test
    void recordingFinalizationRejectsNonRecordingPrefix() {
        ApiException error = assertThrows(
                ApiException.class,
                () -> storageService.completeRecording(
                        "projects/project-1.zip"));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordingPartsAreAssembledIntoOneFinalR2Object()
            throws Exception {
        String finalKey =
                "recordings/project-1/session-1/screen.webm";
        String firstKey = finalKey + ".parts/0000000000.part";
        String secondKey = finalKey + ".parts/0000000001.part";
        ListObjectsV2Iterable pages =
                org.mockito.Mockito.mock(
                        ListObjectsV2Iterable.class);
        when(pages.stream()).thenReturn(Stream.of(
                ListObjectsV2Response.builder()
                        .contents(
                                S3Object.builder()
                                        .key(secondKey)
                                        .size(3L)
                                        .build(),
                                S3Object.builder()
                                        .key(firstKey)
                                        .size(3L)
                                        .build())
                        .build()));
        when(r2Client.listObjectsV2Paginator(
                any(Consumer.class)))
                .thenReturn(pages);
        when(r2Client.getObject(any(GetObjectRequest.class)))
                .thenAnswer(invocation -> {
                    GetObjectRequest request =
                            invocation.getArgument(0);
                    byte[] bytes = request.key().equals(firstKey)
                            ? "one".getBytes(StandardCharsets.UTF_8)
                            : "two".getBytes(StandardCharsets.UTF_8);
                    return new ResponseInputStream<>(
                            GetObjectResponse.builder()
                                    .contentLength((long) bytes.length)
                                    .build(),
                            AbortableInputStream.create(
                                    new ByteArrayInputStream(bytes)));
                });
        AtomicReference<byte[]> uploaded =
                new AtomicReference<>();
        when(r2Client.putObject(
                any(PutObjectRequest.class),
                any(RequestBody.class)))
                .thenAnswer(invocation -> {
                    RequestBody body = invocation.getArgument(1);
                    try (var input =
                                 body.contentStreamProvider()
                                         .newStream()) {
                        uploaded.set(input.readAllBytes());
                    }
                    return PutObjectResponse.builder().build();
                });
        when(r2Client.deleteObjects(
                any(DeleteObjectsRequest.class)))
                .thenReturn(DeleteObjectsResponse.builder().build());

        StepVerifier.create(storageService.completeRecording(finalKey))
                .expectNext(6L)
                .verifyComplete();

        assertEquals(
                "onetwo",
                new String(
                        uploaded.get(),
                        StandardCharsets.UTF_8));
        ArgumentCaptor<PutObjectRequest> finalUpload =
                ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(r2Client).putObject(
                finalUpload.capture(),
                any(RequestBody.class));
        assertEquals(finalKey, finalUpload.getValue().key());
        verify(r2Client).deleteObjects(
                any(DeleteObjectsRequest.class));
    }

    private static byte[] zipArchive(String... paths)
            throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (String path : paths) {
                zip.putNextEntry(new ZipEntry(path));
                zip.write(path.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
