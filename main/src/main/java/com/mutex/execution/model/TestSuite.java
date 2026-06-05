package com.mutex.execution.model;

import lombok.*;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TestSuite {
    private String version;
    private List<TestCase> tests;
}
