package com.mutex.ai.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CodeChunk {
    private String filePath;
    private int chunkIndex;
    private String content;
    private String embeddingModel;
    private List<Double> embedding;
}
