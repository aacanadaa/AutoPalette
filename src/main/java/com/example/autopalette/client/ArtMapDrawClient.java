/* Port changes for Minecraft 26.2: Copyright (c) 2026 NeonDev.
   MIT terms: LICENSE-NeonDev-MIT; original work: Apache 2.0. */
package com.example.autopalette.client;

import com.example.autopalette.client.automation.BatchAutomationManager;
import com.example.autopalette.client.automation.ContainerPicker;
import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.gui.DrawScreen;
import com.example.autopalette.client.painter.AutoPainter;
import com.example.autopalette.client.state.ArtMapCache;
import com.example.autopalette.client.util.MaterialHighlighter;
import com.example.autopalette.client.util.SessionAlertHelper;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

public class ArtMapDrawClient implements ClientModInitializer {
    private static KeyMapping openGuiKey;
    private static KeyMapping pauseKey;
    private static KeyMapping stopKey;
    private static int snapshotTickCounter = 0;

    @Override
    public void onInitializeClient() {
        // Load persisted settings & material highlight state early
        AutoPaletteConfig.get();
        MaterialHighlighter.loadFromConfig();

        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("autopalette", "keybindings"));
        openGuiKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.autopalette.open",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_H,
                category
        ));
        pauseKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.autopalette.pause",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_J,
                category
        ));
        stopKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.autopalette.stop",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_K,
                category
        ));

        UseBlockCallback.EVENT.register(ContainerPicker.INSTANCE::onUseBlock);
        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath("autopalette", "automation_hud"),
                (context, delta) -> BatchAutomationManager.INSTANCE.renderHud(context, delta)
        );

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                SessionAlertHelper.onPlayDisconnect("Disconnected / left server"));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client ->
                SessionAlertHelper.onClientStopping());
        Runtime.getRuntime().addShutdownHook(new Thread(
                SessionAlertHelper::onJvmShutdownHook,
                "AutoPalette-ShutdownWebhook"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openGuiKey.consumeClick()) {
                if (client.player == null) continue;
                if (ContainerPicker.INSTANCE.isPicking()) {
                    ContainerPicker.INSTANCE.cancel();
                    AutoPaletteConfig.get().activeTab = 2;
                    AutoPaletteConfig.get().save();
                }
                ArtMapCache.INSTANCE.ensureLoadedFromDisk();
                client.gui.setScreen(new DrawScreen());
            }
            while (pauseKey.consumeClick()) {
                if (client.player == null) continue;
                if (BatchAutomationManager.INSTANCE.isActive()) {
                    BatchAutomationManager.INSTANCE.togglePause();
                } else if (AutoPainter.INSTANCE.isActive()) {
                    AutoPainter.INSTANCE.togglePause();
                }
            }
            while (stopKey.consumeClick()) {
                if (client.player == null) continue;
                if (BatchAutomationManager.INSTANCE.isActive()) {
                    BatchAutomationManager.INSTANCE.stopByUser();
                } else if (AutoPainter.INSTANCE.isActive()) {
                    AutoPainter.INSTANCE.stopPaintingByUser();
                }
            }
            BatchAutomationManager.INSTANCE.clientTick();
            AutoPainter.INSTANCE.clientTick();
            snapshotTickCounter++;
            if (snapshotTickCounter >= 10) {
                snapshotTickCounter = 0;
                SessionAlertHelper.updateSnapshotFromActiveJobs();
            }
        });
    }
}
