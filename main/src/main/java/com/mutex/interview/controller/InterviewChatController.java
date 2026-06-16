package com.mutex.interview.controller;

import com.mutex.interview.model.InterviewChat;
import com.mutex.interview.repository.InterviewChatRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;

@RestController
@RequestMapping("/api/interview/chat")
@RequiredArgsConstructor
public class InterviewChatController {

    private final InterviewChatRepository chatRepository;

    @GetMapping("/{projectId}/{candidateEmail}")
    public Flux<InterviewChat> getChatHistory(
            @PathVariable String projectId,
            @PathVariable String candidateEmail) {
        return chatRepository.findByProjectIdAndCandidateEmailOrderByTimestampAsc(projectId, candidateEmail);
    }

    @PostMapping
    public Mono<InterviewChat> saveMessage(@RequestBody InterviewChat chat) {
        if (chat.getTimestamp() == null) {
            chat.setTimestamp(Instant.now());
        }
        return chatRepository.save(chat);
    }
}
