package com.hnscrcpy.lab;

import com.hnscrcpy.util.Platform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 玩机操作审计日志与一键回滚记录（持久化到 ~/.hnscrcpy/lab_history.tsv）。
 * 记录每一项 2 级 / 3 级修改及其对应的恢复命令，确保用户随时可一键撤销还原。
 */
public final class LabOperationLog {

    private static final Logger log = LoggerFactory.getLogger(LabOperationLog.class);
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    public record Entry(
            long timestampMs,
            String serial,
            String riskLevel,
            String title,
            String target,
            String undoCommand) {

        public String timeText() {
            return TIME_FMT.format(Instant.ofEpochMilli(timestampMs));
        }

        public boolean hasUndo() {
            return undoCommand != null && !undoCommand.isBlank();
        }
    }

    private final Path file;

    public LabOperationLog() {
        this(Platform.userHomeDir().resolve("lab_history.tsv"));
    }

    public LabOperationLog(Path file) {
        this.file = file;
    }

    public synchronized void record(String serial, String riskLevel, String title,
                                    String target, String undoCommand) {
        Entry e = new Entry(System.currentTimeMillis(),
                clean(serial), clean(riskLevel), clean(title), clean(target), clean(undoCommand));
        String line = e.timestampMs() + "\t" + e.serial() + "\t" + e.riskLevel()
                + "\t" + e.title() + "\t" + e.target() + "\t" + e.undoCommand() + "\n";
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(file, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            log.warn("write lab operation log failed: {}", ex.toString());
        }
    }

    public synchronized List<Entry> loadRecent(int limit) {
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            List<Entry> result = new ArrayList<>();
            for (int i = lines.size() - 1; i >= 0 && result.size() < limit; i--) {
                String line = lines.get(i);
                if (line.isBlank()) {
                    continue;
                }
                String[] p = line.split("\t", 6);
                if (p.length < 6) {
                    continue;
                }
                long ts = 0;
                try {
                    ts = Long.parseLong(p[0].trim());
                } catch (NumberFormatException ignored) {
                }
                result.add(new Entry(ts, p[1], p[2], p[3], p[4], p[5]));
            }
            return Collections.unmodifiableList(result);
        } catch (IOException e) {
            log.warn("read lab operation log failed: {}", e.toString());
            return List.of();
        }
    }

    public synchronized void clear() {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }
}
