package com.mutex.project.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProjectFile {
    private String path;       // relative path like "src/App.jsx"
    private String content;
    private String language;   // for syntax highlighting
    private boolean isDirectory;
    private long sizeBytes;
}
