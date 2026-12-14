package com.hnscrcpy.monitor;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 专业性能评测报告导出引擎：
 * <ul>
 *   <li>单文件离线交互式 HTML 报告（Orion 暗黑/亮色一键切换、三图联动十字准星、区间缩放、事件标签与卡顿截图灯箱）；</li>
 *   <li>A/B 两次会话横向对比交互式 HTML 报告（指标增减百分比表 + 双曲线叠加对比）；</li>
 *   <li>一图流评测总结长图 PNG（1200×920 高清抗锯齿，直接发群/酷安晒机）；</li>
 *   <li>UTF-8 BOM 原始数据 CSV（Excel / Python 直接分析无乱码）。</li>
 * </ul>
 */
public final class PerfReportExporter {

    private PerfReportExporter() {
    }

    public static Path exportCsv(PerfSession session, Path targetFile) throws IOException {
        if (targetFile.getParent() != null) {
            Files.createDirectories(targetFile.getParent());
        }
        PerfAnalytics.PerfSummary sum = PerfAnalytics.summarize(session);
        StringBuilder sb = new StringBuilder(16_384);
        sb.append('\uFEFF'); // UTF-8 BOM for Excel
        sb.append("# UniLink Studio Performance Telemetry CSV\n");
        sb.append("# Title,").append(csvEscape(session.title())).append('\n');
        sb.append("# Device,").append(csvEscape(session.deviceName())).append(",SoC,").append(csvEscape(session.socInfo())).append('\n');
        sb.append("# App,").append(csvEscape(session.targetPackage())).append(",Start,").append(session.formattedStartTime()).append('\n');
        sb.append("# Summary,AvgFPS=").append(fmt(sum.avgFps())).append(",1%Low=").append(fmt(sum.fps1PercentLow()))
                .append(",Jank=").append(sum.jankCount()).append(",BigJank=").append(sum.bigJankCount())
                .append(",AvgPowerW=").append(fmt(sum.avgPowerWatts())).append(",FPS/W=").append(fmt(sum.fpsPerWatt()))
                .append(",PeakTempC=").append(fmt(sum.peakCpuTempC())).append('\n');
        sb.append("offset_sec,fps,frame_time_avg_ms,frame_time_max_ms,cpu_pct,gpu_pct,gpu_freq_mhz,"
                + "cpu_temp_c,batt_temp_c,power_watts,mem_used_gb,app_cpu_pct,app_pss_mb,"
                + "net_rx_kbps,net_tx_kbps,peak_core_mhz,big_cluster_mhz,little_cluster_mhz,"
                + "throttled,jank,big_jank\n");
        for (PerfSession.SamplePoint p : session.samples()) {
            sb.append(p.offsetSec()).append(',')
                    .append(csvNum(p.fps())).append(',')
                    .append(csvNum(p.frameTimeAvgMs())).append(',')
                    .append(csvNum(p.frameTimeMaxMs())).append(',')
                    .append(csvNum(p.cpuPct())).append(',')
                    .append(csvNum(p.gpuPct())).append(',')
                    .append(p.gpuFreqMhz()).append(',')
                    .append(csvNum(p.cpuTempC())).append(',')
                    .append(csvNum(p.battTempC())).append(',')
                    .append(csvNum(p.powerWatts())).append(',')
                    .append(csvNum(p.memUsedGb())).append(',')
                    .append(csvNum(p.appCpuPct())).append(',')
                    .append(csvNum(p.appPssMb())).append(',')
                    .append(csvNum(p.netRxKbps())).append(',')
                    .append(csvNum(p.netTxKbps())).append(',')
                    .append(p.peakCoreMhz()).append(',')
                    .append(p.bigClusterMhz()).append(',')
                    .append(p.littleClusterMhz()).append(',')
                    .append(p.throttled() ? 1 : 0).append(',')
                    .append(p.jankCount()).append(',')
                    .append(p.bigJankCount()).append('\n');
        }
        Files.writeString(targetFile, sb.toString(), StandardCharsets.UTF_8);
        return targetFile;
    }

