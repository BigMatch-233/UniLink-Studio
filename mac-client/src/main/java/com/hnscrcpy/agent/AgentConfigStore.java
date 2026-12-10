package com.hnscrcpy.agent;

import com.hnscrcpy.util.Platform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 助手配置中心：
 * - 内置 21 套国产官方 API、Coding Plan / OpenCode 订阅、海外与本地模型预设模板
 * - 支持多配置档案保存与一键切换、导入本机 ~/.config/opencode/opencode.json
 * - 持久化长期记忆（Memory）与定时自动化任务（Cron）至 ~/.hnscrcpy/ai_agent.json
 */
public final class AgentConfigStore {

    private static final Logger log = LoggerFactory.getLogger(AgentConfigStore.class);

    public record ProviderPreset(String category, String name, String baseUrl, String defaultModel,
                                 boolean visionDefault, String hint) {
        public String displayName() {
            return "[" + category + "] " + name;
        }
    }

    public record LlmProfile(String name, String baseUrl, String apiKey, String model, boolean visionEnabled) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("baseUrl", baseUrl);
            m.put("apiKey", apiKey);
            m.put("model", model);
            m.put("visionEnabled", visionEnabled);
            return m;
        }

        public static LlmProfile fromMap(Map<String, Object> m) {
            return new LlmProfile(
                    MiniJson.str(m, "name", "默认配置"),
                    MiniJson.str(m, "baseUrl", ""),
                    MiniJson.str(m, "apiKey", ""),
                    MiniJson.str(m, "model", ""),
                    MiniJson.boolVal(m, "visionEnabled", true));
        }
    }

    public record ScheduledTask(String id, String title, String prompt, String scheduleType,
                                String scheduleValue, boolean enabled) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("title", title);
            m.put("prompt", prompt);
            m.put("scheduleType", scheduleType); // "daily" (HH:mm) or "interval" (minutes)
            m.put("scheduleValue", scheduleValue);
            m.put("enabled", enabled);
            return m;
        }

        public static ScheduledTask fromMap(Map<String, Object> m) {
            return new ScheduledTask(
                    MiniJson.str(m, "id", String.valueOf(System.currentTimeMillis())),
                    MiniJson.str(m, "title", "定时任务"),
                    MiniJson.str(m, "prompt", ""),
                    MiniJson.str(m, "scheduleType", "daily"),
                    MiniJson.str(m, "scheduleValue", "08:30"),
                    MiniJson.boolVal(m, "enabled", true));
        }
    }

    public static final List<ProviderPreset> PRESETS = List.of(
            // ---- Coding Plan & OpenCode 订阅 ----
            new ProviderPreset("订阅", "OpenCode Zen",
                    "https://opencode.ai/zen/v1", "claude-sonnet-4-5", true,
                    "OpenCode 官方统一网关，填入 Zen API Key 即可使用"),
            new ProviderPreset("订阅", "智谱 GLM Coding Plan",
                    "https://open.bigmodel.cn/api/coding/paas/v4", "glm-4.6v", true,
                    "智谱 Coding Plan 专用端点，支持 GLM 系列编码与视觉模型"),
            new ProviderPreset("订阅", "火山引擎方舟 Coding Plan",
                    "https://ark.cn-beijing.volces.com/api/coding/v3", "doubao-seed-code", false,
                    "注意：必须填写 sk-sp- 开头的 Coding Plan 专用 Key（纯代码模型可走 UI 控件树模式控手机）"),
            new ProviderPreset("订阅", "阿里云百炼 Coding Plan",
                    "https://coding.dashscope.aliyuncs.com/v1", "qwen3-coder-plus", false,
                    "阿里云百炼 Coding Plan 专属端点，填写套餐专属 Key"),
            new ProviderPreset("订阅", "Kimi Coding 订阅",
                    "https://api.kimi.com/coding/v1", "kimi-for-coding", true,
                    "月之暗面 Kimi Coding 套餐专用入口"),
            new ProviderPreset("订阅", "MiniMax Coding 订阅",
                    "https://api.minimaxi.com/v1", "MiniMax-M2", false,
                    "MiniMax 编程套餐 OpenAI 兼容入口"),

            // ---- 国产大模型官方 API ----
            new ProviderPreset("国产官方", "智谱 BigModel (AutoGLM / GLM-4V)",
                    "https://open.bigmodel.cn/api/paas/v4", "glm-4.1v-thinking-flash", true,
                    "支持 AutoGLM / GLM-4V 系列，中文 App 视觉操控首选"),
            new ProviderPreset("国产官方", "阿里云百炼 DashScope (通义千问)",
                    "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-vl-max", true,
                    "支持 qwen-vl-max / qwen2.5-vl / qwen-max"),
            new ProviderPreset("国产官方", "火山引擎方舟 (豆包 Vision)",
                    "https://ark.cn-beijing.volces.com/api/v3", "doubao-1-5-vision-pro-32k-250115", true,
                    "可填官方模型名或自己的推理接入点 ep-xxxx"),
            new ProviderPreset("国产官方", "DeepSeek 官方",
                    "https://api.deepseek.com/v1", "deepseek-chat", false,
                    "纯文本强推理，自动走精简 UI 控件树模式操控手机"),
            new ProviderPreset("国产官方", "月之暗面 Kimi 官方",
                    "https://api.moonshot.cn/v1", "moonshot-v1-8k-vision-preview", true,
                    "支持 Kimi 视觉与长文本模型"),
            new ProviderPreset("国产官方", "MiniMax 官方",
                    "https://api.minimaxi.com/v1", "MiniMax-Text-01", true,
                    "MiniMax 官方 OpenAI 兼容接口"),
            new ProviderPreset("国产官方", "硅基流动 SiliconFlow",
                    "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-VL-72B-Instruct", true,
                    "聚合 Qwen-VL / DeepSeek / GLM 等开源推理模型"),
            new ProviderPreset("国产官方", "腾讯混元官方",
                    "https://api.hunyuan.cloud.tencent.com/v1", "hunyuan-vision", true,
                    "腾讯云混元 OpenAI 兼容接口"),
            new ProviderPreset("国产官方", "百度千帆官方",
                    "https://qianfan.baidubce.com/v2", "ernie-4.5-turbo-vl-32k", true,
                    "百度千帆 V2 Bearer API Key 格式"),

            // ---- 海外 / 本地 / 自定义 ----
            new ProviderPreset("海外聚合", "OpenRouter",
                    "https://openrouter.ai/api/v1", "google/gemini-2.5-flash", true,
                    "一站式聚合 Gemini / Claude / GPT / Qwen-VL"),
            new ProviderPreset("海外官方", "OpenAI 官方",
                    "https://api.openai.com/v1", "gpt-4o", true,
                    "标准 OpenAI 官方接口"),
            new ProviderPreset("海外官方", "Google Gemini (OpenAI 兼容)",
                    "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash", true,
                    "直接填 Google AI Studio API Key 即可"),
            new ProviderPreset("本地模型", "Ollama (本机)",
                    "http://127.0.0.1:11434/v1", "qwen2.5vl:7b", true,
                    "零费用本机运行，API Key 可留空"),
            new ProviderPreset("本地模型", "LM Studio (本机)",
                    "http://127.0.0.1:1234/v1", "local-model", true,
                    "本机 LM Studio Server，API Key 可留空"),
            new ProviderPreset("自定义", "任意第三方 OpenAI 中转站",
                    "https://", "", true,
                    "手动填写任意兼容 /chat/completions 的中转地址、Key 与模型名")
    );

    private final Path file;
    private final List<LlmProfile> profiles = new ArrayList<>();
    private String activeProfileName = "";
    private final List<String> memories = new ArrayList<>();
    private final List<ScheduledTask> tasks = new ArrayList<>();
    private boolean mcpAutoStart = false;
    private int mcpPort = 18765;
    private String mcpToken = LocalMcpServer.generateToken();
    private int maxSteps = 15;
    private boolean unlimitedSteps = false;
    private boolean confirmSensitive = true;
    private boolean allowShell = false;

    public AgentConfigStore() {
        this(Platform.userHomeDir().resolve("ai_agent.json"));
    }

    public AgentConfigStore(Path file) {
        this.file = file;
        load();
    }

    public synchronized void load() {
        profiles.clear();
        memories.clear();
        tasks.clear();
        if (Files.isRegularFile(file)) {
            try {
                Map<String, Object> root = MiniJson.parseObject(Files.readString(file, StandardCharsets.UTF_8));
                for (Object o : MiniJson.asArr(root.get("profiles"))) {
                    profiles.add(LlmProfile.fromMap(MiniJson.asObj(o)));
                }
                activeProfileName = MiniJson.str(root, "activeProfileName", "");
                for (Object o : MiniJson.asArr(root.get("memories"))) {
                    if (o != null && !o.toString().isBlank()) memories.add(o.toString());
                }
                for (Object o : MiniJson.asArr(root.get("tasks"))) {
                    tasks.add(ScheduledTask.fromMap(MiniJson.asObj(o)));
                }
                mcpAutoStart = MiniJson.boolVal(root, "mcpAutoStart", false);
                mcpPort = MiniJson.intVal(root, "mcpPort", 18765);
                String tok = MiniJson.str(root, "mcpToken", "");
                if (!tok.isBlank()) mcpToken = tok;
                maxSteps = Math.max(1, Math.min(500, MiniJson.intVal(root, "maxSteps", 15)));
                unlimitedSteps = MiniJson.boolVal(root, "unlimitedSteps", false);
                confirmSensitive = MiniJson.boolVal(root, "confirmSensitive", true);
                allowShell = MiniJson.boolVal(root, "allowShell", false);
            } catch (Exception e) {
                log.warn("Failed to load ai_agent.json: {}", e.toString());
            }
        }
        if (profiles.isEmpty()) {
            ProviderPreset p = PRESETS.get(6); // 智谱 BigModel 默认模板
            profiles.add(new LlmProfile(p.name(), p.baseUrl(), "", p.defaultModel(), p.visionDefault()));
            activeProfileName = p.name();
        }
    }

    public synchronized void save() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("activeProfileName", activeProfileName);
        root.put("profiles", profiles.stream().map(LlmProfile::toMap).toList());
        root.put("memories", memories);
        root.put("tasks", tasks.stream().map(ScheduledTask::toMap).toList());
        root.put("mcpAutoStart", mcpAutoStart);
        root.put("mcpPort", mcpPort);
        root.put("mcpToken", mcpToken);
        root.put("maxSteps", maxSteps);
        root.put("unlimitedSteps", unlimitedSteps);
        root.put("confirmSensitive", confirmSensitive);
        root.put("allowShell", allowShell);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, MiniJson.stringify(root), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Failed to save ai_agent.json: {}", e.toString());
        }
    }

    /** 从本机 ~/.config/opencode/opencode.json 解析并导入所有 Provider 订阅配置。 */
    public static List<LlmProfile> importFromOpenCodeFile(Path openCodeJson) {
        List<LlmProfile> imported = new ArrayList<>();
        if (openCodeJson == null || !Files.isRegularFile(openCodeJson)) return imported;
        try {
            String raw = Files.readString(openCodeJson, StandardCharsets.UTF_8);
            Map<String, Object> root = MiniJson.parseObject(raw);
            Map<String, Object> providers = MiniJson.asObj(root.get("provider"));
            for (var entry : providers.entrySet()) {
                String id = entry.getKey();
                Map<String, Object> pObj = MiniJson.asObj(entry.getValue());
                String displayName = MiniJson.str(pObj, "name", id);
                Map<String, Object> opts = MiniJson.asObj(pObj.get("options"));
                String baseUrl = MiniJson.str(opts, "baseURL", MiniJson.str(opts, "baseUrl", ""));
                String apiKey = MiniJson.str(opts, "apiKey", "");
                if (baseUrl.isBlank()) continue;
                String modelId = "";
                Map<String, Object> models = MiniJson.asObj(pObj.get("models"));
                if (!models.isEmpty()) {
                    modelId = models.keySet().iterator().next();
                }
                imported.add(new LlmProfile("OpenCode · " + displayName, baseUrl, apiKey, modelId, true));
            }
        } catch (Exception e) {
            log.warn("Import opencode.json failed: {}", e.toString());
        }
        return imported;
    }

    public static Path defaultOpenCodeConfigPath() {
        return Path.of(System.getProperty("user.home"), ".config", "opencode", "opencode.json");
    }

    public synchronized List<LlmProfile> profiles() { return new ArrayList<>(profiles); }

    public synchronized LlmProfile activeProfile() {
        for (LlmProfile p : profiles) {
            if (p.name().equals(activeProfileName)) return p;
        }
        return profiles.get(0);
    }

    public synchronized void setActiveProfileName(String name) {
        this.activeProfileName = name;
        save();
    }

    public synchronized void upsertProfile(LlmProfile profile) {
        for (int i = 0; i < profiles.size(); i++) {
            if (profiles.get(i).name().equals(profile.name())) {
                profiles.set(i, profile);
                activeProfileName = profile.name();
                save();
                return;
            }
        }
        profiles.add(profile);
        activeProfileName = profile.name();
        save();
    }

    public synchronized void removeProfile(String name) {
        if (profiles.size() <= 1) return;
        profiles.removeIf(p -> p.name().equals(name));
        if (activeProfileName.equals(name) && !profiles.isEmpty()) {
            activeProfileName = profiles.get(0).name();
        }
        save();
    }

    public synchronized List<String> memories() { return new ArrayList<>(memories); }
    public synchronized void addMemory(String note) {
        if (note != null && !note.isBlank() && !memories.contains(note.trim())) {
            memories.add(note.trim());
            save();
        }
    }
    public synchronized void removeMemory(String note) { memories.remove(note); save(); }

    public synchronized List<ScheduledTask> tasks() { return new ArrayList<>(tasks); }
    public synchronized void upsertTask(ScheduledTask t) {
        for (int i = 0; i < tasks.size(); i++) {
            if (tasks.get(i).id().equals(t.id())) { tasks.set(i, t); save(); return; }
        }
        tasks.add(t);
        save();
    }
    public synchronized void removeTask(String id) { tasks.removeIf(t -> t.id().equals(id)); save(); }

    public synchronized boolean isMcpAutoStart() { return mcpAutoStart; }
    public synchronized void setMcpAutoStart(boolean v) { mcpAutoStart = v; save(); }
    public synchronized int mcpPort() { return mcpPort; }
    public synchronized String mcpToken() { return mcpToken; }
    public synchronized void rotateMcpToken() { mcpToken = LocalMcpServer.generateToken(); save(); }
    public synchronized int maxSteps() { return maxSteps; }
    public synchronized void setMaxSteps(int s) { maxSteps = Math.max(1, Math.min(500, s)); save(); }
    public synchronized boolean isUnlimitedSteps() { return unlimitedSteps; }
    public synchronized void setUnlimitedSteps(boolean v) { unlimitedSteps = v; save(); }
    public synchronized boolean isConfirmSensitive() { return confirmSensitive; }
    public synchronized void setConfirmSensitive(boolean v) { confirmSensitive = v; save(); }
    public synchronized boolean isAllowShell() { return allowShell; }
    public synchronized void setAllowShell(boolean v) { allowShell = v; save(); }
}
