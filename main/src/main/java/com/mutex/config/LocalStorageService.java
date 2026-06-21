package com.mutex.config;

import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
public class LocalStorageService {

    private final String STORAGE_DIR = "storage";
    private final String PROJECTS_DIR = "projects";

    public LocalStorageService() {
        File dir = new File(STORAGE_DIR + File.separator + PROJECTS_DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
    }

    public Mono<String> saveProjectZip(String id, FilePart filePart) {
        String key = PROJECTS_DIR + "/" + id + ".zip";
        Path path = Paths.get(STORAGE_DIR, PROJECTS_DIR, id + ".zip");
        return filePart.transferTo(path).thenReturn(key);
    }

    public Mono<String> saveSkillZip(String id, FilePart filePart) {
        String key = "skills/" + id + ".zip";
        Path dir = Paths.get(STORAGE_DIR, "skills");
        dir.toFile().mkdirs();
        Path path = Paths.get(STORAGE_DIR, "skills", id + ".zip");
        return filePart.transferTo(path).thenReturn(key);
    }

    public Mono<String> saveLogo(String id, FilePart filePart, String extension) {
        String key = "logos/" + id + extension;
        Path dir = Paths.get(STORAGE_DIR, "logos");
        dir.toFile().mkdirs();
        Path path = Paths.get(STORAGE_DIR, "logos", id + extension);
        return filePart.transferTo(path).thenReturn(key);
    }

    public InputStream getFileStream(String key) throws FileNotFoundException {
        Path path = Paths.get(STORAGE_DIR, key);
        return new FileInputStream(path.toFile());
    }

    public List<String> getZipFileTree(String key) {
        List<String> files = new ArrayList<>();
        try {
            Path path = Paths.get(STORAGE_DIR, key);
            try (ZipInputStream zipIn = new ZipInputStream(new FileInputStream(path.toFile()))) {
                ZipEntry entry = zipIn.getNextEntry();
                while (entry != null) {
                    if (!entry.isDirectory()) {
                        files.add(entry.getName());
                    }
                    zipIn.closeEntry();
                    entry = zipIn.getNextEntry();
                }
            }
        } catch (Exception e) {
            // Ignore if file doesn't exist
        }
        return files;
    }

    /**
     * Read the content of a single file inside the zip.
     * Returns null if not found or binary (non-text) content.
     */
    public String getZipFileContent(String key, String filePath) {
        try {
            Path path = Paths.get(STORAGE_DIR, key);
            try (ZipInputStream zipIn = new ZipInputStream(new FileInputStream(path.toFile()))) {
                ZipEntry entry = zipIn.getNextEntry();
                while (entry != null) {
                    if (!entry.isDirectory() && entry.getName().equals(filePath)) {
                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        byte[] buf = new byte[4096];
                        int read;
                        while ((read = zipIn.read(buf)) != -1) {
                            baos.write(buf, 0, read);
                        }
                        return baos.toString(StandardCharsets.UTF_8);
                    }
                    zipIn.closeEntry();
                    entry = zipIn.getNextEntry();
                }
            }
        } catch (Exception e) {
            // Ignore
        }
        return null;
    }

    /**
     * Save a recording chunk (.webm blob) to local storage.
     * Path: storage/recordings/{projectId}/{email}/{chunkId}.webm
     */
    public Mono<String> saveRecordingChunk(String projectId, String userEmail, String chunkId, FilePart filePart) {
        String safeEmail = userEmail.replace("@", "_at_").replace(".", "_");
        String key = "recordings/" + projectId + "/" + safeEmail + "/" + chunkId + ".webm";
        Path dir = Paths.get(STORAGE_DIR, "recordings", projectId, safeEmail);
        dir.toFile().mkdirs();
        Path filePath = Paths.get(STORAGE_DIR, "recordings", projectId, safeEmail, chunkId + ".webm");
        return org.springframework.core.io.buffer.DataBufferUtils.write(
                filePart.content(), 
                filePath, 
                java.nio.file.StandardOpenOption.CREATE, 
                java.nio.file.StandardOpenOption.APPEND
        ).thenReturn(key);
    }

    /**
     * Get the File object for a recording chunk by its recordingS3Key.
     */
    public java.io.File getRecordingFile(String recordingS3Key) {
        return Paths.get(STORAGE_DIR, recordingS3Key).toFile();
    }

    public Mono<Void> updateFileInZip(String key, String filePath, String content) {
        return Mono.fromCallable(() -> {
            Path path = Paths.get(STORAGE_DIR, key);
            File tempFile = File.createTempFile("tempZip", ".zip");
            boolean fileFoundAndReplaced = false;

            try (ZipInputStream zin = new ZipInputStream(new FileInputStream(path.toFile()));
                 java.util.zip.ZipOutputStream zout = new java.util.zip.ZipOutputStream(new FileOutputStream(tempFile))) {

                ZipEntry entry = zin.getNextEntry();
                while (entry != null) {
                    if (entry.getName().equals(filePath)) {
                        zout.putNextEntry(new ZipEntry(filePath));
                        zout.write(content.getBytes(StandardCharsets.UTF_8));
                        zout.closeEntry();
                        fileFoundAndReplaced = true;
                    } else {
                        zout.putNextEntry(new ZipEntry(entry.getName()));
                        byte[] buffer = new byte[4096];
                        int len;
                        while ((len = zin.read(buffer)) > 0) {
                            zout.write(buffer, 0, len);
                        }
                        zout.closeEntry();
                    }
                    zin.closeEntry();
                    entry = zin.getNextEntry();
                }

                if (!fileFoundAndReplaced) {
                    zout.putNextEntry(new ZipEntry(filePath));
                    zout.write(content.getBytes(StandardCharsets.UTF_8));
                    zout.closeEntry();
                }
            }

            java.nio.file.Files.move(tempFile.toPath(), path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return null;
        }).then();
    }

    public Mono<Void> deleteFileFromZip(String key, String filePath) {
        return Mono.fromCallable(() -> {
            Path path = Paths.get(STORAGE_DIR, key);
            File tempFile = File.createTempFile("tempZip", ".zip");

            try (ZipInputStream zin = new ZipInputStream(new FileInputStream(path.toFile()));
                 java.util.zip.ZipOutputStream zout = new java.util.zip.ZipOutputStream(new FileOutputStream(tempFile))) {

                ZipEntry entry = zin.getNextEntry();
                while (entry != null) {
                    if (!entry.getName().equals(filePath) && !entry.getName().startsWith(filePath + "/")) {
                        zout.putNextEntry(new ZipEntry(entry.getName()));
                        byte[] buffer = new byte[4096];
                        int len;
                        while ((len = zin.read(buffer)) > 0) {
                            zout.write(buffer, 0, len);
                        }
                        zout.closeEntry();
                    }
                    zin.closeEntry();
                    entry = zin.getNextEntry();
                }
            }

            java.nio.file.Files.move(tempFile.toPath(), path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return null;
        }).then();
    }
}
