package com.hnscrcpy.agent;

import com.hnscrcpy.device.DeviceInfo;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * UniLink 内置 Hermes 风格智能体执行引擎：
 * - 多轮 Tool Calling + 视觉看屏 / 精简控件树自适应闭环
 * - 自动注入长期记忆（Memories）与设备上下文
 * - 支持敏感操作人工批准回调、全局一键急停、定时任务自动巡检（Cron）
 */
public final class PhoneAgentEngine {

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");

    public enum EventType {
        INFO, THINKING, TOOL_CALL, TOOL_RESULT, ASSISTANT, ERROR, DONE
    }

    public record AgentEvent(EventType type, String title, String body, String imageBase64Jpeg,
                             String toolName, Map<String, Object> toolArgs) {
        public static AgentEvent of(EventType type, String title, String body) {
            return new AgentEvent(type, title, body, null, null, Map.of());
        }

        public static AgentEvent toolCall(String toolName, Map<String, Object> args) {
            return new AgentEvent(EventType.TOOL_CALL, toolName, MiniJson.stringify(args), null, toolName, args);
        }
    }

    private final AgentConfigStore config;
    private final PhoneAgentToolkit toolkit;
    private final TokenUsageTracker tokenTracker;
    private final OpenAiCompatClient llm = new OpenAiCompatClient();
    private final List<Map<String, Object>> history = new ArrayList<>();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicLong runSeq = new java.util.concurrent.atomic.AtomicLong(0);
    private volatile AtomicBoolean activeCancel = new AtomicBoolean(false);
    private volatile Thread activeWorker;

    private final List<Consumer<AgentEvent>> uiListeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile BiFunction<String, Map<String, Object>, CompletableFuture<Boolean>> sensitiveConfirmer;