    public static Path exportHtml(PerfSession session, Path targetFile) throws IOException {
        if (targetFile.getParent() != null) {
            Files.createDirectories(targetFile.getParent());
        }
        PerfAnalytics.PerfSummary sum = PerfAnalytics.summarize(session);
        String jsonPayload = PerfReportStore.toJson(session).replace("</", "<\\/");

        String html = """
                <!DOCTYPE html>
                <html lang="zh-CN" data-theme="dark">
                <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <title>__TITLE__ — UniLink Studio 专业性能评测报告</title>
                <style>
                :root{--bg:#0a0b0f;--card:#11131b;--border:#1e2330;--text:#f8fafc;--sub:#8a94a6;--muted:#647087;--indigo:#6366f1;--emerald:#10b981;--amber:#f59e0b;--coral:#f97316;--red:#ef4444;--cyan:#38bdf8;--violet:#a78bfa;}
                [data-theme="light"]{--bg:#f5f7fb;--card:#ffffff;--border:#e2e8f0;--text:#0f172a;--sub:#475569;--muted:#64748b;}
                *{box-sizing:border-box;margin:0;padding:0}
                body{background:var(--bg);color:var(--text);font-family:-apple-system,BlinkMacSystemFont,"SF Pro Display","PingFang SC","Microsoft YaHei UI",sans-serif;line-height:1.5;padding:24px;}
                .wrap{max-width:1280px;margin:0 auto;}
                .head{display:flex;justify-content:space-between;align-items:flex-start;gap:16px;flex-wrap:wrap;margin-bottom:18px;}
                .brand{font-size:12px;letter-spacing:.08em;color:var(--indigo);font-weight:700;text-transform:uppercase;margin-bottom:4px;}
                h1{font-size:26px;font-weight:800;}
                .meta{color:var(--sub);font-size:13px;margin-top:4px;}
                .actions{display:flex;gap:10px;align-items:center;}
                .grade{font-size:28px;font-weight:900;padding:6px 18px;border-radius:14px;background:linear-gradient(135deg,rgba(99,102,241,.24),rgba(16,185,129,.22));border:1px solid rgba(129,140,248,.4);color:#a5b4fc;}
                .btn{background:var(--card);color:var(--text);border:1px solid var(--border);border-radius:10px;padding:8px 14px;font-size:12.5px;font-weight:600;cursor:pointer;}
                .btn:hover{border-color:var(--indigo);}
                .verdict{background:rgba(99,102,241,.10);border:1px solid rgba(99,102,241,.26);border-radius:12px;padding:11px 16px;font-size:13.5px;color:var(--text);margin-bottom:18px;}
                .kpi-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(230px,1fr));gap:12px;margin-bottom:18px;}
                .card{background:var(--card);border:1px solid var(--border);border-radius:16px;padding:16px 18px;}
                .kpi-lbl{font-size:12px;color:var(--sub);font-weight:600;}
                .kpi-val{font-size:26px;font-weight:800;margin:4px 0;font-variant-numeric:tabular-nums;}
                .kpi-sub{font-size:12px;color:var(--muted);}
                .chart-card{margin-bottom:16px;}
                .chart-head{display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;flex-wrap:wrap;gap:8px;}
                .chart-title{font-size:14px;font-weight:700;}
                .legend{display:flex;gap:14px;font-size:12px;color:var(--sub);flex-wrap:wrap;}
                .dot{display:inline-block;width:9px;height:9px;border-radius:3px;margin-right:5px;vertical-align:middle;}
                canvas{width:100%;height:230px;display:block;cursor:crosshair;}
                .readout{font-family:"SF Mono",Menlo,Consolas,monospace;font-size:12px;color:var(--sub);margin-top:8px;min-height:18px;}
                .markers-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(220px,1fr));gap:12px;margin-top:12px;}
                .mk-card{background:var(--bg);border:1px solid var(--border);border-radius:12px;padding:10px;}
                .mk-card img{width:100%;border-radius:8px;margin-top:8px;cursor:pointer;max-height:220px;object-fit:contain;background:#000;}
                .pill{display:inline-block;font-size:11px;font-weight:700;padding:2px 8px;border-radius:6px;margin-right:6px;}
                .p-jank{background:rgba(239,68,68,.18);color:#f87171;}
                .p-throt{background:rgba(245,158,11,.18);color:#fbbf24;}
                .p-tag{background:rgba(99,102,241,.2);color:#a5b4fc;}
                .modal{display:none;position:fixed;inset:0;background:rgba(0,0,0,.85);z-index:99;align-items:center;justify-content:center;padding:24px;}
                .modal img{max-width:92vw;max-height:90vh;border-radius:12px;}
                footer{text-align:center;color:var(--muted);font-size:12px;margin-top:26px;}
                </style>
                </head>
                <body>
                <div class="wrap">
                  <div class="head">
                    <div>
                      <div class="brand">UniLink Studio · Pro Benchmark Report</div>
                      <h1>__TITLE__</h1>
                      <div class="meta">__META__</div>
                    </div>
                    <div class="actions">
                      <button class="btn" id="resetZoomBtn">重置缩放</button>
                      <button class="btn" id="themeBtn">切换明/暗主题</button>
                      <div class="grade">__GRADE__</div>
                    </div>
                  </div>
                  <div class="verdict">📊 <strong>综合诊断：</strong>__VERDICT__</div>
                  <div class="kpi-grid">
                    <div class="card"><div class="kpi-lbl">平均帧率 (Avg FPS)</div><div class="kpi-val" style="color:var(--emerald)">__AVG_FPS__</div><div class="kpi-sub">最低 __MIN_FPS__ · 最高 __MAX_FPS__ · 稳帧分 __STAB__</div></div>
                    <div class="card"><div class="kpi-lbl">1% Low / 0.1% Low</div><div class="kpi-val" style="color:var(--cyan)">__LOW1__</div><div class="kpi-sub">0.1% Low: __LOW01__ · 均帧耗时 __FT_AVG__ ms</div></div>
                    <div class="card"><div class="kpi-lbl">卡顿统计 (Jank / BigJank)</div><div class="kpi-val" style="color:var(--coral)">__JANK__</div><div class="kpi-sub">卡顿率 __STUTTER__% · P99 帧耗时 __FT_P99__ ms</div></div>
                    <div class="card"><div class="kpi-lbl">实时功耗 & 能效比</div><div class="kpi-val" style="color:var(--amber)">__POWER__</div><div class="kpi-sub">峰值 __PEAK_POWER__ · 能效 __EFF__ FPS/W</div></div>
                    <div class="card"><div class="kpi-lbl">核心温度 & 温控降频</div><div class="kpi-val" style="color:var(--red)">__TEMP__</div><div class="kpi-sub">电池峰值 __BATT_TEMP__ · 降频占比 __THROT_PCT__%</div></div>
                    <div class="card"><div class="kpi-lbl">估算能耗 & 掉电</div><div class="kpi-val">__ENERGY__</div><div class="kpi-sub">约 __ENERGY_WH__ Wh · 测试掉电 __BATT_DROP__%</div></div>
                    <div class="card"><div class="kpi-lbl">CPU / GPU 平均占用</div><div class="kpi-val" style="color:var(--violet)">__CPUGPU__</div><div class="kpi-sub">CPU 峰值 __CPU_PEAK__% · GPU 峰值 __GPU_PEAK__%</div></div>
                    <div class="card"><div class="kpi-lbl">应用内存 (PSS) & 网络</div><div class="kpi-val">__PSS__</div><div class="kpi-sub">下行 __NET_RX__ MB · 上行 __NET_TX__ MB</div></div>
                  </div>
                  <div class="card chart-card">
                    <div class="chart-head"><div class="chart-title">1. 流畅度与帧耗时曲线（拖动局部放大 · 悬停三图联动）</div><div class="legend"><span><i class="dot" style="background:#10b981"></i>FPS</span><span><i class="dot" style="background:#f97316"></i>FrameTime (ms)</span></div></div>
                    <canvas id="cFps"></canvas><div class="readout" id="rFps">悬停曲线查看任意时刻精确数据…</div>
                  </div>
                  <div class="card chart-card">
                    <div class="chart-head"><div class="chart-title">2. 功耗与温度曲线</div><div class="legend"><span><i class="dot" style="background:#f59e0b"></i>功耗 (W)</span><span><i class="dot" style="background:#ef4444"></i>CPU 核心温 (°C)</span><span><i class="dot" style="background:#a78bfa"></i>电池温 (°C)</span></div></div>
                    <canvas id="cPwr"></canvas><div class="readout" id="rPwr"></div>
                  </div>
                  <div class="card chart-card">
                    <div class="chart-head"><div class="chart-title">3. CPU / GPU 占用与大核频率曲线</div><div class="legend"><span><i class="dot" style="background:#6366f1"></i>CPU 负载 (%)</span><span><i class="dot" style="background:#38bdf8"></i>GPU 负载 (%)</span><span><i class="dot" style="background:#ec4899"></i>峰值核频 (GHz×30)</span></div></div>
                    <canvas id="cCpu"></canvas><div class="readout" id="rCpu"></div>
                  </div>
                  <div class="card" id="markersSection" style="display:none;">
                    <div class="chart-title">时间轴事件节点与卡顿抓拍</div>
                    <div class="markers-grid" id="markersGrid"></div>
                  </div>
                  <footer>Generated offline by UniLink Studio · Apache-2.0 Open Source</footer>
                </div>
                <div class="modal" id="imgModal" onclick="this.style.display='none'"><img id="modalImg"></div>
                <script>
                const DATA = __JSON__;
                const S = DATA.samples || [];
                const MK = DATA.markers || [];
                let zoom = [0, Math.max(1, S.length - 1)], hoverIdx = -1, dragStart = null;
                document.getElementById('themeBtn').onclick = () => {
                  const r = document.documentElement;
                  r.setAttribute('data-theme', r.getAttribute('data-theme') === 'dark' ? 'light' : 'dark');
                  drawAll();
                };
                document.getElementById('resetZoomBtn').onclick = () => { zoom = [0, Math.max(1, S.length - 1)]; drawAll(); };
                function val(row, idx) { const v = row[idx]; return (v === null || v === undefined || v < 0) ? null : v; }
                function drawChart(canvasId, series, maxOverride) {
                  const cv = document.getElementById(canvasId);
                  const dpr = window.devicePixelRatio || 1;
                  const rect = cv.getBoundingClientRect();
                  cv.width = Math.max(300, rect.width * dpr);
                  cv.height = Math.max(180, rect.height * dpr);
                  const ctx = cv.getContext('2d');
                  ctx.scale(dpr, dpr);
                  const W = rect.width, H = rect.height, padL = 42, padR = 14, padT = 18, padB = 26;
                  const pW = W - padL - padR, pH = H - padT - padB;
                  const dark = document.documentElement.getAttribute('data-theme') === 'dark';
                  ctx.clearRect(0, 0, W, H);
                  const slice = S.slice(zoom[0], zoom[1] + 1);
                  if (slice.length < 2) return;
                  let maxY = maxOverride || 10;
                  if (!maxOverride) {
                    slice.forEach(r => series.forEach(s => { const v = s.get(r); if (v !== null && v > maxY) maxY = v * 1.15; }));
                    maxY = Math.ceil(maxY / 10) * 10;
                  }
                  ctx.strokeStyle = dark ? '#1d2230' : '#e5e9f2';
                  ctx.fillStyle = dark ? '#647087' : '#64748b';
                  ctx.font = '11px SF Mono,Menlo,Consolas,monospace';
                  for (let i = 0; i <= 4; i++) {
                    const y = padT + pH * (1 - i / 4);
                    ctx.beginPath(); ctx.moveTo(padL, y); ctx.lineTo(padL + pW, y); ctx.stroke();
                    ctx.fillText(Math.round(maxY * i / 4), 4, y + 4);
                  }
                  const t0 = slice[0][0], t1 = Math.max(t0 + 0.1, slice[slice.length - 1][0]);
                  for (let i = 0; i <= 4; i++) {
                    const x = padL + pW * i / 4;
                    const sec = t0 + (t1 - t0) * i / 4;
                    ctx.fillText(sec.toFixed(0) + 's', Math.min(W - 36, Math.max(padL, x - 12)), H - 6);
                  }
                  // Draw markers
                  MK.forEach(m => {
                    if (m.offsetSec < t0 || m.offsetSec > t1) return;
                    const x = padL + ((m.offsetSec - t0) / (t1 - t0)) * pW;
                    ctx.save(); ctx.setLineDash([3, 4]);
                    ctx.strokeStyle = m.type === 'BIG_JANK' ? '#ef4444' : (m.type === 'THROTTLE' ? '#f59e0b' : '#6366f1');
                    ctx.beginPath(); ctx.moveTo(x, padT); ctx.lineTo(x, padT + pH); ctx.stroke();
                    ctx.restore();
                  });
                  // Draw series
                  series.forEach(s => {
                    const pts = [];
                    slice.forEach((r, i) => {
                      const v = s.get(r);
                      if (v === null) return;
                      const x = padL + (i / Math.max(1, slice.length - 1)) * pW;
                      const y = padT + pH * (1 - Math.min(1, Math.max(0, v / maxY)));
                      pts.push([x, y]);
                    });
                    if (pts.length < 2) return;
                    const grad = ctx.createLinearGradient(0, padT, 0, padT + pH);
                    grad.addColorStop(0, s.color + '44'); grad.addColorStop(1, s.color + '00');
                    ctx.fillStyle = grad;
                    ctx.beginPath(); ctx.moveTo(pts[0][0], padT + pH);
                    pts.forEach(p => ctx.lineTo(p[0], p[1]));
                    ctx.lineTo(pts[pts.length - 1][0], padT + pH); ctx.closePath(); ctx.fill();
                    ctx.strokeStyle = s.color; ctx.lineWidth = 2;
                    ctx.beginPath(); pts.forEach((p, i) => i ? ctx.lineTo(p[0], p[1]) : ctx.moveTo(p[0], p[1])); ctx.stroke();
                  });
                  if (hoverIdx >= zoom[0] && hoverIdx <= zoom[1]) {
                    const rel = hoverIdx - zoom[0];
                    const hx = padL + (rel / Math.max(1, slice.length - 1)) * pW;
                    ctx.save(); ctx.setLineDash([2, 3]);
                    ctx.strokeStyle = dark ? '#94a3b8' : '#475569';
                    ctx.beginPath(); ctx.moveTo(hx, padT); ctx.lineTo(hx, padT + pH); ctx.stroke();
                    ctx.restore();
                  }
                }
                function drawAll() {
                  drawChart('cFps', [
                    { color: '#10b981', get: r => val(r, 1) },
                    { color: '#f97316', get: r => val(r, 2) }
                  ], null);
                  drawChart('cPwr', [
                    { color: '#f59e0b', get: r => r[9] === null ? null : r[9] },
                    { color: '#ef4444', get: r => r[7] === null ? null : r[7] },
                    { color: '#a78bfa', get: r => r[8] === null ? null : r[8] }
                  ], null);
                  drawChart('cCpu', [
                    { color: '#6366f1', get: r => r[4] },
                    { color: '#38bdf8', get: r => val(r, 5) },
                    { color: '#ec4899', get: r => r[15] > 0 ? (r[15] / 1000) * 30 : null }
                  ], 100);
                  if (hoverIdx >= 0 && hoverIdx < S.length) {
                    const r = S[hoverIdx];
                    document.getElementById('rFps').textContent = `T=${r[0]}s · FPS: ${r[1]>=0?r[1]:'—'} · 帧耗时: ${r[2]>=0?r[2]+'ms':'—'} · Jank: ${r[19]} / BigJank: ${r[20]}`;
                    document.getElementById('rPwr').textContent = `T=${r[0]}s · 功耗: ${r[9]!==null?r[9].toFixed(2)+'W':'—'} · 核心温: ${r[7]!==null?r[7].toFixed(1)+'°C':'—'} · 电池温: ${r[8]!==null?r[8].toFixed(1)+'°C':'—'}`;
                    document.getElementById('rCpu').textContent = `T=${r[0]}s · CPU: ${r[4].toFixed(1)}% · GPU: ${r[5]>=0?r[5].toFixed(1)+'%':'—'} · 峰值主频: ${(r[15]/1000).toFixed(2)}GHz · PSS: ${r[12]>0?r[12].toFixed(0)+'MB':'—'}`;
                  }
                }
                ['cFps','cPwr','cCpu'].forEach(id => {
                  const cv = document.getElementById(id);
                  cv.addEventListener('mousemove', e => {
                    const rect = cv.getBoundingClientRect();
                    const frac = Math.min(1, Math.max(0, (e.clientX - rect.left - 42) / Math.max(1, rect.width - 56)));
                    hoverIdx = zoom[0] + Math.round(frac * (zoom[1] - zoom[0]));
                    drawAll();
                  });
                  cv.addEventListener('mousedown', e => { dragStart = hoverIdx; });
                  cv.addEventListener('mouseup', () => {
                    if (dragStart !== null && Math.abs(hoverIdx - dragStart) >= 4) {
                      zoom = [Math.min(dragStart, hoverIdx), Math.max(dragStart, hoverIdx)];
                      drawAll();
                    }
                    dragStart = null;
                  });
                });
                if (MK.length > 0) {
                  document.getElementById('markersSection').style.display = 'block';
                  const g = document.getElementById('markersGrid');
                  MK.forEach(m => {
                    const div = document.createElement('div');
                    div.className = 'mk-card';
                    const cls = m.type === 'BIG_JANK' ? 'p-jank' : (m.type === 'THROTTLE' ? 'p-throt' : 'p-tag');
                    div.innerHTML = `<div><span class="pill ${cls}">${m.type}</span><strong>${m.offsetSec.toFixed(1)}s</strong></div>`
                      + `<div style="margin-top:4px;font-weight:700;font-size:13px;">${m.label}</div>`
                      + `<div style="font-size:11.5px;color:var(--sub);">${m.detail||''}</div>`;
                    if (m.img) {
                      const img = document.createElement('img');
                      img.src = 'data:image/jpeg;base64,' + m.img;
                      img.onclick = () => { document.getElementById('modalImg').src = img.src; document.getElementById('imgModal').style.display = 'flex'; };
                      div.appendChild(img);
                    }
                    g.appendChild(div);
                  });
                }
                window.addEventListener('resize', drawAll);
                drawAll();
                </script>
                </body>
                </html>
                """
                .replace("__TITLE__", htmlEscape(session.title()))
                .replace("__META__", htmlEscape(session.deviceName() + " · " + session.socInfo()
                        + (session.targetPackage().isEmpty() ? "" : " · 目标应用: " + session.targetPackage())
                        + " · 时长 " + formatDuration(sum.durationSec())
                        + " · 电芯倍率 ×" + formatShort(session.powerMultiplier())
                        + " · " + session.formattedStartTime()))
                .replace("__GRADE__", htmlEscape(sum.grade()))
                .replace("__VERDICT__", htmlEscape(sum.verdict()))
                .replace("__AVG_FPS__", fmtUnit(sum.avgFps(), " FPS"))
                .replace("__MIN_FPS__", fmt(sum.minFps()))
                .replace("__MAX_FPS__", fmt(sum.maxFps()))
                .replace("__STAB__", fmt(sum.stabilityScore()))
                .replace("__LOW1__", fmtUnit(sum.fps1PercentLow(), " FPS"))
                .replace("__LOW01__", fmtUnit(sum.fps01PercentLow(), " FPS"))
                .replace("__FT_AVG__", fmt(sum.avgFrameTimeMs()))
                .replace("__JANK__", sum.jankCount() + " / " + sum.bigJankCount())
                .replace("__STUTTER__", fmt(sum.stutterRatePercent()))
                .replace("__FT_P99__", fmt(sum.p99FrameTimeMs()))
                .replace("__POWER__", fmtUnit(sum.avgPowerWatts(), " W"))
                .replace("__PEAK_POWER__", fmtUnit(sum.peakPowerWatts(), " W"))
                .replace("__EFF__", fmt(sum.fpsPerWatt()))
                .replace("__TEMP__", fmtUnit(sum.peakCpuTempC(), "°C"))
                .replace("__BATT_TEMP__", fmtUnit(sum.peakBattTempC(), "°C"))
                .replace("__THROT_PCT__", fmt(sum.throttleTimePercent()))
                .replace("__ENERGY__", fmtUnit(sum.estimatedEnergyMah(), " mAh"))
                .replace("__ENERGY_WH__", fmt(sum.estimatedEnergyWh()))
                .replace("__BATT_DROP__", String.valueOf(sum.batteryDropPercent()))
                .replace("__CPUGPU__", fmt(sum.avgCpuPct()) + "% / " + fmt(sum.avgGpuPct()) + "%")
                .replace("__CPU_PEAK__", fmt(sum.peakCpuPct()))
                .replace("__GPU_PEAK__", fmt(sum.peakGpuPct()))
                .replace("__PSS__", fmtUnit(sum.peakAppPssMb(), " MB"))
                .replace("__NET_RX__", fmt(sum.totalNetRxMb()))
                .replace("__NET_TX__", fmt(sum.totalNetTxMb()))
                .replace("__JSON__", jsonPayload);

        Files.writeString(targetFile, html, StandardCharsets.UTF_8);
        return targetFile;
    }

