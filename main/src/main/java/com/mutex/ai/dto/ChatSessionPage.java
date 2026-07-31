package com.mutex.ai.dto;

import com.mutex.ai.model.ChatMessage;
import com.mutex.ai.model.ChatSession;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.pagination.PageSpec;

import java.time.LocalDateTime;
import java.util.List;

/**
 * One AI chat thread with a newest-first page of persisted messages.
 *
 * <p>The selected page is returned in chronological display order. Page zero
 * contains the newest messages; increasing the page loads older messages.</p>
 */
public record ChatSessionPage(
        String id,
        String title,
        String llmOptionId,
        PageResponse<ChatMessage> messages,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static ChatSessionPage from(
            ChatSession session,
            PageSpec pageSpec) {
        List<ChatMessage> allMessages = session.getMessages() == null
                ? List.of()
                : session.getMessages();
        int total = allMessages.size();
        long consumed = (long) pageSpec.page() * pageSpec.size();
        int endExclusive = consumed >= total
                ? 0
                : total - Math.toIntExact(consumed);
        int startInclusive = Math.max(
                0,
                endExclusive - pageSpec.size());
        List<ChatMessage> items = endExclusive == 0
                ? List.of()
                : List.copyOf(allMessages.subList(
                        startInclusive,
                        endExclusive));
        return new ChatSessionPage(
                session.getId(),
                session.getTitle(),
                session.getLlmOptionId(),
                PageResponse.of(
                        items,
                        pageSpec.page(),
                        pageSpec.size(),
                        total),
                session.getCreatedAt(),
                session.getUpdatedAt());
    }
}
