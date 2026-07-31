package com.mutex.ai.service.llm;

import java.util.ArrayList;
import java.util.List;

/**
 * Normalizes an upstream LLM streaming frame.
 *
 * <p>Depending on the WebClient message reader, an SSE response can arrive
 * either as the original {@code data: ...} frame or as the already-decoded
 * event data. Provider adapters must support both forms.</p>
 */
final class LlmSsePayload {

    private LlmSsePayload() {
    }

    static String extract(String frame) {
        if (frame == null || frame.isBlank()) {
            return null;
        }

        String[] lines = frame.split("\\R", -1);
        List<String> dataLines = new ArrayList<>();
        boolean hasSseMetadata = false;

        for (String line : lines) {
            if (line.startsWith("data:")) {
                String data = line.substring(5);
                dataLines.add(data.startsWith(" ") ? data.substring(1) : data);
                continue;
            }
            if (line.startsWith("event:")
                    || line.startsWith("id:")
                    || line.startsWith("retry:")
                    || line.startsWith(":")) {
                hasSseMetadata = true;
            }
        }

        String payload;
        if (!dataLines.isEmpty()) {
            payload = String.join("\n", dataLines).trim();
        } else if (!hasSseMetadata) {
            payload = frame.trim();
        } else {
            return null;
        }

        return payload.isEmpty() || "[DONE]".equals(payload)
                ? null
                : payload;
    }
}
