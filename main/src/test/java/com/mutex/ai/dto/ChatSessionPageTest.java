package com.mutex.ai.dto;

import com.mutex.ai.model.ChatMessage;
import com.mutex.ai.model.ChatSession;
import com.mutex.common.pagination.PageSpec;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatSessionPageTest {

    @Test
    void pageZeroContainsNewestMessagesInDisplayOrder() {
        ChatSessionPage page = ChatSessionPage.from(
                sessionWithMessages(7),
                messagePage(0, 3));

        assertEquals(
                List.of("message-4", "message-5", "message-6"),
                page.messages().items().stream()
                        .map(ChatMessage::getContent)
                        .toList());
        assertEquals(7, page.messages().totalElements());
        assertEquals(3, page.messages().totalPages());
        assertTrue(page.messages().first());
    }

    @Test
    void laterPagesMoveBackwardWithoutReversingConversationOrder() {
        ChatSessionPage page = ChatSessionPage.from(
                sessionWithMessages(7),
                messagePage(2, 3));

        assertEquals(
                List.of("message-0"),
                page.messages().items().stream()
                        .map(ChatMessage::getContent)
                        .toList());
        assertTrue(page.messages().last());
    }

    private static ChatSession sessionWithMessages(int count) {
        LocalDateTime startedAt = LocalDateTime.of(
                2026,
                7,
                28,
                12,
                0);
        return ChatSession.builder()
                .id("chat-1")
                .messages(IntStream.range(0, count)
                        .mapToObj(index -> ChatMessage.builder()
                                .role(index % 2 == 0 ? "user" : "assistant")
                                .content("message-" + index)
                                .timestamp(startedAt.plusSeconds(index))
                                .build())
                        .toList())
                .build();
    }

    private static PageSpec messagePage(int page, int size) {
        return PageSpec.of(
                page,
                size,
                "",
                "timestamp",
                "desc",
                Map.of("timestamp", "timestamp"),
                "timestamp",
                Sort.Direction.DESC);
    }
}
