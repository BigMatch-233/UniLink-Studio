package com.hnscrcpy.agent;

import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.DevicePlatform;
import com.hnscrcpy.lab.DeviceTweaksService;
import com.hnscrcpy.lab.LabOperationLog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PhoneAgentTest {

    @Test
    @DisplayName("MiniJson parses and serializes nested structures, Chinese text, numbers, and escapes")
    void miniJson_roundTrip() {
        Map<String, Object> src = Map.of(
                "msg", "你好 \"UniLink\"\n第二行",
                "count", 42,
                "ok", true,
                "items", List.of(Map.of("x", 100, "y", 200)));
        String json = MiniJson.stringify(src);
        Map<String, Object> parsed = MiniJson.parseObject(json);
        assertThat(MiniJson.str(parsed, "msg", "")).isEqualTo("你好 \"UniLink\"\n第二行");
        assertThat(MiniJson.intVal(parsed, "count", 0)).isEqualTo(42);
        assertThat(MiniJson.boolVal(parsed, "ok", false)).isTrue();
        assertThat(MiniJson.asArr(parsed.get("items"))).hasSize(1);
    }

    @Test
    @DisplayName("PhoneAgentToolkit compresses uiautomator XML into compact clickable coordinates and parses notifications")
    void toolkit_parsesUiXmlAndNotifications() {
        String xml = """
                <hierarchy rotation="0">
                  <node index="0" text="" class="android.widget.FrameLayout" clickable="false" bounds="[0,0][1440,3200]">
                    <node index="1" text="搜索商品" resource-id="com.demo:id/search_box" class="android.widget.EditText" clickable="true" focused="true" bounds="[100,200][900,320]" />
                    <node index="2" text="" content-desc="确认下单" class="android.widget.Button" clickable="true" bounds="[1000,2800][1300,2960]" />
                  </node>
                </hierarchy>
                """;
        var elements = PhoneAgentToolkit.parseCompactUiXml(xml, 50);
        assertThat(elements).hasSize(2);
        assertThat(elements.get(0).text()).isEqualTo("搜索商品");
        assertThat(elements.get(0).editable()).isTrue();
        assertThat(elements.get(0).cx()).isEqualTo(500);
        assertThat(elements.get(0).cy()).isEqualTo(260);
        assertThat(elements.get(1).desc()).isEqualTo("确认下单");
        assertThat(elements.get(1).cx()).isEqualTo(1150);

        String dump = """
                NotificationRecord(0x1 pkg=com.tencent.mm)
                  android.title=String (张三)
                  android.text=String (晚上一起吃饭吗)
                NotificationRecord(0x2 pkg=com.android.mms)
                  android.title=String (10690)
                  android.text=String (验证码 839201，5分钟有效)
                """;
        var notes = PhoneAgentToolkit.parseQuickNotifications(dump, 10);
        assertThat(notes).hasSize(2);
        assertThat(notes.get(0).get("title")).isEqualTo("张三");
        assertThat(notes.get(1).get("text")).isEqualTo("验证码 839201，5分钟有效");
    }

    @Test
    @DisplayName("AgentConfigStore ships 21 domestic/Coding Plan presets, persists data, and imports opencode.json")
    void configStore_presetsPersistenceAndOpenCodeImport(@TempDir Path dir) throws Exception {
        assertThat(AgentConfigStore.PRESETS.size()).isGreaterThanOrEqualTo(20);
        assertThat(AgentConfigStore.PRESETS).anyMatch(p -> p.baseUrl().contains("opencode.ai/zen"));
        assertThat(AgentConfigStore.PRESETS).anyMatch(p -> p.baseUrl().contains("ark.cn-beijing.volces.com/api/coding"));
        assertThat(AgentConfigStore.PRESETS).anyMatch(p -> p.baseUrl().contains("coding.dashscope.aliyuncs.com"));
        assertThat(AgentConfigStore.PRESETS).anyMatch(p -> p.baseUrl().contains("open.bigmodel.cn/api/coding"));

        Path cfgFile = dir.resolve("ai_agent.json");
        AgentConfigStore store = new AgentConfigStore(cfgFile);
        store.upsertProfile(new AgentConfigStore.LlmProfile("我的智谱", "https://open.bigmodel.cn/api/paas/v4", "sk-test", "glm-4v", true));
        store.addMemory("汇总通知忽略广告");
        store.upsertTask(new AgentConfigStore.ScheduledTask("t1", "早报", "汇总通知", "daily", "08:30", true));
        store.setMaxSteps(60);
        store.setUnlimitedSteps(true);

        AgentConfigStore reloaded = new AgentConfigStore(cfgFile);
        assertThat(reloaded.activeProfile().name()).isEqualTo("我的智谱");
        assertThat(reloaded.memories()).containsExactly("汇总通知忽略广告");
        assertThat(reloaded.tasks()).hasSize(1);
        assertThat(reloaded.maxSteps()).isEqualTo(60);
        assertThat(reloaded.isUnlimitedSteps()).isTrue();

        Path ocFile = dir.resolve("opencode.json");
        Files.writeString(ocFile, """
                {
                  "provider": {
                    "volc-coding": {
                      "name": "Volcengine Coding Plan",
                      "options": {
                        "baseURL": "https://ark.cn-beijing.volces.com/api/coding/v3",
                        "apiKey": "sk-sp-demo-key"
                      },
                      "models": {
                        "doubao-seed-code": { "name": "Doubao Seed Code" }
                      }
                    }
                  }
                }
                """, StandardCharsets.UTF_8);
        var imported = AgentConfigStore.importFromOpenCodeFile(ocFile);
        assertThat(imported).hasSize(1);
        assertThat(imported.get(0).baseUrl()).isEqualTo("https://ark.cn-beijing.volces.com/api/coding/v3");
        assertThat(imported.get(0).apiKey()).isEqualTo("sk-sp-demo-key");
        assertThat(imported.get(0).model()).isEqualTo("doubao-seed-code");
    }

    @Test
    @DisplayName("OpenAiCompatClient resolves URLs cleanly and parses tool calls")
    void openAiClient_resolvesUrlsAndParsesToolCalls() {
        assertThat(OpenAiCompatClient.resolveEndpoint("https://open.bigmodel.cn/api/paas/v4/", "/chat/completions"))
                .isEqualTo("https://open.bigmodel.cn/api/paas/v4/chat/completions");
        assertThat(OpenAiCompatClient.resolveEndpoint("https://api.openai.com/v1/chat/completions", "/chat/completions"))
                .isEqualTo("https://api.openai.com/v1/chat/completions");

        String resp = """
                {
                  "choices": [{
                    "message": {
                      "role": "assistant",
                      "content": "先查看通知",
                      "tool_calls": [{
                        "id": "call_1",
                        "type": "function",
                        "function": {
                          "name": "phone_input_text",
                          "arguments": "{\\"text\\":\\"你好世界\\",\\"press_enter\\":true}"
                        }
                      }]
                    }
                  }]
                }
                """;
        var parsed = OpenAiCompatClient.parseChatResponse(resp);
        assertThat(parsed.ok()).isTrue();
        assertThat(parsed.toolCalls()).hasSize(1);
        assertThat(parsed.toolCalls().get(0).name()).isEqualTo("phone_input_text");
        assertThat(MiniJson.str(parsed.toolCalls().get(0).arguments(), "text", "")).isEqualTo("你好世界");

        String thinkResp = """
                {
                  "choices": [{
                    "message": {
                      "role": "assistant",
                      "reasoning_content": "先分析通知再总结",
                      "content": "<think>检查短信验证码</think>收到 1 条验证码通知"
                    }
                  }]
                }
                """;
        var parsedThink = OpenAiCompatClient.parseChatResponse(thinkResp);
        assertThat(parsedThink.hasReasoning()).isTrue();
        assertThat(parsedThink.reasoning()).contains("先分析通知再总结").contains("检查短信验证码");
        assertThat(parsedThink.content()).isEqualTo("收到 1 条验证码通知");
    }

    @Test
    @DisplayName("LocalMcpServer handles initialize, tools/list, tools/call, and emergency stop")
    void localMcpServer_handlesJsonRpc(@TempDir Path dir) {
        DeviceInfo demo = new DeviceInfo("adb-demo", "Redmi K60", "Android 15", DevicePlatform.ANDROID);
        DeviceTweaksService tweaks = new DeviceTweaksService(new LabOperationLog(dir.resolve("h.tsv")));
        PhoneAgentToolkit tk = new PhoneAgentToolkit(() -> List.of(demo), () -> demo, null, null, tweaks);
        LocalMcpServer mcp = new LocalMcpServer(tk, 18765, "ul_test_token");

        var init = mcp.handleJsonRpc(Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize", "params", Map.of()));
        assertThat(MiniJson.asObj(init.get("result")).get("protocolVersion")).isEqualTo("2024-11-05");

        var list = mcp.handleJsonRpc(Map.of("jsonrpc", "2.0", "id", 2, "method", "tools/list"));
        assertThat(MiniJson.asArr(MiniJson.asObj(list.get("result")).get("tools")).size()).isGreaterThanOrEqualTo(15);

        var call = mcp.handleJsonRpc(Map.of("jsonrpc", "2.0", "id", 3, "method", "tools/call",
                "params", Map.of("name", "phone_list_devices", "arguments", Map.of())));
        assertThat(MiniJson.stringify(call)).contains("Redmi K60");

        mcp.setEmergencyStopped(true);
        var blocked = mcp.handleJsonRpc(Map.of("jsonrpc", "2.0", "id", 4, "method", "tools/call",
                "params", Map.of("name", "phone_list_devices", "arguments", Map.of())));
        assertThat(MiniJson.boolVal(MiniJson.asObj(blocked.get("result")), "isError", false)).isTrue();
        assertThat(mcp.hermesYamlSnippet()).contains("ul_test_token");
    }

    @Test
    @DisplayName("TokenUsageTracker parses provider usage, estimates fallback, formats compactly, and persists daily totals")
    void tokenUsageTracker_tracksAndPersists(@TempDir Path dir) {
        String withUsage = """
                {
                  "choices": [{"message": {"role": "assistant", "content": "好的"}}],
                  "usage": {
                    "prompt_tokens": 1200,
                    "completion_tokens": 350,
                    "total_tokens": 1550,
                    "prompt_tokens_details": {"cached_tokens": 600},
                    "completion_tokens_details": {"reasoning_tokens": 200}
                  }
                }
                """;
        var reply = OpenAiCompatClient.parseChatResponse(withUsage, "", 420);
        assertThat(reply.usage().estimated()).isFalse();
        assertThat(reply.usage().promptTokens()).isEqualTo(1200);
        assertThat(reply.usage().completionTokens()).isEqualTo(350);
        assertThat(reply.usage().reasoningTokens()).isEqualTo(200);
        assertThat(reply.usage().cachedTokens()).isEqualTo(600);

        String noUsage = """
                {"choices": [{"message": {"role": "assistant", "content": "你好世界"}}]}
                """;
        var estReply = OpenAiCompatClient.parseChatResponse(noUsage, "{\"messages\":[{\"content\":\"测试\"}]}", 180);
        assertThat(estReply.usage().estimated()).isTrue();
        assertThat(estReply.usage().totalTokens()).isGreaterThan(0);

        Path usageFile = dir.resolve("ai_usage.json");
        TokenUsageTracker tracker = new TokenUsageTracker(usageFile);
        tracker.beginNewTurn();
        tracker.recordStep("glm-4.6v", reply.usage(), 420);
        var snap = tracker.snapshot();
        assertThat(snap.turnTotal()).isEqualTo(1550);
        assertThat(snap.sessionTotal()).isEqualTo(1550);
        assertThat(snap.todayTotal()).isEqualTo(1550);
        assertThat(TokenUsageTracker.formatCompact(3420)).isEqualTo("3.4K");

        TokenUsageTracker reloaded = new TokenUsageTracker(usageFile);
        assertThat(reloaded.snapshot().todayTotal()).isEqualTo(1550);
    }

    @Test
    @DisplayName("PhoneAgentToolkit converts 0~1000 normalized coordinates accurately, filters full-screen boxes, and matches text elements")
    void toolkit_somAndNormalizedGrounding() {
        assertThat(PhoneAgentToolkit.normToPhys(500, 1440)).isEqualTo(720);
        assertThat(PhoneAgentToolkit.normToPhys(150, 3200)).isEqualTo(480);
        assertThat(PhoneAgentToolkit.physToNorm(720, 1440)).isEqualTo(500);
        assertThat(PhoneAgentToolkit.physToNorm(480, 3200)).isEqualTo(150);

        String xml = """
                <hierarchy>
                  <node text="" class="android.widget.FrameLayout" clickable="true" bounds="[0,0][1440,3200]" />
                  <node text="坂田高新技术工业园" class="android.widget.TextView" clickable="true" bounds="[40,180][600,280]" />
                  <node text="搜索" class="android.widget.Button" clickable="true" bounds="[1180,430][1380,530]" />
                </hierarchy>
                """;
        var raw = PhoneAgentToolkit.parseCompactUiXml(xml, 50);
        var filtered = PhoneAgentToolkit.filterReasonableElements(raw, 1440, 3200);
        assertThat(filtered).hasSize(2); // 全屏无文字 FrameLayout 被自动过滤
        assertThat(filtered.get(0).index()).isEqualTo(1);
        assertThat(filtered.get(1).index()).isEqualTo(2);

        var matched = PhoneAgentToolkit.findElementByText(filtered, "搜索", 0);
        assertThat(matched).isNotNull();
        assertThat(matched.cx()).isEqualTo(1280);
        assertThat(matched.cy()).isEqualTo(480);
    }

    @Test
    @DisplayName("PhoneAgentToolkit captures live monitor frame directly with zero screencap and preserves physical dimensions")
    void toolkit_prefersLiveMonitorFrameAndPreservesPhysicalCoords() {
        List<String> executedCmds = new java.util.ArrayList<>();
        com.hnscrcpy.device.AdbClient fakeAdb = new com.hnscrcpy.device.AdbClient(
                Path.of("/opt/adb"),
                (cmd, timeout) -> {
                    String joined = String.join(" ", cmd);
                    executedCmds.add(joined);
                    if (joined.contains("wm size")) {
                        return new com.hnscrcpy.util.ProcessRunner.Result(0, "Physical size: 1440x3200\n", "", false, 5);
                    }
                    return new com.hnscrcpy.util.ProcessRunner.Result(0, "", "", false, 5);
                });
        var dev = new com.hnscrcpy.device.DeviceInfo("SN_LIVE", "Redmi K60", "Android 15",
                com.hnscrcpy.device.DevicePlatform.ANDROID);
        var tk = new PhoneAgentToolkit(() -> List.of(dev), () -> dev, fakeAdb, null, null);

        // 模拟右侧实时监控输出 568x1262 画面（浅色非全黑），统一缩放为 720x1600 发给 VLM
        java.awt.image.BufferedImage liveFrame = new java.awt.image.BufferedImage(568, 1262,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = liveFrame.createGraphics();
        g.setColor(new java.awt.Color(240, 245, 255));
        g.fillRect(0, 0, 568, 1262);
        g.dispose();
        tk.setLiveFrameProvider(d -> liveFrame);

        PhoneAgentToolkit.ToolResult r1 = tk.executeTool("phone_observe", Map.of());
        assertThat(r1.ok()).isTrue();
        assertThat(r1.hasImage()).isTrue();
        assertThat(r1.text()).contains("实时监控零延迟直采").contains("720x1600");
        // 物理坐标空间保持 1440x3200，发给 VLM 的图片像素空间精确为 720x1600
        assertThat(r1.origW()).isEqualTo(1440);
        assertThat(r1.origH()).isEqualTo(3200);
        assertThat(tk.lastSentSize(dev)).containsExactly(720, 1600);
        assertThat(executedCmds).noneMatch(c -> c.contains("screencap"));

        // 首次 uiautomator 返回空后触发短冷却：第二次 phone_observe 直接 0 shell 耗时直采实时帧
        int cmdCountAfterFirst = executedCmds.size();
        PhoneAgentToolkit.ToolResult r2 = tk.executeTool("phone_observe", Map.of());
        assertThat(r2.ok()).isTrue();
        assertThat(r2.hasImage()).isTrue();
        assertThat(executedCmds).hasSize(cmdCountAfterFirst);

        // 验证图片像素坐标 (360, 800) 和搜索按钮 (620, 175) 精确 2:1 映射到物理 (720, 1600) 和 (1240, 350)
        tk.executeTool("phone_tap", Map.of("x", 360, "y", 800));
        assertThat(executedCmds).anyMatch(c -> c.contains("input tap 720 1600"));
        tk.executeTool("phone_tap", Map.of("x", 620, "y", 175));
        assertThat(executedCmds).anyMatch(c -> c.contains("input tap 1240 350"));
    }
}
