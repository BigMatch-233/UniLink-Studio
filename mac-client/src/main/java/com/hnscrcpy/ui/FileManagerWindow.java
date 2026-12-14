package com.hnscrcpy.ui;

import com.hnscrcpy.device.AdbClient;
import com.hnscrcpy.device.DeviceInfo;
import com.hnscrcpy.device.HdcClient;
import com.hnscrcpy.util.AppConfig;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * UniLink Studio 独立 Orion 批量文件传输窗口（支持 Android 3 路并发文件夹递归读写 + 鸿蒙伴侣双向互传）。
 */
public final class FileManagerWindow {

    private final Stage stage = new Stage();
    private final DeviceInfo device;
    private final OrionFileHubPane hubPane;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private Runnable onClosed = () -> { };

    public FileManagerWindow(DeviceInfo device, HdcClient hdc, AdbClient adb, AppConfig config) {
        this.device = device;
        this.hubPane = new OrionFileHubPane(device, hdc, adb, config);
    }

    public void setOnClosed(Runnable onClosed) {
        this.onClosed = onClosed != null ? onClosed : () -> { };
    }

    public void open() {
        VBox root = new VBox(hubPane);
        root.setPadding(new Insets(14, 16, 12, 16));
        root.getStyleClass().add("wb-root");
        javafx.scene.layout.VBox.setVgrow(hubPane, javafx.scene.layout.Priority.ALWAYS);
        root.getStylesheets().setAll(WorkbenchStyles.stylesheetUrl(WorkbenchStyles.isDark()));

        WorkbenchStyles.addThemeListener(dark -> Platform.runLater(() -> {
            if (!closed.get()) {
                root.getStylesheets().setAll(WorkbenchStyles.stylesheetUrl(dark));
            }
        }));

        Scene scene = new Scene(root, 1080, 680);
        stage.setTitle("UniLink 批量文件传输 — [" + device.platform().label() + "] " + device.displayName());
        stage.getIcons().add(new javafx.scene.image.Image(getClass().getResourceAsStream("/icon.png")));
        stage.setMinWidth(820);
        stage.setMinHeight(520);
        stage.setScene(scene);
        stage.setOnCloseRequest(e -> close());
        stage.setOnHidden(e -> close());
        stage.show();
    }

    public void requestFocus() {
        if (stage.isIconified()) {
            stage.setIconified(false);
        }
        stage.toFront();
        stage.requestFocus();
    }

    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        hubPane.close();
        Runnable cb = onClosed;
        onClosed = () -> { };
        cb.run();
    }
}
