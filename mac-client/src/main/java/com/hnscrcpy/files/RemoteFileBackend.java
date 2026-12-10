package com.hnscrcpy.files;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/**
 * 跨平台无线文件管理后端契约。
 */
public interface RemoteFileBackend extends AutoCloseable {

    record Bookmark(String label, String path) { }

    List<Bookmark> bookmarks();

    String defaultPath();

    List<RemoteFileEntry> list(String dirPath) throws IOException;

    void upload(Path localFile, String remoteDirPath) throws IOException;

    void download(RemoteFileEntry entry, Path localDestFile) throws IOException;

    void mkdir(String parentDir, String folderName) throws IOException;

    void delete(RemoteFileEntry entry) throws IOException;

    void rename(RemoteFileEntry entry, String newName) throws IOException;

    default boolean canNavigateUp(String currentPath) {
        return currentPath != null && currentPath.startsWith("/") && !"/".equals(currentPath);
    }

    default String parentPath(String currentPath) {
        if (currentPath == null || !currentPath.startsWith("/") || "/".equals(currentPath)) {
            return currentPath;
        }
        String trimmed = currentPath.endsWith("/") && currentPath.length() > 1
                ? currentPath.substring(0, currentPath.length() - 1) : currentPath;
        int idx = trimmed.lastIndexOf('/');
        return idx <= 0 ? "/" : trimmed.substring(0, idx);
    }

    /** 是否支持鸿蒙伴侣端一键唤醒与反向推送监听。 */
    default boolean supportsCompanionLaunch() {
        return false;
    }

    default void launchCompanion() {
    }

    default boolean isCompanionConnected() {
        return false;
    }

    default void setCompanionEventListener(Consumer<String> statusListener, Consumer<Path> incomingFileListener) {
    }

    default String backendSummary() {
        return "";
    }

    @Override
    default void close() {
    }
}
