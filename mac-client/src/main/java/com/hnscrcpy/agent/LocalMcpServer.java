package com.hnscrcpy.agent;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * UniLink 内置本地 MCP Server（Streamable HTTP JSON-RPC 2.0，仅监听 127.0.0.1）。
 * 供官方 Hermes Agent、Claude、Cursor、Antigravity 等外部 AI 客户端直接零安装接管当前手机。
 */
public final class LocalMcpServer {

    private static final Logger log = LoggerFactory.getLogger(LocalMcpServer.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final PhoneAgentToolkit toolkit;
    private final int port;
    private final String authToken;
    private final AtomicBoolean emergencyStopped = new AtomicBoolean(false);
    private volatile Consumer<String> auditListener;
    private volatile HttpServer server;

    public LocalMcpServer(PhoneAgentToolkit toolkit, int port, String authToken) {
        this.toolkit = toolkit;
        this.port = port;
        this.authToken = (authToken == null || authToken.isBlank()) ? generateToken() : authToken;
    }

    public static String generateToken() {
        byte[] b = new byte[18];
        new SecureRandom().nextBytes(b);
        return "ul_" + Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    public int port() { return port; }
    public String authToken() { return authToken; }
    public String endpointUrl() { return "http://127.0.0.1:" + port + "/mcp"; }
    public boolean isRunning() { return server != null; }

    public void setAuditListener(Consumer<String> listener) {
        this.auditListener = listener;
    }

    public void setEmergencyStopped(boolean stopped) {
        emergencyStopped.set(stopped);
        audit(stopped ? "⛔ 已触发全局急停，所有外部 MCP 手机操控已暂停" : "✅ 已解除急停，恢复外部 MCP 响应");
    }

    public boolean isEmergencyStopped() {
        return emergencyStopped.get();
    }

    public synchronized void start() throws IOException {
        if (server != null) return;
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        s.createContext("/health", ex -> sendJson(ex, 200, Map.of("status", "ok", "server", "unilink-mcp")));
        s.createContext("/mcp", this::handleMcp);
        s.setExecutor(Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "unilink-mcp-http");
            t.setDaemon(true);
            return t;
        }));
        s.start();
        this.server = s;
        audit("🟢 本地 MCP 网关已启动：" + endpointUrl());
        log.info("UniLink Local MCP Server listening on {}", endpointUrl());
    }

    public synchronized void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
            audit("⏹ 本地 MCP 网关已停止");
        }
    }

    private void handleMcp(HttpExchange ex) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
            ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");
            ex.sendResponseHeaders(204, -1);
            return;
        }
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth == null || !auth.equals("Bearer " + authToken)) {
            sendJson(ex, 401, Map.of("error", "Unauthorized: missing or invalid Bearer token"));
            return;
        }
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, Object> req = MiniJson.parseObject(body);
        Map<String, Object> resp = handleJsonRpc(req);
        if (resp == null) {
            ex.sendResponseHeaders(202, -1);
        } else {
            sendJson(ex, 200, resp);
        }
    }

    /** 纯方法 JSON-RPC 处理逻辑（便于单元测试直接调用）。 */
    public Map<String, Object> handleJsonRpc(Map<String, Object> req) {
        Object id = req.get("id");
        String method = MiniJson.str(req, "method", "");
        Map<String, Object> params = MiniJson.asObj(req.get("params"));

        if (method.startsWith("notifications/")) {
            return null;
        }
        return switch (method) {
            case "initialize" -> rpcOk(id, Map.of(
                    "protocolVersion", "2024-11-05",
                    "capabilities", Map.of("tools", Map.of()),
                    "serverInfo", Map.of("name", "unilink-phone-mcp", "version", "1.0.0")));
            case "ping" -> rpcOk(id, Map.of());
            case "tools/list" -> rpcOk(id, Map.of("tools", toolkit.mcpToolSchemas(true)));
            case "tools/call" -> handleToolCall(id, params);
            default -> rpcErr(id, -32601, "Method not found: " + method);
        };
    }

    private Map<String, Object> handleToolCall(Object id, Map<String, Object> params) {
        String name = MiniJson.str(params, "name", "");
        Map<String, Object> args = MiniJson.asObj(params.get("arguments"));
        if (emergencyStopped.get()) {
            return rpcOk(id, Map.of(
                    "isError", true,
                    "content", List.of(Map.of("type", "text", "text", "UniLink 已处于急停状态，拒绝执行 " + name))));
        }
        audit("MCP ▸ " + name + " " + MiniJson.stringify(args));
        PhoneAgentToolkit.ToolResult r = toolkit.executeTool(name, args);
        List<Map<String, Object>> content = new ArrayList<>();
        content.add(Map.of("type", "text", "text", r.text()));
        if (r.hasImage()) {
            content.add(Map.of("type", "image", "data", r.imageBase64Jpeg(), "mimeType", "image/jpeg"));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", content);
        result.put("isError", !r.ok());
        return rpcOk(id, result);
    }

    public String hermesYamlSnippet() {
        return """
                mcp_servers:
                  unilink-phone:
                    url: "%s"
                    headers:
                      Authorization: "Bearer %s"
                """.formatted(endpointUrl(), authToken);
    }

    public String standardMcpJsonSnippet() {
        return """
                {
                  "mcpServers": {
                    "unilink-phone": {
                      "type": "http",
                      "url": "%s",
                      "headers": {
                        "Authorization": "Bearer %s"
                      }
                    }
                  }
                }
                """.formatted(endpointUrl(), authToken);
    }

    private void audit(String msg) {
        Consumer<String> l = auditListener;
        if (l != null) {
            l.accept("[" + LocalTime.now().format(TIME_FMT) + "] " + msg);
        }
    }

    private static Map<String, Object> rpcOk(Object id, Object result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("result", result);
        return m;
    }

    private static Map<String, Object> rpcErr(Object id, int code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("error", Map.of("code", code, "message", message));
        return m;
    }

    private static void sendJson(HttpExchange ex, int status, Object obj) throws IOException {
        byte[] bytes = MiniJson.stringify(obj).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
