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
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

public class ArtMapDrawClient implements ClientModInitializer {
    private static KeyMapping openGuiKey;

    @Override
    public void onInitializeClient() {
        // Load persisted settings & material highlight state early
        AutoPaletteConfig.get();
        MaterialHighlighter.loadFromConfig();

        openGuiKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.autopalette.open",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_H,
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath("autopalette", "keybindings"))
        ));

        UseBlockCallback.EVENT.register(ContainerPicker.INSTANCE::onUseBlock);
        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath("autopalette", "automation_hud"),
                (context, delta) -> BatchAutomationManager.INSTANCE.renderHud(context, delta)
        );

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
            BatchAutomationManager.INSTANCE.clientTick();
            AutoPainter.INSTANCE.clientTick();
        });
    }
}
