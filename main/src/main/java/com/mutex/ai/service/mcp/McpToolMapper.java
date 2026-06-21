package com.mutex.ai.service.mcp;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class McpToolMapper {

    /**
     * Converts a list of MCP tools to OpenAI tool format.
     */
    public static List<Map<String, Object>> toOpenAiTools(List<Map<String, Object>> mcpTools) {
        List<Map<String, Object>> openAiTools = new ArrayList<>();
        if (mcpTools == null) return openAiTools;

        for (Map<String, Object> tool : mcpTools) {
            Map<String, Object> function = new HashMap<>();
            function.put("name", tool.get("name"));
            function.put("description", tool.get("description"));
            function.put("parameters", tool.get("inputSchema"));

            Map<String, Object> openAiTool = new HashMap<>();
            openAiTool.put("type", "function");
            openAiTool.put("function", function);

            openAiTools.add(openAiTool);
        }
        return openAiTools;
    }

    /**
     * Converts a list of MCP tools to Claude tool format.
     */
    public static List<Map<String, Object>> toClaudeTools(List<Map<String, Object>> mcpTools) {
        List<Map<String, Object>> claudeTools = new ArrayList<>();
        if (mcpTools == null) return claudeTools;

        for (Map<String, Object> tool : mcpTools) {
            Map<String, Object> claudeTool = new HashMap<>();
            claudeTool.put("name", tool.get("name"));
            claudeTool.put("description", tool.get("description"));
            claudeTool.put("input_schema", tool.get("inputSchema"));

            claudeTools.add(claudeTool);
        }
        return claudeTools;
    }

    /**
     * Converts a list of MCP tools to Gemini tool format.
     */
    public static List<Map<String, Object>> toGeminiTools(List<Map<String, Object>> mcpTools) {
        List<Map<String, Object>> functionDeclarations = new ArrayList<>();
        if (mcpTools == null) return new ArrayList<>();

        for (Map<String, Object> tool : mcpTools) {
            Map<String, Object> function = new HashMap<>();
            function.put("name", tool.get("name"));
            function.put("description", tool.get("description"));
            function.put("parameters", tool.get("inputSchema"));
            functionDeclarations.add(function);
        }

        Map<String, Object> geminiTool = new HashMap<>();
        geminiTool.put("functionDeclarations", functionDeclarations);
        return List.of(geminiTool);
    }
}