    // 定时任务调度器（每 30 秒检查一次到点任务）
    private final ScheduledExecutorService cronPool = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "unilink-agent-cron");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, String> lastDailyRun = new ConcurrentHashMap<>();
    private final Map<String, Long> lastIntervalRun = new ConcurrentHashMap<>();

    public PhoneAgentEngine(AgentConfigStore config, PhoneAgentToolkit toolkit) {
        this(config, toolkit, new TokenUsageTracker());
    }

    public PhoneAgentEngine(AgentConfigStore config, PhoneAgentToolkit toolkit, TokenUsageTracker tokenTracker) {
        this.config = config;
        this.toolkit = toolkit;
        this.tokenTracker = tokenTracker;
        toolkit.setAllowShellTool(config.isAllowShell());
        toolkit.setCompositeTaskHandler(this::runCompositeTaskSync);
        cronPool.scheduleAtFixedRate(this::tickScheduledTasks, 20, 30, TimeUnit.SECONDS);
    }

    public TokenUsageTracker tokenTracker() {
        return tokenTracker;
    }

    public void setUiListener(Consumer<AgentEvent> listener) {
        if (listener != null && !uiListeners.contains(listener)) {
            uiListeners.add(listener);
        }
    }

    public void setSensitiveConfirmer(BiFunction<String, Map<String, Object>, CompletableFuture<Boolean>> confirmer) {
        this.sensitiveConfirmer = confirmer;
    }

    public boolean isRunning() {
        return running.get();
    }

    public void cancelCurrentRun() {
        runSeq.incrementAndGet();
        AtomicBoolean c = activeCancel;
        if (c != null) c.set(true);
        Thread w = activeWorker;
        if (w != null) w.interrupt();
    }

    public synchronized void clearConversation() {
        history.clear();
    }

    public void shutdown() {
        cancelCurrentRun();
        cronPool.shutdownNow();
    }

    /** 异步发送一条用户消息，启动 Agent 自主规划与手机操控循环（若旧任务仍在收尾则自动打断并切至新任务）。 */
    public void sendUserMessage(String userText) {
        if (userText == null || userText.isBlank()) return;
        // 若上一轮刚点过急停或仍在阻塞 HTTP，强制打断旧线程，避免新旧指令串台
        if (running.get()) {
            cancelCurrentRun();
        }
        long myRunId = runSeq.incrementAndGet();
        AtomicBoolean myCancel = new AtomicBoolean(false);
        activeCancel = myCancel;
        running.set(true);

        Thread t = new Thread(() -> {
            try {
                runAgentLoop(userText.trim(), true, myRunId, myCancel);
            } finally {
                if (runSeq.get() == myRunId) {
                    running.set(false);
                    emitForRun(myRunId, AgentEvent.of(EventType.DONE, "", ""));
                }
            }
        }, "unilink-agent-turn-" + myRunId);
        activeWorker = t;
        t.setDaemon(true);
        t.start();
    }

    /** 供本地 MCP 工具 phone_run_task 同步调用（独立上下文执行单次目标并返回摘要）。 */
    private PhoneAgentToolkit.ToolResult runCompositeTaskSync(String goal) {
        if (goal == null || goal.isBlank()) return PhoneAgentToolkit.ToolResult.err("任务目标不能为空");
        if (!running.compareAndSet(false, true)) {
            return PhoneAgentToolkit.ToolResult.err("UniLink AI 助手正在忙，请稍后重试");
        }
        long myRunId = runSeq.incrementAndGet();
        AtomicBoolean myCancel = new AtomicBoolean(false);
        activeCancel = myCancel;
        activeWorker = Thread.currentThread();
        try {
            emitForRun(myRunId, AgentEvent.of(EventType.INFO, "外部 MCP 委托任务", goal));
            String answer = runAgentLoop(goal, false, myRunId, myCancel);
            return PhoneAgentToolkit.ToolResult.ok(answer);
        } finally {
            if (runSeq.get() == myRunId) {
                running.set(false);
                emitForRun(myRunId, AgentEvent.of(EventType.DONE, "", ""));
            }
        }
    }

    private String runAgentLoop(String userText, boolean persistToHistory, long myRunId, AtomicBoolean myCancel) {
        AgentConfigStore.LlmProfile profile = config.activeProfile();
        if (profile.baseUrl().isBlank() || profile.model().isBlank()) {
            String err = "请先点击右上角「模型配置」，选择预设并填写 API Key 与模型名。";
            emitForRun(myRunId, AgentEvent.of(EventType.ERROR, "未配置模型", err));
            return err;
        }
        toolkit.setAllowShellTool(config.isAllowShell());
        tokenTracker.beginNewTurn();

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", buildSystemPrompt(profile)));
        if (persistToHistory) {
            synchronized (this) {
                // 清理任何未闭合的残留 user 消息，防止被中止的旧任务污染新指令
                while (!history.isEmpty() && "user".equals(history.get(history.size() - 1).get("role"))) {
                    history.remove(history.size() - 1);
                }
                int from = Math.max(0, history.size() - 12);
                messages.addAll(history.subList(from, history.size()));
            }
        }
        Map<String, Object> userMsg = Map.of("role", "user", "content", userText);
        messages.add(userMsg);
        if (persistToHistory) {
            synchronized (this) { history.add(userMsg); }
        }

        List<Map<String, Object>> tools = toolkit.openAiToolSchemas();
        boolean unlimited = config.isUnlimitedSteps();
        int maxSteps = config.maxSteps();
        String finalReply = "";
        boolean completedNormally = false;

        try {
            for (int step = 1; !isAborted(myRunId, myCancel) && (unlimited || step <= maxSteps); step++) {
                String stepLabel = unlimited ? ("第 " + step + " 步（无上限）思考中…") : ("第 " + step + " / " + maxSteps + " 步思考中…");
                emitForRun(myRunId, AgentEvent.of(EventType.INFO, stepLabel, "模型：" + profile.model()));
                OpenAiCompatClient.ChatReply reply = llm.chatCompletion(profile, messages, tools);
                if (isAborted(myRunId, myCancel)) break;
                if (!reply.ok()) {
                    emitForRun(myRunId, AgentEvent.of(EventType.ERROR, "模型调用失败", reply.error()));
                    return "模型调用失败：" + reply.error();
                }
                tokenTracker.recordStep(profile.model(), reply.usage(), reply.latencyMs());
                if (reply.hasReasoning()) {
                    emitForRun(myRunId, AgentEvent.of(EventType.THINKING, "深度思考", reply.reasoning()));
                }

                if (!reply.hasToolCalls()) {
                    finalReply = reply.content().trim();
                    emitForRun(myRunId, AgentEvent.of(EventType.ASSISTANT, profile.model(), finalReply));
                    if (persistToHistory && !finalReply.isEmpty()) {
                        synchronized (this) { history.add(Map.of("role", "assistant", "content", finalReply)); }
                    }
                    completedNormally = true;
                    return finalReply;
                }

                Map<String, Object> assistantMsg = new LinkedHashMap<>();
                assistantMsg.put("role", "assistant");
                assistantMsg.put("content", reply.content() == null ? "" : reply.content());
                List<Map<String, Object>> tcList = new ArrayList<>();
                for (var tc : reply.toolCalls()) {
                    tcList.add(Map.of(
                            "id", tc.id(),
                            "type", "function",
                            "function", Map.of("name", tc.name(), "arguments", MiniJson.stringify(tc.arguments()))));
                }
                assistantMsg.put("tool_calls", tcList);
                messages.add(assistantMsg);

                if (reply.content() != null && !reply.content().isBlank()) {
                    emitForRun(myRunId, AgentEvent.of(EventType.THINKING, "规划思路", reply.content().trim()));
                }

                String latestScreenshotB64 = null;
                for (var tc : reply.toolCalls()) {
                    if (isAborted(myRunId, myCancel)) break;
                    emitForRun(myRunId, AgentEvent.toolCall(tc.name(), tc.arguments()));

                    if (config.isConfirmSensitive() && PhoneAgentToolkit.isSensitiveTool(tc.name(), tc.arguments())) {
                        boolean approved = awaitUserApproval(tc.name(), tc.arguments());
                        if (!approved) {
                            String denied = "用户拒绝了敏感操作 " + tc.name();
                            emitForRun(myRunId, AgentEvent.of(EventType.INFO, "已拦截敏感操作", denied));
                            messages.add(Map.of("role", "tool", "tool_call_id", tc.id(), "content", denied));
                            continue;
                        }
                    }

                    PhoneAgentToolkit.ToolResult tr = toolkit.executeTool(tc.name(), tc.arguments());
                    if (isAborted(myRunId, myCancel)) break;
                    Map<String, Object> resultArgs = new LinkedHashMap<>(tc.arguments());
                    if (tr.hasResolvedTap()) {
                        resultArgs.put("_fx_nx", tr.resolvedNormX());
                        resultArgs.put("_fx_ny", tr.resolvedNormY());
                    }
                    emitForRun(myRunId, new AgentEvent(EventType.TOOL_RESULT, tc.name() + (tr.ok() ? " · 成功" : " · 失败"),
                            tr.text(), tr.imageBase64Jpeg(), tc.name(), resultArgs));
                    messages.add(Map.of("role", "tool", "tool_call_id", tc.id(), "content", tr.text()));
                    if (tr.hasImage() && profile.visionEnabled()) {
                        latestScreenshotB64 = tr.imageBase64Jpeg();
                    }
                }

                if (latestScreenshotB64 != null && !isAborted(myRunId, myCancel)) {
                    List<Object> parts = List.of(
                            Map.of("type", "text", "text", "这是刚才截取的手机实时画面，请结合画面和控件坐标继续执行当前最新用户目标。"),
                            Map.of("type", "image_url", "image_url",
                                    Map.of("url", "data:image/jpeg;base64," + latestScreenshotB64)));
                    messages.add(Map.of("role", "user", "content", parts));
                }
            }
        } finally {
            // 若本轮被用户急停或异常中断，移除刚才写入 history 的未完成 user 消息，避免污染下一次新任务！
            if (persistToHistory && !completedNormally) {
                synchronized (this) {
                    if (!history.isEmpty() && history.get(history.size() - 1) == userMsg) {
                        history.remove(history.size() - 1);
                    }
                }
            }
        }

        if (isAborted(myRunId, myCancel)) {
            if (myCancel.get()) {
                emit(AgentEvent.of(EventType.INFO, "已急停", "旧任务已中止并清理上下文"));
            }
            return "任务已被手动中止";
        }
        String limitMsg = "已达到单次最大执行步数上限（" + maxSteps + " 步），已自动暂停以防死循环。";
        emitForRun(myRunId, AgentEvent.of(EventType.ASSISTANT, profile.model(), limitMsg));
        return limitMsg;
    }

    private boolean isAborted(long myRunId, AtomicBoolean myCancel) {
        return myCancel.get() || runSeq.get() != myRunId || Thread.currentThread().isInterrupted();
    }

    private void emitForRun(long myRunId, AgentEvent ev) {
        if (runSeq.get() == myRunId) {
            emit(ev);
        }
    }

    private boolean awaitUserApproval(String toolName, Map<String, Object> args) {
        var c = sensitiveConfirmer;
        if (c == null) return false;
        try {
            return Boolean.TRUE.equals(c.apply(toolName, args).get(120, TimeUnit.SECONDS));
        } catch (Exception e) {
            return false;
        }
    }

    private String buildSystemPrompt(AgentConfigStore.LlmProfile profile) {
        DeviceInfo d = toolkit.activeDevice();
        String devLine = d == null
                ? "当前未连接手机，若用户要求操控手机请提醒其在设备中心连接。"
                : "当前在线设备：" + d.displayName() + "（" + d.platform().label() + " · " + d.serial() + "）。";
        String modeHint = profile.visionEnabled()
                ? "当前模型支持视觉：查看界面时请首选【phone_observe】，一次获取带 [1][2][3] SoM 编号框与四边 0~1000 刻度标尺的截屏和控件索引表。"
                : "当前模型为纯文本模式（不支持看图）：请勿调用 phone_observe/phone_screenshot，优先使用 phone_ui_tree、phone_tap_element、phone_tap_text、phone_notifications 完成任务。";
        StringBuilder sb = new StringBuilder();
        sb.append("你是 UniLink 内置的手机智能体助手（零安装无线 ADB 控制，中文回答简洁干练）。\n")
                .append(devLine).append('\n')
                .append(modeHint).append('\n')
                .append("精准点击规范（务必严格遵守，保证零偏差）：\n")
                .append("1. 点击按钮或输入框时，优先用 phone_tap_element(id) 按编号直点，或用 phone_tap_text(text) 按可见文字直点（均为 0 像素误差）。\n")
                .append("2. 仅当目标没有编号（如纯图片、广告关闭叉号、小程序画布）时，才调用 phone_tap(x, y) / phone_swipe；所有坐标严格采用【0~1000 归一化千分比坐标系】（0=最左/最顶，1000=最右/最底，直接对照图片四边标尺读数，绝对不要输出 1080/1440/3200 等物理像素！）。\n")
                .append("3. 输入中文或搜索词前，先点输入框获取焦点，再调用 phone_input_text（底层走零安装剪贴板粘贴，原生支持中文与 Emoji）。\n")
                .append("4. 遇到支付密码、转账确认、短信验证码、人脸/指纹验证或黑屏安全页，立即停止并提示用户人工接管。\n")
                .append("5. 始终以最新一条用户消息为唯一目标；如果用户换了新任务，立刻彻底放弃此前话题，不要继续旧操作。\n");
        List<String> mems = config.memories();
        if (!mems.isEmpty()) {
            sb.append("\n用户长期记忆与偏好（请始终遵守）：\n");
            for (String m : mems) sb.append("- ").append(m).append('\n');
        }
        return sb.toString();
    }

    private void tickScheduledTasks() {
        if (running.get()) return;
        String today = LocalDate.now().toString();
        String nowHm = LocalTime.now().format(HHMM);
        long nowMs = System.currentTimeMillis();
        for (AgentConfigStore.ScheduledTask task : config.tasks()) {
            if (!task.enabled() || task.prompt().isBlank()) continue;
            boolean due = false;
            if ("daily".equals(task.scheduleType())) {
                String key = today + "@" + task.scheduleValue();
                if (nowHm.equals(task.scheduleValue().trim()) && !key.equals(lastDailyRun.get(task.id()))) {
                    lastDailyRun.put(task.id(), key);
                    due = true;
                }
            } else {
                long mins = 60;
                try { mins = Math.max(1, Long.parseLong(task.scheduleValue().trim())); } catch (NumberFormatException ignored) {}
                long prev = lastIntervalRun.getOrDefault(task.id(), 0L);
                if (nowMs - prev >= mins * 60_000L) {
                    lastIntervalRun.put(task.id(), nowMs);
                    due = true;
                }
            }
            if (due) {
                emit(AgentEvent.of(EventType.INFO, "⏰ 触发定时任务：" + task.title(), task.prompt()));
                sendUserMessage("[定时任务: " + task.title() + "] " + task.prompt());
                break;
            }
        }
    }

    private void emit(AgentEvent ev) {
        for (Consumer<AgentEvent> l : uiListeners) {
            try { l.accept(ev); } catch (RuntimeException ignored) {}
        }
    }
}
