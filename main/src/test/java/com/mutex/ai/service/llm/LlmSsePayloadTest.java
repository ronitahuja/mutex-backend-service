package com.mutex.ai.service.llm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LlmSsePayloadTest {

    @Test
    void extractsOriginalSseDataFrame() {
        assertEquals(
                "{\"choices\":[]}",
                LlmSsePayload.extract("data: {\"choices\":[]}\n\n"));
    }

    @Test
    void acceptsDataAlreadyDecodedByWebClient() {
        assertEquals(
                "{\"choices\":[]}",
                LlmSsePayload.extract("{\"choices\":[]}"));
    }

    @Test
    void joinsMultilineSseDataAndIgnoresMetadata() {
        assertEquals(
                "{\"first\":true,\n\"second\":true}",
                LlmSsePayload.extract("""
                        event: message
                        data: {"first":true,
                        data: "second":true}

                        """));
    }

    @Test
    void ignoresCompletionAndMetadataOnlyFrames() {
        assertNull(LlmSsePayload.extract("data: [DONE]\n\n"));
        assertNull(LlmSsePayload.extract(": keep-alive\n\n"));
        assertNull(LlmSsePayload.extract("event: ping\n\n"));
    }
}
