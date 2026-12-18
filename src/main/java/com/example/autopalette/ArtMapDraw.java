/* Port changes for Minecraft 26.2: Copyright (c) 2026 NeonDev.
   MIT terms: LICENSE-NeonDev-MIT; original work: Apache 2.0. */
package com.example.autopalette;

import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;

public class ArtMapDraw implements ModInitializer {
    public static final String MOD_ID = "autopalette";

    @Override
    public void onInitialize() {
        try {
            Path configDir = FabricLoader.getInstance().getConfigDir().resolve("autopalette");
            Files.createDirectories(configDir.resolve("images"));
            Files.createDirectories(configDir.resolve("cache"));
            Files.createDirectories(configDir.resolve("exports"));
        } catch (Exception e) {
            System.err.println("[AutoPalette] Could not initialize config folders: " + e.getMessage());
        }
    }
}
