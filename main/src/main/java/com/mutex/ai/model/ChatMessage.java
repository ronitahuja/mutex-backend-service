package com.mutex.ai.model;

import lombok.*;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatMessage {
    private String role; // user or assistant
    private String content;
    @Builder.Default
    private LocalDateTime timestamp = LocalDateTime.now();
}
