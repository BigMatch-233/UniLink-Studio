package com.hnscrcpy.ui;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 3 级高危实验室强制免责门禁弹窗（Linear / Raycast 深红安全闸门视觉）：
 * 每次进入 3 级高危区都会弹出，必须手动输入「确认」二字才允许解锁。
 */
public final class HighRiskGateDialog {

    public static final String REQUIRED_PHRASE = "确认";

    private HighRiskGateDialog() {
    }

    public static boolean requireManualConfirm(Window owner, String actionTitle) {
        AtomicBoolean unlocked = new AtomicBoolean(false);
        Stage dialog = new Stage();
        dialog.initModality(Modality.APPLICATION_MODAL);
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setTitle("高危操作安全门禁 (Level 3)");
        dialog.setResizable(false);

        StackPane alertIcon = UiIcons.badge(UiIcons.ALERT, 38, 19, "#fecaca", "rgba(255,255,255,0.16)", 11);
        Label bannerTitle = new Label("3 级高危操作免责声明");
        bannerTitle.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 15.5px; -fx-font-weight: 800;");
        Label bannerSub = new Label("即将解锁：" + (actionTitle == null ? "3 级高危实验室" : actionTitle));
        bannerSub.setStyle("-fx-text-fill: #fecaca; -fx-font-size: 12px;");
        HBox banner = new HBox(12, alertIcon, new VBox(2, bannerTitle, bannerSub));
        banner.setAlignment(Pos.CENTER_LEFT);
        banner.setPadding(new Insets(16, 20, 16, 20));
        banner.setStyle("-fx-background-color: linear-gradient(to right, #dc2626, #991b1b);");

        Label warningBody = new Label(
                "你正在进入 UniLink Studio 3 级高危引擎区，请仔细阅读以下安全提示：\n"
                        + "• 冻结或干预系统预装服务可能导致关联功能异常、OTA 更新失败，极端情况下可能引起无法开机或需恢复出厂设置；\n"
                        + "• 内置「核心包保护盾」已硬编码锁定 45+ 关键防变砖组件，且每步冻结均记录在审计日志支持一键还原，但仍无法覆盖全部厂商定制依赖；\n"
                        + "• 解锁即代表你已知悉风险并自行承担相应设备责任。");
        warningBody.setWrapText(true);
        warningBody.setStyle("-fx-font-size: 12.5px; -fx-text-fill: #cbd5e1; -fx-line-spacing: 3;");

        Label prompt = new Label("请在下方输入框手动键入「确认」二字以解除安全锁定：");
        prompt.setStyle("-fx-font-size: 12.5px; -fx-font-weight: bold; -fx-text-fill: #fca5a5;");

        TextField input = new TextField();
        input.setPromptText("手动输入：确认");
        input.setStyle("-fx-background-color: #0b0e14; -fx-text-fill: #f8fafc; -fx-prompt-text-fill: #64748b; "
                + "-fx-border-color: #7f1d1d; -fx-border-width: 1.5; -fx-border-radius: 9; "
                + "-fx-background-radius: 9; -fx-padding: 8 12 8 12; -fx-font-size: 13px;");

        Button cancelBtn = new Button("取消返回");
        cancelBtn.setStyle("-fx-background-color: #1e2536; -fx-text-fill: #cbd5e1; -fx-font-size: 12.5px; "
                + "-fx-font-weight: 600; -fx-padding: 7 16 7 16; -fx-background-radius: 9; -fx-cursor: hand;");
        cancelBtn.setOnAction(e -> dialog.close());

        Button unlockBtn = new Button("解锁高危实验室");
        unlockBtn.setDisable(true);
        unlockBtn.setStyle("-fx-background-color: #dc2626; -fx-text-fill: #ffffff; -fx-font-size: 12.5px; "
                + "-fx-font-weight: bold; -fx-padding: 7 18 7 18; -fx-background-radius: 9; -fx-cursor: hand;");
        unlockBtn.setOnAction(e -> {
            if (isValidConfirmPhrase(input.getText())) {
                unlocked.set(true);
                dialog.close();
            }
        });

        input.textProperty().addListener((o, ov, nv) -> unlockBtn.setDisable(!isValidConfirmPhrase(nv)));
        input.setOnAction(e -> {
            if (!unlockBtn.isDisabled()) {
                unlockBtn.fire();
            }
        });

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox btnRow = new HBox(10, sp, cancelBtn, unlockBtn);
        btnRow.setAlignment(Pos.CENTER_RIGHT);

        VBox content = new VBox(13, warningBody, prompt, input, btnRow);
        content.setPadding(new Insets(18, 20, 18, 20));
        content.setStyle("-fx-background-color: #121622;");

        VBox root = new VBox(banner, content);
        Scene scene = new Scene(root, 495, 338);
        dialog.setScene(scene);
        dialog.showAndWait();
        return unlocked.get();
    }

    public static boolean isValidConfirmPhrase(String text) {
        return text != null && REQUIRED_PHRASE.equals(text.trim());
    }
}
