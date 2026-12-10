package com.hnscrcpy.agent;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 标准 OpenAI 兼容多模态与 Function Calling 客户端（基于 JDK 17 内置 HttpClient，零第三方依赖）。
 * 兼容智谱 BigModel / 火山方舟 / 阿里云百炼 / DeepSeek / Kimi / MiniMax / 硅基流动 / OpenCode Zen /
 * OpenRouter / Gemini / Ollama / LM Studio 及任意第三方中转站。
 */
public final class OpenAiCompatClient {

    public record ToolCall(String id, String name, Map<String, Object> arguments) {
    }

    public record TokenUsage(int promptTokens, int completionTokens, int totalTokens,
                             int cachedTokens, int reasoningTokens, boolean estimated) {
        public static TokenUsage zero() {
            return new TokenUsage(0, 0, 0, 0, 0, false);
        }
    }

    public record ChatReply(boolean ok, String content, String reasoning, List<ToolCall> toolCalls,
                            TokenUsage usage, long latencyMs, String error) {
        public boolean hasToolCalls() {
            return toolCalls != null && !toolCalls.isEmpty();
        }

        public boolean hasReasoning() {
            return reasoning != null && !reasoning.isBlank();
        }
    }

    public record PingResult(boolean ok, long latencyMs, String message) {
    }

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    /** 智能拼接端点：兼容已含 /chat/completions、带 /v1 /v2 /v3 /v4 或裸域名的 Base URL。 */
    public static String resolveEndpoint(String baseUrl, String suffix) {
        if (baseUrl == null) return "";
        String b = baseUrl.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        if (b.endsWith("/chat/completions") && "/chat/completions".equals(suffix)) {
            return b;
        }
        if (b.endsWith("/chat/completions") && "/models".equals(suffix)) {
            return b.substring(0, b.length() - "/chat/completions".length()) + "/models";
        }
        return b + suffix;
    }