    public static Path exportCompareHtml(PerfSession a, PerfSession b, Path targetFile) throws IOException {
        if (targetFile.getParent() != null) {
            Files.createDirectories(targetFile.getParent());
        }
        PerfAnalytics.CompareResult cmp = PerfAnalytics.compare(a, b);
        StringBuilder rows = new StringBuilder();
        for (PerfAnalytics.MetricDelta d : cmp.deltas()) {
            String badgeStyle = Double.isNaN(d.delta()) || Math.abs(d.delta()) < 0.05
                    ? "background:rgba(148,163,184,.15);color:#94a3b8;"
                    : (d.improved()
                            ? "background:rgba(16,185,129,.18);color:#34d399;"
                            : "background:rgba(239,68,68,.18);color:#f87171;");
            rows.append("<tr><td>").append(htmlEscape(d.metricName())).append("</td>")
                    .append("<td class='num'>").append(fmt(d.valueA())).append(htmlEscape(d.unit())).append("</td>")
                    .append("<td class='num'>").append(fmt(d.valueB())).append(htmlEscape(d.unit())).append("</td>")
                    .append("<td><span class='pill' style='").append(badgeStyle).append("'>")
                    .append(htmlEscape(d.formattedDelta())).append("</span></td></tr>\n");
        }
        String jsonA = PerfReportStore.toJson(a).replace("</", "<\\/");
        String jsonB = PerfReportStore.toJson(b).replace("</", "<\\/");

        String html = """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                <meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                <title>A/B 性能对比报告 — UniLink Studio</title>
                <style>
                body{background:#0a0b0f;color:#f8fafc;font-family:-apple-system,BlinkMacSystemFont,"SF Pro Display","PingFang SC","Microsoft YaHei UI",sans-serif;padding:24px;}
                .wrap{max-width:1180px;margin:0 auto;}
                .card{background:#11131b;border:1px solid #1e2330;border-radius:16px;padding:18px 20px;margin-bottom:16px;}
                h1{font-size:24px;font-weight:800;margin-bottom:6px;}
                .sub{color:#8a94a6;font-size:13px;}
                .verdict{background:rgba(99,102,241,.12);border:1px solid rgba(99,102,241,.3);border-radius:12px;padding:11px 16px;margin:14px 0 18px;font-size:13.5px;}
                table{width:100%;border-collapse:collapse;}
                th,td{text-align:left;padding:10px 12px;border-bottom:1px solid #1b2030;font-size:13px;}
                th{color:#8a94a6;font-weight:700;font-size:12px;}
                .num{font-family:"SF Mono",Menlo,Consolas,monospace;font-weight:700;}
                .pill{display:inline-block;padding:3px 10px;border-radius:99px;font-size:12px;font-weight:700;font-family:"SF Mono",Menlo,monospace;}
                canvas{width:100%;height:220px;display:block;}
                .legend{display:flex;gap:16px;font-size:12.5px;color:#8a94a6;margin-bottom:8px;}
                .dot{display:inline-block;width:10px;height:10px;border-radius:3px;margin-right:6px;}
                </style>
                </head>
                <body>
                <div class="wrap">
                  <h1>A/B 性能横向对比报告</h1>
                  <div class="sub">基线 A：__TITLE_A__ &nbsp; VS &nbsp; 对比 B：__TITLE_B__</div>
                  <div class="verdict">🏆 __HEADLINE__</div>
                  <div class="card">
                    <table><thead><tr><th>核心指标</th><th>基线 A (__GRADE_A__)</th><th>对比 B (__GRADE_B__)</th><th>变化幅度 (B - A)</th></tr></thead>
                    <tbody>__ROWS__</tbody></table>
                  </div>
                  <div class="card">
                    <div class="legend"><span><i class="dot" style="background:#6366f1"></i>基线 A · FPS</span><span><i class="dot" style="background:#10b981"></i>对比 B · FPS</span></div>
                    <canvas id="cmpFps"></canvas>
                  </div>
                  <div class="card">
                    <div class="legend"><span><i class="dot" style="background:#6366f1"></i>基线 A · 功耗 (W)</span><span><i class="dot" style="background:#f97316"></i>对比 B · 功耗 (W)</span></div>
                    <canvas id="cmpPwr"></canvas>
                  </div>
                </div>
                <script>
                const A = __JSON_A__, B = __JSON_B__;
                function drawOverlay(id, colIdx, colorA, colorB) {
                  const cv = document.getElementById(id), dpr = window.devicePixelRatio || 1, r = cv.getBoundingClientRect();
                  cv.width = Math.max(300, r.width * dpr); cv.height = Math.max(180, r.height * dpr);
                  const ctx = cv.getContext('2d'); ctx.scale(dpr, dpr);
                  const W = r.width, H = r.height, padL = 40, padR = 14, padT = 16, padB = 24, pW = W - padL - padR, pH = H - padT - padB;
                  const sA = A.samples || [], sB = B.samples || [];
                  let maxY = 10;
                  [...sA, ...sB].forEach(x => { if (x[colIdx] !== null && x[colIdx] > maxY) maxY = x[colIdx] * 1.15; });
                  maxY = Math.ceil(maxY / 10) * 10;
                  ctx.strokeStyle = '#1d2230'; ctx.fillStyle = '#647087'; ctx.font = '11px SF Mono,monospace';
                  for (let i = 0; i <= 4; i++) {
                    const y = padT + pH * (1 - i / 4);
                    ctx.beginPath(); ctx.moveTo(padL, y); ctx.lineTo(padL + pW, y); ctx.stroke();
                    ctx.fillText(Math.round(maxY * i / 4), 4, y + 4);
                  }
                  [[sA, colorA], [sB, colorB]].forEach(([arr, col]) => {
                    if (arr.length < 2) return;
                    ctx.strokeStyle = col; ctx.lineWidth = 2.2; ctx.beginPath();
                    let started = false;
                    arr.forEach((row, i) => {
                      const v = row[colIdx]; if (v === null || v < 0) return;
                      const x = padL + (i / Math.max(1, arr.length - 1)) * pW;
                      const y = padT + pH * (1 - Math.min(1, v / maxY));
                      if (!started) { ctx.moveTo(x, y); started = true; } else ctx.lineTo(x, y);
                    });
                    ctx.stroke();
                  });
                }
                function render(){ drawOverlay('cmpFps', 1, '#6366f1', '#10b981'); drawOverlay('cmpPwr', 9, '#6366f1', '#f97316'); }
                window.addEventListener('resize', render); render();
                </script>
                </body></html>
                """
                .replace("__TITLE_A__", htmlEscape(a.title()))
                .replace("__TITLE_B__", htmlEscape(b.title()))
                .replace("__GRADE_A__", htmlEscape(cmp.summaryA().grade()))
                .replace("__GRADE_B__", htmlEscape(cmp.summaryB().grade()))
                .replace("__HEADLINE__", htmlEscape(cmp.headlineVerdict()))
                .replace("__ROWS__", rows.toString())
                .replace("__JSON_A__", jsonA)
                .replace("__JSON_B__", jsonB);

        Files.writeString(targetFile, html, StandardCharsets.UTF_8);
        return targetFile;
    }

