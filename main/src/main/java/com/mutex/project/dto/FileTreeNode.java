package com.mutex.project.dto;

import java.util.List;

public record FileTreeNode(
        String path,
        String name,
        boolean isDirectory,
        String language,
        long sizeBytes,
        List<FileTreeNode> children
) {
}
