package com.mutex.config;

import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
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

    public Mono<String> saveProjectZipFromMemory(String id, List<com.mutex.project.model.ProjectFile> files) {
        return Mono.fromCallable(() -> {
            String key = PROJECTS_DIR + "/" + id + ".zip";
            Path path = Paths.get(STORAGE_DIR, PROJECTS_DIR, id + ".zip");
            java.io.File parentDir = path.getParent().toFile();
            if (!parentDir.exists()) {
                parentDir.mkdirs();
            }
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(path.toFile()))) {
                for (com.mutex.project.model.ProjectFile file : files) {
                    if (file.isDirectory()) continue;
                    java.util.zip.ZipEntry zipEntry = new java.util.zip.ZipEntry(file.getPath());
                    zos.putNextEntry(zipEntry);
                    zos.write(file.getContent().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    zos.closeEntry();
                }
            }
            return key;
        }).subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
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
}