    /**
     * 生成一图流 Orion 高清评测长图（PNG, 1200×920），无 JavaFX 线程依赖，适合分享至酷安/微信群。
     */
    public static Path exportSummaryPng(PerfSession session, Path targetFile) throws IOException {
        if (targetFile.getParent() != null) {
            Files.createDirectories(targetFile.getParent());
        }
        PerfAnalytics.PerfSummary sum = PerfAnalytics.summarize(session);
        int W = 1200, H = 920;
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            String fontFamily = pickCjkFont();

            // 1. 深空曜石黑底板
            g.setColor(new Color(0x0A, 0x0B, 0x0F));
            g.fillRect(0, 0, W, H);

            // 顶部细微流光晕
            g.setPaint(new GradientPaint(0, 0, new Color(99, 102, 241, 34), W, 180, new Color(10, 11, 15, 0)));
            g.fillRect(0, 0, W, 180);

            // 2. 顶部 Header + Grade 徽章
            g.setFont(new Font(fontFamily, Font.BOLD, 13));
            g.setColor(new Color(0x81, 0x8C, 0xF8));
            g.drawString("UNILINK STUDIO · PRO BENCHMARK REPORT", 44, 48);

            g.setFont(new Font(fontFamily, Font.BOLD, 30));
            g.setColor(new Color(0xF8, 0xFA, 0xFC));
            g.drawString(truncate(session.title(), 34), 44, 88);

            g.setFont(new Font(fontFamily, Font.PLAIN, 15));
            g.setColor(new Color(0x8A, 0x94, 0xA6));
            String meta = session.deviceName() + "  ·  " + session.socInfo()
                    + "  ·  时长 " + formatDuration(sum.durationSec())
                    + "  ·  " + session.formattedStartTime();
            g.drawString(truncate(meta, 82), 44, 116);

            // Grade 徽章
            RoundRectangle2D gradeBox = new RoundRectangle2D.Double(W - 144, 38, 100, 74, 18, 18);
            g.setPaint(new GradientPaint(W - 144, 38, new Color(99, 102, 241, 70), W - 44, 112, new Color(16, 185, 129, 60)));
            g.fill(gradeBox);
            g.setColor(new Color(129, 140, 248, 130));
            g.setStroke(new BasicStroke(1.5f));
            g.draw(gradeBox);
            g.setFont(new Font(fontFamily, Font.BOLD, 34));
            g.setColor(new Color(0xE0, 0xE7, 0xFF));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(sum.grade(), W - 94 - fm.stringWidth(sum.grade()) / 2, 87);

            // 综合诊断横幅
            RoundRectangle2D verdictBox = new RoundRectangle2D.Double(44, 136, W - 88, 44, 12, 12);
            g.setColor(new Color(99, 102, 241, 28));
            g.fill(verdictBox);
            g.setColor(new Color(99, 102, 241, 75));
            g.draw(verdictBox);
            g.setFont(new Font(fontFamily, Font.BOLD, 14));
            g.setColor(new Color(0xE2, 0xE8, 0xF0));
            g.drawString("综合诊断：" + truncate(sum.verdict(), 74), 62, 163);

            // 3. 6 张 Bento KPI 卡片 (3x2)
            String[][] kpis = {
                    {"平均帧率 (Avg FPS)", fmtUnit(sum.avgFps(), " FPS"), "稳帧评分 " + fmt(sum.stabilityScore()) + " / 100", "#10B981"},
                    {"1% Low 帧率", fmtUnit(sum.fps1PercentLow(), " FPS"), "0.1% Low " + fmtUnit(sum.fps01PercentLow(), " FPS") + " · 均耗时 " + fmt(sum.avgFrameTimeMs()) + "ms", "#38BDF8"},
                    {"卡顿 (Jank / BigJank)", sum.jankCount() + " / " + sum.bigJankCount(), "卡顿率 " + fmt(sum.stutterRatePercent()) + "% · P99 " + fmt(sum.p99FrameTimeMs()) + "ms", "#F97316"},
                    {"平均功耗 & 能效", fmtUnit(sum.avgPowerWatts(), " W"), "峰值 " + fmtUnit(sum.peakPowerWatts(), " W") + " · 能效 " + fmt(sum.fpsPerWatt()) + " FPS/W", "#F59E0B"},
                    {"核心温度 & 降频", fmtUnit(sum.peakCpuTempC(), "°C"), "电池峰值 " + fmtUnit(sum.peakBattTempC(), "°C") + " · 降频 " + fmt(sum.throttleTimePercent()) + "%", "#EF4444"},
                    {"CPU/GPU · 应用内存", fmt(sum.avgCpuPct()) + "% / " + fmt(sum.avgGpuPct()) + "%", "应用峰值 PSS " + fmtUnit(sum.peakAppPssMb(), " MB") + " · 耗电 " + fmtUnit(sum.estimatedEnergyMah(), " mAh"), "#A78BFA"}
            };
            int cardW = (W - 88 - 28) / 3;
            int cardH = 108;
            for (int i = 0; i < 6; i++) {
                int cx = 44 + (i % 3) * (cardW + 14);
                int cy = 198 + (i / 3) * (cardH + 14);
                drawPngCard(g, cx, cy, cardW, cardH);
                g.setFont(new Font(fontFamily, Font.BOLD, 13));
                g.setColor(new Color(0x8A, 0x94, 0xA6));
                g.drawString(kpis[i][0], cx + 18, cy + 28);

                g.setFont(new Font(fontFamily, Font.BOLD, 30));
                g.setColor(Color.decode(kpis[i][3]));
                g.drawString(kpis[i][1], cx + 18, cy + 68);

                g.setFont(new Font(fontFamily, Font.PLAIN, 12));
                g.setColor(new Color(0x6B, 0x76, 0x8B));
                g.drawString(truncate(kpis[i][2], 36), cx + 18, cy + 93);
            }

            // 4. 全宽 Orion 流光曲线图卡（FPS + 功耗 + 核心温度）
            int chartX = 44, chartY = 446, chartW = W - 88, chartH = 408;
            drawPngCard(g, chartX, chartY, chartW, chartH);

            g.setFont(new Font(fontFamily, Font.BOLD, 16));
            g.setColor(new Color(0xF8, 0xFA, 0xFC));
            g.drawString("全时程性能遥测曲线（FPS / 核心温度 / 功耗）", chartX + 22, chartY + 34);

            // 图例
            drawPngLegend(g, fontFamily, chartX + chartW - 360, chartY + 29, new Color(0x10, 0xB9, 0x81), "FPS");
            drawPngLegend(g, fontFamily, chartX + chartW - 280, chartY + 29, new Color(0xF9, 0x73, 0x16), "核心温度 (°C)");
            drawPngLegend(g, fontFamily, chartX + chartW - 140, chartY + 29, new Color(0x81, 0x8C, 0xF8), "CPU 负载 (%)");

            int px = chartX + 54, py = chartY + 60, pw = chartW - 84, ph = chartH - 104;
            g.setStroke(new BasicStroke(1f));
            g.setFont(new Font(fontFamily, Font.PLAIN, 11));
            for (int i = 0; i <= 4; i++) {
                int gy = py + (int) (ph * (1.0 - i / 4.0));
                g.setColor(new Color(0x1D, 0x22, 0x30));
                g.drawLine(px, gy, px + pw, gy);
                g.setColor(new Color(0x64, 0x70, 0x87));
                g.drawString(String.valueOf(i * 30), px - 36, gy + 4);
            }

            List<PerfSession.SamplePoint> pts = session.samples();
            if (pts.size() >= 2) {
                double maxFpsAxis = Math.max(60.0, Double.isNaN(sum.maxFps()) ? 120.0 : Math.ceil(sum.maxFps() / 30.0) * 30.0);
                drawPngSeries(g, pts, px, py, pw, ph, p -> p.cpuPct(), 100.0, new Color(0x81, 0x8C, 0xF8));
                drawPngSeries(g, pts, px, py, pw, ph, p -> p.cpuTempC(), 85.0, new Color(0xF9, 0x73, 0x16));
                drawPngSeries(g, pts, px, py, pw, ph, p -> p.fps() > 0 ? p.fps() : Double.NaN, maxFpsAxis, new Color(0x10, 0xB9, 0x81));

                g.setColor(new Color(0x64, 0x70, 0x87));
                double dur = Math.max(1.0, sum.durationSec());
                for (int i = 0; i <= 4; i++) {
                    int tx = px + (int) (pw * i / 4.0);
                    g.drawString(String.format("%.0fs", dur * i / 4.0), tx - 10, py + ph + 24);
                }
            }

            // 5. 页脚水印
            g.setFont(new Font(fontFamily, Font.PLAIN, 12));
            g.setColor(new Color(0x52, 0x5E, 0x75));
            g.drawString("Generated by UniLink Studio · 跨平台无线远控与专业性能评测工作台", 44, H - 24);
        } finally {
            g.dispose();
        }
        ImageIO.write(img, "png", targetFile.toFile());
        return targetFile;
    }

    private static void drawPngCard(Graphics2D g, int x, int y, int w, int h) {
        RoundRectangle2D r = new RoundRectangle2D.Double(x, y, w, h, 16, 16);
        g.setColor(new Color(0x11, 0x13, 0x1B));
        g.fill(r);
        g.setColor(new Color(0x1E, 0x23, 0x30));
        g.setStroke(new BasicStroke(1.2f));
        g.draw(r);
    }

    private static void drawPngLegend(Graphics2D g, String fontFamily, int x, int y, Color c, String label) {
        g.setColor(c);
        g.fillRoundRect(x, y - 9, 10, 10, 3, 3);
        g.setColor(new Color(0x94, 0xA3, 0xB8));
        g.setFont(new Font(fontFamily, Font.PLAIN, 12));
        g.drawString(label, x + 15, y);
    }

    private static void drawPngSeries(Graphics2D g, List<PerfSession.SamplePoint> pts,
                                      int px, int py, int pw, int ph,
                                      java.util.function.ToDoubleFunction<PerfSession.SamplePoint> extractor,
                                      double maxY, Color color) {
        List<double[]> coords = new ArrayList<>();
        int n = pts.size();
        for (int i = 0; i < n; i++) {
            double v = extractor.applyAsDouble(pts.get(i));
            if (Double.isNaN(v) || v < 0) continue;
            double x = px + (i / (double) Math.max(1, n - 1)) * pw;
            double y = py + ph * (1.0 - Math.min(1.0, Math.max(0.0, v / maxY)));
            coords.add(new double[]{x, y});
        }
        if (coords.size() < 2) return;

        Path2D area = new Path2D.Double();
        area.moveTo(coords.get(0)[0], py + ph);
        for (double[] c : coords) area.lineTo(c[0], c[1]);
        area.lineTo(coords.get(coords.size() - 1)[0], py + ph);
        area.closePath();
        g.setPaint(new GradientPaint(0, py, new Color(color.getRed(), color.getGreen(), color.getBlue(), 68),
                0, py + ph, new Color(color.getRed(), color.getGreen(), color.getBlue(), 0)));
        g.fill(area);

        Path2D line = new Path2D.Double();
        line.moveTo(coords.get(0)[0], coords.get(0)[1]);
        for (int i = 1; i < coords.size(); i++) line.lineTo(coords.get(i)[0], coords.get(i)[1]);
        g.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 70));
        g.setStroke(new BasicStroke(5.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(line);
        g.setColor(color);
        g.setStroke(new BasicStroke(2.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(line);
    }

    private static String pickCjkFont() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) return "PingFang SC";
        if (os.contains("win")) return "Microsoft YaHei";
        return Font.SANS_SERIF;
    }

    private static String formatDuration(double sec) {
        int s = Math.max(0, (int) Math.round(sec));
        int m = s / 60;
        int r = s % 60;
        return m > 0 ? String.format("%d分%02d秒", m, r) : r + "秒";
    }

    private static String formatShort(double v) {
        return Math.abs(v - Math.rint(v)) < 0.01 ? String.format("%.0f", v) : String.format("%.1f", v);
    }

    private static String fmt(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "—" : String.format(Locale.US, "%.1f", v);
    }

    private static String fmtUnit(double v, String unit) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "—" : fmt(v) + unit;
    }

    private static String csvNum(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "" : String.valueOf(v);
    }

    private static String csvEscape(String s) {
        if (s == null) return "";
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private static String htmlEscape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }
}