    public ChatReply chatCompletion(AgentConfigStore.LlmProfile profile,
                                    List<Map<String, Object>> messages,
                                    List<Map<String, Object>> tools) {
        if (profile == null || profile.baseUrl().isBlank() || profile.model().isBlank()) {
            return new ChatReply(false, "", "", List.of(), TokenUsage.zero(), 0, "请先配置有效的 Base URL 和模型名称");
        }
        String url = resolveEndpoint(profile.baseUrl(), "/chat/completions");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", profile.model().trim());
        body.put("messages", messages);
        body.put("temperature", 0.2);
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }
        String reqJson = MiniJson.stringify(body);
        long t0 = System.currentTimeMillis();
        try {
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(90))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(reqJson));
            if (profile.apiKey() != null && !profile.apiKey().isBlank()) {
                req.header("Authorization", "Bearer " + profile.apiKey().trim());
            }
            HttpResponse<String> resp = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
            long ms = System.currentTimeMillis() - t0;
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                return new ChatReply(false, "", "", List.of(), TokenUsage.zero(), ms,
                        "HTTP " + resp.statusCode() + ": " + compactErr(resp.body()));
            }
            return parseChatResponse(resp.body(), reqJson, ms);
        } catch (Exception e) {
            return new ChatReply(false, "", "", List.of(), TokenUsage.zero(), System.currentTimeMillis() - t0,
                    "请求异常: " + e.getMessage());
        }
    }

    static ChatReply parseChatResponse(String json) {
        return parseChatResponse(json, "", 0);
    }

    static ChatReply parseChatResponse(String json, String requestJsonHint, long latencyMs) {
        Map<String, Object> root = MiniJson.parseObject(json);
        if (root.containsKey("error")) {
            return new ChatReply(false, "", "", List.of(), TokenUsage.zero(), latencyMs,
                    "接口报错: " + MiniJson.stringify(root.get("error")));
        }
        List<Object> choices = MiniJson.asArr(root.get("choices"));
        if (choices.isEmpty()) {
            return new ChatReply(false, "", "", List.of(), TokenUsage.zero(), latencyMs,
                    "响应中无 choices: " + compactErr(json));
        }
        Map<String, Object> msg = MiniJson.asObj(MiniJson.asObj(choices.get(0)).get("message"));
        String content = MiniJson.str(msg, "content", "");
        String reasoning = MiniJson.str(msg, "reasoning_content", MiniJson.str(msg, "reasoning", ""));
        if (content.contains("<think>") && content.contains("</think>")) {
            int s = content.indexOf("<think>");
            int e = content.indexOf("</think>", s);
            if (e > s) {
                String inner = content.substring(s + 7, e).trim();
                reasoning = reasoning.isBlank() ? inner : (reasoning + "\n" + inner);
                content = (content.substring(0, s) + content.substring(e + 8)).trim();
            }
        }
        List<ToolCall> calls = new ArrayList<>();
        for (Object tcObj : MiniJson.asArr(msg.get("tool_calls"))) {
            Map<String, Object> tc = MiniJson.asObj(tcObj);
            String id = MiniJson.str(tc, "id", "call_" + calls.size());
            Map<String, Object> fn = MiniJson.asObj(tc.get("function"));
            String name = MiniJson.str(fn, "name", "");
            Object rawArgs = fn.get("arguments");
            Map<String, Object> parsedArgs = rawArgs instanceof Map<?, ?>
                    ? MiniJson.asObj(rawArgs)
                    : MiniJson.parseObject(rawArgs == null ? "{}" : rawArgs.toString());
            if (!name.isBlank()) {
                calls.add(new ToolCall(id, name, parsedArgs));
            }
        }
        TokenUsage usage = parseOrEstimateUsage(root, requestJsonHint, content, reasoning, calls);
        return new ChatReply(true, content, reasoning.trim(), calls, usage, latencyMs, null);
    }

    private static TokenUsage parseOrEstimateUsage(Map<String, Object> root, String reqHint,
                                                   String content, String reasoning, List<ToolCall> calls) {
        Map<String, Object> u = MiniJson.asObj(root.get("usage"));
        int prompt = MiniJson.intVal(u, "prompt_tokens", MiniJson.intVal(u, "input_tokens", 0));
        int comp = MiniJson.intVal(u, "completion_tokens", MiniJson.intVal(u, "output_tokens", 0));
        int total = MiniJson.intVal(u, "total_tokens", prompt + comp);
        int cached = MiniJson.intVal(MiniJson.asObj(u.get("prompt_tokens_details")), "cached_tokens", 0);
        int reasonTok = MiniJson.intVal(MiniJson.asObj(u.get("completion_tokens_details")), "reasoning_tokens", 0);
        if (prompt > 0 || comp > 0 || total > 0) {
            if (total <= 0) total = prompt + comp;
            return new TokenUsage(prompt, comp, total, cached, reasonTok, false);
        }
        // 兜底字符估算（仅在第三方中转站完全省略 usage 时启用）
        int estPrompt = estimateTextTokens(reqHint);
        if (reqHint != null && reqHint.contains("data:image/")) estPrompt += 765;
        StringBuilder outSb = new StringBuilder();
        if (content != null) outSb.append(content);
        if (reasoning != null) outSb.append(reasoning);
        for (ToolCall tc : calls) outSb.append(tc.name()).append(MiniJson.stringify(tc.arguments()));
        int estComp = Math.max(1, estimateTextTokens(outSb.toString()));
        int estReason = reasoning == null || reasoning.isBlank() ? 0 : estimateTextTokens(reasoning);
        return new TokenUsage(estPrompt, estComp, estPrompt + estComp, 0, estReason, true);
    }

    private static int estimateTextTokens(String s) {
        if (s == null || s.isEmpty()) return 0;
        // 忽略 base64 图片体避免虚高
        String cleaned = s.replaceAll("data:image/[^\"\\s]+", "");
        int cjk = 0, ascii = 0;
        for (int i = 0; i < cleaned.length(); i++) {
            char c = cleaned.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) cjk++;
            else ascii++;
        }
        return (int) Math.ceil(cjk * 1.5 + ascii / 4.0);
    }

    public PingResult testConnection(AgentConfigStore.LlmProfile profile) {
        long t0 = System.currentTimeMillis();
        List<Map<String, Object>> msgs = List.of(Map.of("role", "user", "content", "回复 OK 两个字母即可"));
        ChatReply r = chatCompletion(profile, msgs, null);
        long ms = System.currentTimeMillis() - t0;
        if (r.ok()) {
            return new PingResult(true, ms, "✅ 连通成功（" + ms + " ms）· 回复：" + r.content().trim());
        }
        return new PingResult(false, ms, "❌ 连接失败（" + ms + " ms）· " + r.error());
    }

    public List<String> fetchModels(AgentConfigStore.LlmProfile profile) {
        if (profile == null || profile.baseUrl().isBlank()) return List.of();
        String url = resolveEndpoint(profile.baseUrl(), "/models");
        try {
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/json")
                    .GET();
            if (profile.apiKey() != null && !profile.apiKey().isBlank()) {
                req.header("Authorization", "Bearer " + profile.apiKey().trim());
            }
            HttpResponse<String> resp = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) return List.of();
            Map<String, Object> root = MiniJson.parseObject(resp.body());
            List<String> ids = new ArrayList<>();
            for (Object item : MiniJson.asArr(root.get("data"))) {
                String id = MiniJson.str(MiniJson.asObj(item), "id", "");
                if (!id.isBlank()) ids.add(id);
            }
            ids.sort(String.CASE_INSENSITIVE_ORDER);
            return ids;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String compactErr(String body) {
        if (body == null) return "";
        String t = body.replaceAll("\\s+", " ").trim();
        return t.length() > 260 ? t.substring(0, 260) + "…" : t;
    }
}
