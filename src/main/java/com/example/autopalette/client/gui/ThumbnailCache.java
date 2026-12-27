package com.example.autopalette.client.gui;

import com.example.autopalette.client.palette.DitherEngine;
import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

/**
 * Lazy, bounded LRU cache of small 20x20 preview thumbnails for the directory browser.
 * Images are decoded off the render thread so scrolling stays smooth.
 */
public final class ThumbnailCache {
    public static final ThumbnailCache INSTANCE = new ThumbnailCache();
    private static final int MAX_CACHED = 64;
    private static final int THUMB_SIZE = 20;

    private final ExecutorService loader = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AutoPalette-Thumbs");
        t.setDaemon(true);
        return t;
    });

    private final Map<String, CachedThumb> cache = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CachedThumb> eldest) {
            if (this.size() > MAX_CACHED) {
                CachedThumb removed = eldest.getValue();
                if (removed != null && removed.texture != null) {
                    Minecraft.getInstance().execute(() ->
                            Minecraft.getInstance().getTextureManager().release(removed.id)
                    );
                }
                return true;
            }
            return false;
        }
    };

    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    private int idCounter = 0;

    private static final class CachedThumb {
        final ResourceLocation id;
        final DynamicTexture texture;

        CachedThumb(ResourceLocation id, DynamicTexture texture) {
            this.id = id;
            this.texture = texture;
        }
    }

    private ThumbnailCache() {
    }

    public ResourceLocation getOrRequest(Path imagePath) {
        if (imagePath == null) return null;
        String key = buildKey(imagePath);
        synchronized (this.cache) {
            CachedThumb existing = this.cache.get(key);
            if (existing != null) {
                return existing.id;
            }
        }
        if (this.failed.contains(key) || !this.inFlight.add(key)) {
            return null;
        }
        this.loader.submit(() -> {
            try {
                BufferedImage img = ImageIO.read(imagePath.toFile());
                if (img == null) {
                    this.failed.add(key);
                    return;
                }
                BufferedImage scaled = DitherEngine.fitImage(img, THUMB_SIZE, 1);
                NativeImage ni = new NativeImage(THUMB_SIZE, THUMB_SIZE, false);
                for (int y = 0; y < THUMB_SIZE; y++) {
                    for (int x = 0; x < THUMB_SIZE; x++) {
                        int rgb = scaled.getRGB(x, y);
                        int r = (rgb >> 16) & 0xFF;
                        int g = (rgb >> 8) & 0xFF;
                        int b = rgb & 0xFF;
                        ni.setPixelABGR(x, y, 0xFF000000 | (b << 16) | (g << 8) | r);
                    }
                }
                Minecraft.getInstance().execute(() -> {
                    ResourceLocation texId = ResourceLocation.fromNamespaceAndPath("autopalette", "thumb_" + (this.idCounter++));
                    DynamicTexture tex = new DynamicTexture(() -> "autopalette_thumb", ni);
                    Minecraft.getInstance().getTextureManager().register(texId, tex);
                    synchronized (this.cache) {
                        this.cache.put(key, new CachedThumb(texId, tex));
                    }
                    this.inFlight.remove(key);
                });
            } catch (Exception e) {
                this.failed.add(key);
                this.inFlight.remove(key);
            }
        });
        return null;
    }

    private static String buildKey(Path path) {
        long mtime = 0L;
        try {
            mtime = Files.getLastModifiedTime(path).toMillis();
        } catch (Exception ignored) {
        }
        return path.toAbsolutePath().normalize() + "@" + mtime;
    }

    public void clearFailed() {
        this.failed.clear();
    }
}
