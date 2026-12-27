package com.example.autopalette.client.gui;

import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.util.DiscordWebhookNotifier;
import com.example.autopalette.client.util.ProgressMilestoneTracker;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class DiscordWebhookScreen extends ScaledPanelScreen {
    private static final int PANEL_W = 340;
    private static final int PANEL_H = 256;

    private final Screen parent;

    private boolean enabled;
    private boolean notifyFinish;
    private boolean notifyMissing;
    private boolean notifyStop;
    private boolean notifyDisconnect;
    private boolean notifyStartNext;
    private boolean notifyBatchEvents;
    private int progressIntervalPct;
    private int timeIntervalMins;
    private boolean includeStats;
    private boolean pingProgress;

    private EditBox urlBox;
    private EditBox usernameBox;
    private EditBox mentionBox;
    private Button enabledBtn;
    private Button finishBtn;
    private Button missingBtn;
    private Button stopBtn;
    private Button disconnectBtn;
    private Button startNextBtn;
    private Button batchLogsBtn;
    private Button progressIntervalBtn;
    private Button timeIntervalBtn;
    private Button statsBtn;
    private Button pingProgressBtn;
    private Button testBtn;

    private String statusText = "";
    private int statusColor = 0xFFAAAAAA;

    public DiscordWebhookScreen(Screen parent) {
        super(Component.literal("Discord Webhook Settings"), PANEL_W, PANEL_H);
        this.parent = parent;
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        this.enabled = cfg.discordWebhookEnabled;
        this.notifyFinish = cfg.discordNotifyOnFinish;
        this.notifyMissing = cfg.discordNotifyOnMissingItem;
        this.notifyStop = cfg.discordNotifyOnStop;
        this.notifyDisconnect = cfg.discordNotifyOnDisconnect;
        this.notifyStartNext = cfg.discordNotifyOnStartNext;
        this.notifyBatchEvents = cfg.discordNotifyBatchEvents;
        this.progressIntervalPct = ProgressMilestoneTracker.snapProgressInterval(cfg.discordProgressIntervalPercent);
        this.timeIntervalMins = ProgressMilestoneTracker.snapTimeInterval(cfg.discordTimeIntervalMinutes);
        this.includeStats = cfg.discordIncludeStats;
        this.pingProgress = cfg.discordPingOnProgress;
    }

    @Override
    protected void initPanel() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();

        String prevUrl = this.urlBox != null ? this.urlBox.getValue() : cfg.discordWebhookUrl;
        String prevUser = this.usernameBox != null ? this.usernameBox.getValue() : cfg.discordCustomUsername;
        String prevMention = this.mentionBox != null ? this.mentionBox.getValue() : cfg.discordMentionText;

        this.enabledBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.enabled = !this.enabled;
            this.updateLabels();
        }).bounds(12, 23, 140, 16).build());

        this.addRenderableWidget(Button.builder(Component.literal("Paste URL"), b -> {
            String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
            if (clip != null && !clip.isBlank()) {
                this.urlBox.setValue(clip.trim());
                this.setStatus("Pasted URL from clipboard.", 0xFF77DDFF);
            } else {
                this.setStatus("Clipboard is empty.", 0xFFFFAA55);
            }
        }).bounds(PANEL_W - 144, 23, 68, 16).build());

        this.addRenderableWidget(Button.builder(Component.literal("Clear"), b -> {
            this.urlBox.setValue("");
            this.setStatus("Cleared webhook URL.", 0xFFFFCC66);
        }).bounds(PANEL_W - 72, 23, 60, 16).build());

        this.urlBox = new EditBox(this.font, 12, 51, PANEL_W - 24, 16, Component.literal("Webhook URL"));
        this.urlBox.setMaxLength(512);
        this.urlBox.setHint(Component.literal("https://discord.com/api/webhooks/..."));
        this.urlBox.setValue(prevUrl);
        this.addRenderableWidget(this.urlBox);

        this.usernameBox = new EditBox(this.font, 12, 79, 154, 16, Component.literal("Bot Name"));
        this.usernameBox.setMaxLength(80);
        this.usernameBox.setHint(Component.literal("AutoPalette"));
        this.usernameBox.setValue(prevUser);
        this.addRenderableWidget(this.usernameBox);

        this.mentionBox = new EditBox(this.font, 174, 79, 154, 16, Component.literal("Mention"));
        this.mentionBox.setMaxLength(80);
        this.mentionBox.setHint(Component.literal("@here or <@userID>"));
        this.mentionBox.setValue(prevMention);
        this.addRenderableWidget(this.mentionBox);

        int toggleW = 154;
        int h = 17;
        this.finishBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.notifyFinish = !this.notifyFinish;
            this.updateLabels();
        }).bounds(12, 101, toggleW, h).build());

        this.missingBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.notifyMissing = !this.notifyMissing;
            this.updateLabels();
        }).bounds(174, 101, toggleW, h).build());

        this.stopBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.notifyStop = !this.notifyStop;
            this.updateLabels();
        }).bounds(12, 120, toggleW, h).build());

        this.disconnectBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.notifyDisconnect = !this.notifyDisconnect;
            this.updateLabels();
        }).bounds(174, 120, toggleW, h).build());

        this.startNextBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.notifyStartNext = !this.notifyStartNext;
            this.updateLabels();
        }).bounds(12, 139, toggleW, h).build());

        this.batchLogsBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.notifyBatchEvents = !this.notifyBatchEvents;
            this.updateLabels();
        }).bounds(174, 139, toggleW, h).build());

        this.progressIntervalBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.progressIntervalPct = ProgressMilestoneTracker.nextProgressInterval(this.progressIntervalPct);
            this.updateLabels();
        }).bounds(12, 158, toggleW, h).build());

        this.timeIntervalBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.timeIntervalMins = ProgressMilestoneTracker.nextTimeInterval(this.timeIntervalMins);
            this.updateLabels();
        }).bounds(174, 158, toggleW, h).build());

        this.statsBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.includeStats = !this.includeStats;
            this.updateLabels();
        }).bounds(12, 177, toggleW, h).build());

        this.pingProgressBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.pingProgress = !this.pingProgress;
            this.updateLabels();
        }).bounds(174, 177, toggleW, h).build());

        this.testBtn = this.addRenderableWidget(Button.builder(Component.literal("Test Webhook"), b -> {
            String url = this.urlBox.getValue().trim();
            this.setStatus("Sending test message...", 0xFFFFDD66);
            this.testBtn.active = false;
            DiscordWebhookNotifier.sendTest(url, this.usernameBox.getValue(), this.mentionBox.getValue(), result ->
                    Minecraft.getInstance().execute(() -> {
                        if (result.startsWith("OK:")) {
                            this.setStatus(result.substring(3), 0xFF55FF55);
                        } else {
                            this.setStatus(result.startsWith("ERR:") ? result.substring(4) : result, 0xFFFF6666);
                        }
                        if (this.testBtn != null) this.testBtn.active = true;
                    })
            );
        }).bounds(12, 224, 108, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Save & Back"), b -> this.saveAndClose())
                .bounds(128, 224, 114, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Cancel"), b ->
                Minecraft.getInstance().gui.setScreen(this.parent))
                .bounds(250, 224, 78, 20).build());

        this.updateLabels();
    }

    private void saveAndClose() {
        String url = this.urlBox.getValue().trim();
        if (this.enabled && !url.isEmpty()) {
            String err = DiscordWebhookNotifier.validateUrl(url);
            if (err != null) {
                this.setStatus(err, 0xFFFF6666);
                return;
            }
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        cfg.discordWebhookEnabled = this.enabled;
        cfg.discordWebhookUrl = url;
        cfg.discordCustomUsername = this.usernameBox.getValue().trim().isEmpty() ? "AutoPalette" : this.usernameBox.getValue().trim();
        cfg.discordMentionText = this.mentionBox.getValue().trim();
        cfg.discordNotifyOnFinish = this.notifyFinish;
        cfg.discordNotifyOnMissingItem = this.notifyMissing;
        cfg.discordNotifyOnStop = this.notifyStop;
        cfg.discordNotifyOnDisconnect = this.notifyDisconnect;
        cfg.discordNotifyOnStartNext = this.notifyStartNext;
        cfg.discordNotifyBatchEvents = this.notifyBatchEvents;
        cfg.discordProgressIntervalPercent = this.progressIntervalPct;
        cfg.discordTimeIntervalMinutes = this.timeIntervalMins;
        cfg.discordIncludeStats = this.includeStats;
        cfg.discordPingOnProgress = this.pingProgress;
        cfg.save();
        Minecraft.getInstance().gui.setScreen(this.parent);
    }

    private void setStatus(String msg, int color) {
        this.statusText = msg;
        this.statusColor = color;
    }

    private void updateLabels() {
        this.enabledBtn.setMessage(Component.literal("Webhook: " + (this.enabled ? "§aON" : "§cOFF")));
        this.finishBtn.setMessage(Component.literal("On Finish: " + (this.notifyFinish ? "§aON" : "§7OFF")));
        this.missingBtn.setMessage(Component.literal("Missing Item: " + (this.notifyMissing ? "§aON" : "§7OFF")));
        this.stopBtn.setMessage(Component.literal("On Stop/Err: " + (this.notifyStop ? "§aON" : "§7OFF")));
        this.disconnectBtn.setMessage(Component.literal("Leave/Close: " + (this.notifyDisconnect ? "§aON" : "§7OFF")));
        this.startNextBtn.setMessage(Component.literal("Start Next: " + (this.notifyStartNext ? "§aON" : "§7OFF")));
        this.batchLogsBtn.setMessage(Component.literal("Batch Logs: " + (this.notifyBatchEvents ? "§aON" : "§7OFF")));
        String progStr = ProgressMilestoneTracker.formatProgressInterval(this.progressIntervalPct);
        this.progressIntervalBtn.setMessage(Component.literal("Progress: " + (this.progressIntervalPct > 0 ? "§b" + progStr : "§7Off")));
        String timeStr = ProgressMilestoneTracker.formatTimeInterval(this.timeIntervalMins);
        this.timeIntervalBtn.setMessage(Component.literal("Timed: " + (this.timeIntervalMins > 0 ? "§b" + timeStr : "§7Off")));
        this.statsBtn.setMessage(Component.literal("Include Stats: " + (this.includeStats ? "§aON" : "§7OFF")));
        this.pingProgressBtn.setMessage(Component.literal("Ping Progress: " + (this.pingProgress ? "§aON" : "§7OFF")));
    }

    @Override
    protected void extractPanel(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        context.fill(0, 0, PANEL_W, PANEL_H, 0x70101012);
        context.outline(0, 0, PANEL_W, PANEL_H, 0x55FFFFFF);
        context.fill(0, 0, PANEL_W, 19, 0x66000000);

        context.centeredText(this.font, this.title, PANEL_W / 2, 6, 0xFFFFFFFF);
        context.text(this.font, "Discord Webhook URL (saved until changed):", 12, 42, 0xFFCCCCCC);
        context.text(this.font, "Sender Name:", 12, 70, 0xFFBBBBBB);
        context.text(this.font, "Optional Ping / Mention:", 174, 70, 0xFFBBBBBB);

        String displayStatus = this.statusText.isEmpty()
                ? "Persists in config/autopalette/config.json"
                : this.statusText;
        int col = this.statusText.isEmpty() ? 0xFF8892A6 : this.statusColor;
        context.centeredText(this.font, this.trimToWidth(displayStatus, PANEL_W - 24), PANEL_W / 2, 204, col);

        this.extractWidgets(context, mouseX, mouseY, delta);
    }

    @Override
    protected void extractScreenOverlays(GuiGraphicsExtractor context, int screenMouseX, int screenMouseY) {
        int lx = this.toLocalMouseX(screenMouseX);
        int ly = this.toLocalMouseY(screenMouseY);
        if (lx >= 174 && lx <= 328 && ly >= 120 && ly <= 137) {
            context.setComponentTooltipForNextFrame(this.font, List.of(
                    Component.literal("§cLeave / Close Alert"),
                    Component.literal("§7Pings on server disconnect, kick,"),
                    Component.literal("§7or Minecraft closing mid-painting."),
                    Component.literal("§8Uses sync HTTP POST on shutdown.")
            ), screenMouseX, screenMouseY);
        } else if (lx >= 12 && lx <= 166 && ly >= 158 && ly <= 175) {
            context.setComponentTooltipForNextFrame(this.font, List.of(
                    Component.literal("§bProgress Interval"),
                    Component.literal("§7Cycles: Off / 50% / 25% / 20% / 10%."),
                    Component.literal("§7Also sends batch milestone updates.")
            ), screenMouseX, screenMouseY);
        } else if (lx >= 174 && lx <= 328 && ly >= 158 && ly <= 175) {
            context.setComponentTooltipForNextFrame(this.font, List.of(
                    Component.literal("§bTimed Heartbeat"),
                    Component.literal("§7Cycles: Off / 5m / 10m / 15m / 30m / 60m."),
                    Component.literal("§8Helps detect hard power cuts or crashes.")
            ), screenMouseX, screenMouseY);
        } else if (lx >= 174 && lx <= 328 && ly >= 177 && ly <= 194) {
            context.setComponentTooltipForNextFrame(this.font, List.of(
                    Component.literal("§ePing on Progress"),
                    Component.literal("§7Includes your @mention on progress"),
                    Component.literal("§7and timed status embeds when ON.")
            ), screenMouseX, screenMouseY);
        }
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(this.parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
