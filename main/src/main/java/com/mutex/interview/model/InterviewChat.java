package com.mutex.interview.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "interview_chats")
public class InterviewChat {
    @Builder.Default
    private int active = 1;

    @Id
    private String id;

    private String projectId; // Recruiter's project ID
    private String candidateEmail;

    private Sender sender;
    private String message;
    private Instant timestamp;

    public enum Sender {
        RECRUITER,
        CANDIDATE
    }
}
