package com.hnscrcpy.agent;

import com.hnscrcpy.util.Platform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * AI 助手 Token 消耗精准统计与按日持久化引擎（~/.hnscrcpy/ai_usage.json）。
 * 统计维度：本轮任务、当前会话、今日累计、以及最近 40 步单步消耗明细。
 */
public final class TokenUsageTracker {

    private static final Logger log = LoggerFactory.getLogger(TokenUsageTracker.class);
    private static final DateTimeFormatter HMS = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int MAX_RECENT = 40;

    public record StepRecord(String time, String model, int promptTokens, int completionTokens,
                             int reasoningTokens, int cachedTokens, long latencyMs, boolean estimated) {
        public int totalTokens() {
            return promptTokens + completionTokens;
        }
    }

    public record Snapshot(
            long turnPrompt, long turnCompletion, long turnReasoning, long turnTotal,
            long sessionPrompt, long sessionCompletion, long sessionReasoning, long sessionTotal, int sessionCalls,
            long todayPrompt, long todayCompletion, long todayTotal, int todayCalls,
            boolean anyEstimated, List<StepRecord> recentSteps) {
    }

    private final Path file;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private long turnPrompt, turnCompletion, turnReasoning;
    private long sessionPrompt, sessionCompletion, sessionReasoning;
    private int sessionCalls;
    private String todayKey = LocalDate.now().toString();
    private long todayPrompt, todayCompletion;
    private int todayCalls;
    private boolean anyEstimated;
    private final List<StepRecord> recentSteps = new ArrayList<>();

    public TokenUsageTracker() {
        this(Platform.userHomeDir().resolve("ai_usage.json"));
    }

    public TokenUsageTracker(Path file) {
        this.file = file;
        load();
    }

    public void addListener(Runnable r) {
        if (r != null) listeners.add(r);
    }

    public synchronized void beginNewTurn() {
        turnPrompt = 0;
        turnCompletion = 0;
        turnReasoning = 0;
        notifyListeners();
    }

    public synchronized void recordStep(String model, OpenAiCompatClient.TokenUsage u, long latencyMs) {
        if (u == null) return;
        rolloverTodayIfNeeded();
        int p = Math.max(0, u.promptTokens());
        int c = Math.max(0, u.completionTokens());
        int r = Math.max(0, u.reasoningTokens());
        int cached = Math.max(0, u.cachedTokens());

        turnPrompt += p;
        turnCompletion += c;
        turnReasoning += r;

        sessionPrompt += p;
        sessionCompletion += c;
        sessionReasoning += r;
        sessionCalls++;

        todayPrompt += p;
        todayCompletion += c;
        todayCalls++;
        if (u.estimated()) anyEstimated = true;

        recentSteps.add(0, new StepRecord(
                LocalTime.now().format(HMS),
                model == null ? "" : model,
                p, c, r, cached, latencyMs, u.estimated()));
        while (recentSteps.size() > MAX_RECENT) {
            recentSteps.remove(recentSteps.size() - 1);
        }
        save();
        notifyListeners();
    }

    public synchronized void resetSession() {
        turnPrompt = turnCompletion = turnReasoning = 0;
        sessionPrompt = sessionCompletion = sessionReasoning = 0;
        sessionCalls = 0;
        anyEstimated = false;
        recentSteps.clear();
        notifyListeners();
    }

    public synchronized void resetToday() {
        todayKey = LocalDate.now().toString();
        todayPrompt = 0;
        todayCompletion = 0;
        todayCalls = 0;
        save();
        notifyListeners();
    }

    public synchronized Snapshot snapshot() {
        rolloverTodayIfNeeded();
        return new Snapshot(
                turnPrompt, turnCompletion, turnReasoning, turnPrompt + turnCompletion,
                sessionPrompt, sessionCompletion, sessionReasoning, sessionPrompt + sessionCompletion, sessionCalls,
                todayPrompt, todayCompletion, todayPrompt + todayCompletion, todayCalls,
                anyEstimated, new ArrayList<>(recentSteps));
    }

    public static String formatCompact(long tokens) {
        if (tokens < 1_000) return String.valueOf(tokens);
        if (tokens < 1_000_000) return String.format(Locale.US, "%.1fK", tokens / 1000.0);
        return String.format(Locale.US, "%.2fM", tokens / 1_000_000.0);
    }

    private void rolloverTodayIfNeeded() {
        String now = LocalDate.now().toString();
        if (!now.equals(todayKey)) {
            todayKey = now;
            todayPrompt = 0;
            todayCompletion = 0;
            todayCalls = 0;
        }
    }

    private synchronized void load() {
        if (!Files.isRegularFile(file)) return;
        try {
            Map<String, Object> m = MiniJson.parseObject(Files.readString(file, StandardCharsets.UTF_8));
            String savedDay = MiniJson.str(m, "day", "");
            if (LocalDate.now().toString().equals(savedDay)) {
                todayKey = savedDay;
                todayPrompt = MiniJson.intVal(m, "todayPrompt", 0);
                todayCompletion = MiniJson.intVal(m, "todayCompletion", 0);
                todayCalls = MiniJson.intVal(m, "todayCalls", 0);
            }
        } catch (Exception e) {
            log.warn("load ai_usage.json failed: {}", e.toString());
        }
    }

    private void save() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("day", todayKey);
        m.put("todayPrompt", todayPrompt);
        m.put("todayCompletion", todayCompletion);
        m.put("todayCalls", todayCalls);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, MiniJson.stringify(m), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("save ai_usage.json failed: {}", e.toString());
        }
    }

    private void notifyListeners() {
        for (Runnable r : listeners) {
            try { r.run(); } catch (RuntimeException ignored) {}
        }
    }
}
