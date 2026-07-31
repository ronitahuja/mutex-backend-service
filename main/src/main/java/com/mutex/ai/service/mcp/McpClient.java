package com.mutex.ai.service.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;

import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
public class McpClient implements AutoCloseable {

    private final ObjectMapper objectMapper;
    private final String command;
    private final List<String> args;
    private final Map<String, String> env;

    private Process process;
    private BufferedReader in;
    private BufferedWriter out;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicInteger messageId = new AtomicInteger(1);
    private final Map<Integer, MonoSinkWithTimeout> pendingRequests = new ConcurrentHashMap<>();

    private static class MonoSinkWithTimeout {
        public final reactor.core.publisher.MonoSink<Map<String, Object>> sink;
        public MonoSinkWithTimeout(reactor.core.publisher.MonoSink<Map<String, Object>> sink) {
            this.sink = sink;
        }
    }

    public McpClient(ObjectMapper objectMapper, String command, List<String> args, Map<String, String> env) {
        this.objectMapper = objectMapper;
        this.command = command;
        this.args = args != null ? args : new ArrayList<>();
        this.env = env != null ? env : new HashMap<>();
    }

    public Mono<Void> initialize() {
        return Mono.fromCallable(() -> {
            List<String> commandLine = new ArrayList<>();
            commandLine.add(command);
            commandLine.addAll(args);

            ProcessBuilder pb = new ProcessBuilder(commandLine);
            if (env != null && !env.isEmpty()) {
                pb.environment().putAll(env);
            }
            pb.redirectError(ProcessBuilder.Redirect.INHERIT); // print stderr to console
            
            this.process = pb.start();
            this.in = new BufferedReader(new InputStreamReader(process.getInputStream(), java.nio.charset.StandardCharsets.UTF_8));
            this.out = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), java.nio.charset.StandardCharsets.UTF_8));

            // Start reader thread
            Thread readerThread = new Thread(this::readLoop);
            readerThread.setDaemon(true);
            readerThread.start();
            return null;
        }).then(sendInitializeRequest());
    }

    private void readLoop() {
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                try {
                    Map<String, Object> response = objectMapper.readValue(line, new TypeReference<>() {});
                    if (response.containsKey("id")) {
                        Object idObj = response.get("id");
                        if (idObj instanceof Integer || idObj instanceof String) {
                            int id = idObj instanceof Integer ? (Integer) idObj : Integer.parseInt((String) idObj);
                            MonoSinkWithTimeout pending = pendingRequests.remove(id);
                            if (pending != null) {
                                pending.sink.success(response);
                            }
                        }
                    }
                } catch (Exception e) {
                    log.warn("Failed to parse MCP response: {}", line, e);
                }
            }
        } catch (IOException e) {
            if (!closed.get()) {
                log.error("MCP reader thread stopped unexpectedly", e);
            }
        }
    }

    private Mono<Map<String, Object>> sendRequest(String method, Map<String, Object> params) {
        return Mono.<Map<String, Object>>create(sink -> {
            int id = messageId.getAndIncrement();
            pendingRequests.put(id, new MonoSinkWithTimeout(sink));
            
            Map<String, Object> request = new HashMap<>();
            request.put("jsonrpc", "2.0");
            request.put("id", id);
            request.put("method", method);
            if (params != null) request.put("params", params);

            try {
                String json = objectMapper.writeValueAsString(request);
                out.write(json + "\n");
                out.flush();
            } catch (IOException e) {
                pendingRequests.remove(id);
                sink.error(e);
            }
        }).timeout(java.time.Duration.ofSeconds(30));
    }

    private Mono<Void> sendNotification(
            String method,
            Map<String, Object> params) {
        return Mono.fromRunnable(() -> {
            Map<String, Object> notification = new HashMap<>();
            notification.put("jsonrpc", "2.0");
            notification.put("method", method);
            if (params != null) {
                notification.put("params", params);
            }
            try {
                out.write(objectMapper.writeValueAsString(notification) + "\n");
                out.flush();
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        });
    }

    private Mono<Void> sendInitializeRequest() {
        Map<String, Object> params = new HashMap<>();
        params.put("protocolVersion", "2024-11-05");
        params.put("capabilities", new HashMap<>());
        params.put("clientInfo", Map.of("name", "mutex-backend", "version", "1.0.0"));

        return sendRequest("initialize", params)
                .then(sendNotification("notifications/initialized", null));
    }

    public Mono<List<Map<String, Object>>> listTools() {
        return sendRequest("tools/list", new HashMap<>())
                .map(response -> {
                    if (response.containsKey("result")) {
                        Map<String, Object> result = (Map<String, Object>) response.get("result");
                        if (result.containsKey("tools")) {
                            return (List<Map<String, Object>>) result.get("tools");
                        }
                    }
                    return new ArrayList<>();
                });
    }

    public Mono<Map<String, Object>> callTool(String name, Map<String, Object> arguments) {
        Map<String, Object> params = new HashMap<>();
        params.put("name", name);
        params.put("arguments", arguments != null ? arguments : new HashMap<>());

        return sendRequest("tools/call", params)
                .map(response -> {
                    if (response.containsKey("result")) {
                        return (Map<String, Object>) response.get("result");
                    }
                    if (response.containsKey("error")) {
                        throw new RuntimeException("MCP Tool Error: " + response.get("error"));
                    }
                    return new HashMap<>();
                });
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        if (process != null && process.isAlive()) {
            process.destroy();
        }
    }
}
