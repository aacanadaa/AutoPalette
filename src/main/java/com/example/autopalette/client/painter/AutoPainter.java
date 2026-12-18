/* Port changes for Minecraft 26.2: Copyright (c) 2026 NeonDev.
   MIT terms: LICENSE-NeonDev-MIT; original work: Apache 2.0. */
package com.example.autopalette.client.painter;

import com.example.autopalette.client.palette.ArtMapPalette;
import com.example.autopalette.client.util.DiscordWebhookNotifier;
import com.example.autopalette.client.util.MaterialHighlighter;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.EntityHitResult;

public class AutoPainter {
    public static final AutoPainter INSTANCE = new AutoPainter();
    private static final long MIN_STROKE_INTERVAL_NANOS = 170_000_000L;

    private final Minecraft client = Minecraft.getInstance();
    private boolean active = false;
    private boolean paused = false;
    private int delayTicks = 2;
    private boolean smoothRotation = true;
    private float maxRotationSpeed = 30.0f;
    private String paintOrder = "Color-Optimized";
    private boolean autoVerify = false;
    private boolean autoSave = false;
    private String saveName = "";

    // Job metadata for accurate progress & Discord webhooks
    private String jobImageName = "Artwork";
    private String jobDitheringName = "Unknown";
    private int jobResolution = 32;
    private long jobStartMillis = 0L;
    private int totalClicksThisPass = 0;
    private int completedClicksThisPass = 0;
    private int totalPixelsToDraw = 0;
    private int totalPixelsPaintedOverall = 0;
    private int currentPass = 1;

    private final Queue<ActionStep> stepQueue = new LinkedList<>();
    private int tickCounter = 0;
    private long lastStrokeNanos = 0L;
    private String statusMessage = "Idle";
    private String missingItemName = null;
    private ArtMapPalette.MappedColor[][] targetColors = new ArtMapPalette.MappedColor[32][32];
    private ItemFrame activeCanvas = null;

    private static float[][][] eastRotations = null;
    private static float[][][] westRotations = null;
    private static float[][][] northRotations = null;
    private static float[][][] southRotations = null;

    private AutoPainter() {
    }

    public boolean isActive() {
        return this.active;
    }

    public boolean isPaused() {
        return this.active && this.paused;
    }

    public int getCurrentPass() {
        return this.currentPass;
    }

    public int getCompletedClicks() {
        return this.completedClicksThisPass;
    }

    public int getTotalClicks() {
        return this.totalClicksThisPass;
    }

    public void togglePause() {
        if (!this.active) return;
        this.paused = !this.paused;
        this.statusMessage = this.paused ? "Paused" : "Painting...";
        if (this.client.player != null) {
            this.client.player.sendSystemMessage(Component.literal(this.paused ? "§eAutoPalette paused." : "§aAutoPalette resumed."));
        }
    }

    public void startPainting(
            ArtMapPalette.MappedColor[][] colors,
            int delay,
            boolean smooth,
            float rotSpeed,
            String order,
            boolean verify,
            boolean autoSave,
            String saveName
    ) {
        startPainting(colors, delay, smooth, rotSpeed, order, verify, autoSave, saveName, "Artwork", "Unknown");
    }

    public void startPainting(
            ArtMapPalette.MappedColor[][] colors,
            int delay,
            boolean smooth,
            float rotSpeed,
            String order,
            boolean verify,
            boolean autoSave,
            String saveName,
            String imageName,
            String ditheringName
    ) {
        if (this.client.player == null || this.client.level == null) {
            return;
        }
        if (colors == null || colors.length == 0 || colors[0] == null || colors.length != colors[0].length) {
            this.client.player.sendSystemMessage(Component.literal("§cNo valid image loaded to draw!"));
            return;
        }
        int res = colors.length;
        if (res != 32 && res != 64 && res != 128) {
            this.client.player.sendSystemMessage(Component.literal("§cUnsupported canvas resolution: " + res));
            return;
        }
        this.activeCanvas = this.findEaselCanvas();
        if (this.activeCanvas == null) {
            this.statusMessage = "No canvas found";
            this.client.player.sendSystemMessage(Component.literal("§cCould not find ArtMap canvas! Please sit on the easel."));
            return;
        }

        this.targetColors = colors;
        this.delayTicks = Math.max(0, delay);
        this.smoothRotation = smooth;
        this.maxRotationSpeed = Math.max(5.0f, rotSpeed);
        this.paintOrder = order == null ? "Snake" : order;
        this.autoVerify = verify;
        this.autoSave = autoSave;
        this.saveName = saveName == null ? "" : saveName;
        this.jobImageName = (imageName == null || imageName.isBlank()) ? "Artwork" : imageName;
        this.jobDitheringName = (ditheringName == null || ditheringName.isBlank()) ? "Unknown" : ditheringName;
        this.jobResolution = res;
        this.jobStartMillis = System.currentTimeMillis();

        this.stepQueue.clear();
        this.tickCounter = 0;
        this.lastStrokeNanos = 0L;
        this.currentPass = 1;
        this.totalPixelsPaintedOverall = 0;
        this.missingItemName = null;
        this.paused = false;

        List<PixelDrawAction> actions = this.buildPaintActions();
        if (actions.isEmpty()) {
            this.statusMessage = "Finished (already matched)";
            this.client.player.sendSystemMessage(Component.literal("§aDrawing completed! Canvas already matches image."));
            return;
        }

        this.totalPixelsToDraw = actions.size();
        this.totalPixelsPaintedOverall = actions.size();
        this.completedClicksThisPass = 0;
        this.statusMessage = "Queuing actions...";
        this.buildStepQueue(actions);
        this.active = true;
        this.statusMessage = "Painting...";
        this.client.player.sendSystemMessage(Component.literal("§aStarting ArtMap Auto-Draw (" + this.totalPixelsToDraw + " pixels, " + this.totalClicksThisPass + " clicks)..."));
    }

    public void stopPainting() {
        stopPaintingWithReason(null);
    }

    public void stopPaintingByUser() {
        boolean wasActive = this.active;
        stopPaintingWithReason("Stopped by user");
        if (wasActive && this.client.player != null) {
            this.client.player.sendSystemMessage(Component.literal("§eAutoPalette stopped."));
        }
    }

    private void stopPaintingWithReason(String webhookReason) {
        boolean wasActive = this.active;
        this.active = false;
        this.paused = false;
        this.stepQueue.clear();
        this.statusMessage = "Stopped";
        if (wasActive && webhookReason != null) {
            DiscordWebhookNotifier.sendStopped(this.jobImageName, webhookReason, this.completedClicksThisPass, this.totalClicksThisPass);
        }
    }

    public int getProgressPercent() {
        if (this.totalClicksThisPass <= 0) {
            return 0;
        }
        return Math.min(100, Math.max(0, (int) ((this.completedClicksThisPass * 100L) / this.totalClicksThisPass)));
    }

    public String getStatusText() {
        if (this.missingItemName != null) {
            return "§cMissing: " + this.missingItemName;
        }
        if (this.active) {
            if (this.paused) {
                return "§ePaused: " + this.getProgressPercent() + "%";
            }
            return "Pass " + this.currentPass + ": " + this.completedClicksThisPass + "/" + this.totalClicksThisPass + " (" + this.getProgressPercent() + "%)";
        }
        return this.statusMessage;
    }

    public void clientTick() {
        if (!this.active || this.paused) {
            return;
        }
        if (this.client.player == null || this.client.level == null) {
            this.stopPaintingWithReason("Disconnected from world");
            return;
        }
        if (this.activeCanvas == null || !this.activeCanvas.isAlive()) {
            this.client.player.sendSystemMessage(Component.literal("§cStopping: ArtMap canvas is no longer available."));
            this.stopPaintingWithReason("Canvas disappeared or moved out of range");
            return;
        }
        if (this.tickCounter > 0) {
            this.tickCounter--;
            return;
        }
        if (this.stepQueue.isEmpty()) {
            this.active = false;
            this.paused = false;
            this.statusMessage = "Finished";
            this.onPaintingFinished();
            return;
        }
        while (!this.stepQueue.isEmpty()) {
            ActionStep step = this.stepQueue.peek();
            if (step.type == ActionStep.Type.WAIT_TICKS) {
                this.tickCounter = step.ticks;
                this.stepQueue.poll();
                return;
            }
            if (step.type == ActionStep.Type.CHECK_PASS) {
                this.stepQueue.poll();
                List<PixelDrawAction> remaining = this.buildPaintActions();
                if (remaining.isEmpty() || this.currentPass >= 5) {
                    this.statusMessage = "Finished";
                    this.active = false;
                    this.paused = false;
                    this.onPaintingFinished();
                } else {
                    this.currentPass++;
                    this.client.player.sendSystemMessage(Component.literal("§aStarting pass " + this.currentPass + " (" + remaining.size() + " pixels remaining)..."));
                    this.totalPixelsToDraw = remaining.size();
                    this.completedClicksThisPass = 0;
                    this.buildStepQueue(remaining);
                }
                return;
            }
            if (step.type == ActionStep.Type.EQUIP_ITEM) {
                int delay = this.tryEquipItem(step.itemId);
                if (delay == -1) {
                    this.missingItemName = this.getDisplayNameFor(step.itemId);
                    this.client.player.sendSystemMessage(Component.literal("§cStopping: Missing " + this.missingItemName + "!"));
                    DiscordWebhookNotifier.sendMissingItem(this.jobImageName, this.missingItemName, this.completedClicksThisPass, this.totalClicksThisPass);
                    this.stopPaintingWithReason(null);
                    this.statusMessage = "Missing: " + this.missingItemName;
                    return;
                }
                this.stepQueue.poll();
                this.tickCounter = delay;
                return;
            }
            if (step.type == ActionStep.Type.ROTATE_TO) {
                if (this.smoothRotation) {
                    if (!this.smoothRotateTowards(step.targetYaw, step.targetPitch)) {
                        return;
                    }
                } else {
                    this.client.player.setYRot((float) step.targetYaw);
                    this.client.player.setXRot((float) step.targetPitch);
                    this.client.player.connection.send(new ServerboundMovePlayerPacket.Rot(
                            (float) step.targetYaw, (float) step.targetPitch,
                            this.client.player.onGround(), this.client.player.horizontalCollision
                    ));
                }
                this.stepQueue.poll();
                continue;
            }
            if (step.type == ActionStep.Type.CLICK_CANVAS) {
                if (this.lastStrokeNanos != 0L && System.nanoTime() - this.lastStrokeNanos < MIN_STROKE_INTERVAL_NANOS) {
                    return;
                }
                this.client.gameMode.attack(this.client.player, this.activeCanvas);
                this.lastStrokeNanos = System.nanoTime();
                this.completedClicksThisPass++;
                this.stepQueue.poll();
                this.tickCounter = Math.max(0, this.delayTicks);
                return;
            }
            if (step.type == ActionStep.Type.RIGHT_CLICK_CANVAS) {
                if (this.lastStrokeNanos != 0L && System.nanoTime() - this.lastStrokeNanos < MIN_STROKE_INTERVAL_NANOS) {
                    return;
                }
                this.client.gameMode.interact(this.client.player, this.activeCanvas, new EntityHitResult(this.activeCanvas), InteractionHand.MAIN_HAND);
                this.lastStrokeNanos = System.nanoTime();
                this.completedClicksThisPass++;
                this.stepQueue.poll();
                this.tickCounter = Math.max(0, this.delayTicks);
                return;
            }
            this.stepQueue.poll();
        }
    }

    private int tryEquipItem(String itemId) {
        if (this.client.player == null || this.client.gameMode == null) {
            return -1;
        }
        int invSlot = this.findItemInInventory(itemId);
        if (invSlot == -1) {
            return -1;
        }
        int currentSlot = this.client.player.getInventory().getSelectedSlot();
        if (invSlot >= 0 && invSlot <= 8) {
            if (currentSlot != invSlot) {
                this.client.player.getInventory().setSelectedSlot(invSlot);
                this.client.player.connection.send(new ServerboundSetCarriedItemPacket(invSlot));
                return 2;
            }
            return 1;
        }
        int targetHotbarSlot = 0;
        this.client.gameMode.handleContainerInput(
                this.client.player.inventoryMenu.containerId,
                invSlot,
                targetHotbarSlot,
                ContainerInput.SWAP,
                this.client.player
        );
        if (currentSlot != targetHotbarSlot) {
            this.client.player.getInventory().setSelectedSlot(targetHotbarSlot);
            this.client.player.connection.send(new ServerboundSetCarriedItemPacket(targetHotbarSlot));
        }
        return 5;
    }

    private int findItemInInventory(String itemId) {
        if (this.client.player == null) {
            return -1;
        }
        // Prefer exact match first
        Identifier targetId = Identifier.parse(itemId);
        for (int i = 0; i < 36; i++) {
            ItemStack stack = this.client.player.getInventory().getItem(i);
            if (!stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(targetId)) {
                return i;
            }
        }
        // Fallback interchangeable items (coal/charcoal, white_dye/bone_meal)
        for (int i = 0; i < 36; i++) {
            ItemStack stack = this.client.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            String foundId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (MaterialHighlighter.matchesItem(foundId, itemId)) {
                return i;
            }
        }
        return -1;
    }

    private String getDisplayNameFor(String itemId) {
        Identifier targetId = Identifier.parse(itemId);
        Item item = BuiltInRegistries.ITEM.getValue(targetId);
        return item.getName(new ItemStack(item)).getString();
    }

    private boolean smoothRotateTowards(double targetYaw, double targetPitch) {
        if (this.client.player == null) {
            return true;
        }
        float yaw = this.client.player.getYRot();
        float pitch = this.client.player.getXRot();
        double yawDiff = Mth.wrapDegrees(targetYaw - yaw);
        double pitchDiff = targetPitch - pitch;
        if (Math.abs(yawDiff) < 1.0 && Math.abs(pitchDiff) < 1.0) {
            this.client.player.setYRot((float) targetYaw);
            this.client.player.setXRot((float) targetPitch);
            this.client.player.connection.send(new ServerboundMovePlayerPacket.Rot(
                    (float) targetYaw, (float) targetPitch,
                    this.client.player.onGround(), this.client.player.horizontalCollision
            ));
            return true;
        }
        float stepYaw = (float) (yaw + Math.signum(yawDiff) * Math.min(this.maxRotationSpeed, Math.abs(yawDiff)));
        float stepPitch = (float) (pitch + Math.signum(pitchDiff) * Math.min(this.maxRotationSpeed, Math.abs(pitchDiff)));
        this.client.player.setYRot(stepYaw);
        this.client.player.setXRot(stepPitch);
        this.client.player.connection.send(new ServerboundMovePlayerPacket.Rot(
                stepYaw, stepPitch,
                this.client.player.onGround(), this.client.player.horizontalCollision
        ));
        return false;
    }

    private ItemFrame findEaselCanvas() {
        if (this.client.level == null || this.client.player == null) {
            return null;
        }
        List<ItemFrame> frames = this.client.level.getEntitiesOfClass(
                ItemFrame.class,
                this.client.player.getBoundingBox().inflate(3.0),
                entity -> entity.getItem().getItem() == Items.FILLED_MAP
        );
        if (frames.isEmpty()) {
            return null;
        }
        ItemFrame closest = null;
        double minDist = Double.MAX_VALUE;
        for (ItemFrame frame : frames) {
            double dist = frame.distanceToSqr(this.client.player);
            if (dist < minDist) {
                minDist = dist;
                closest = frame;
            }
        }
        return closest;
    }

    private int getMapColorRgb(byte colorByte) {
        ArtMapPalette.MappedColor mc = ArtMapPalette.getInstance().getByByte(colorByte);
        if (mc == null) {
            return 0;
        }
        return (mc.r << 16) | (mc.g << 8) | mc.b;
    }

    private List<PixelDrawAction> buildPaintActions() {
        List<PixelDrawAction> actions = new ArrayList<>();
        if (this.activeCanvas == null) {
            return actions;
        }
        ItemStack mapStack = this.activeCanvas.getItem();
        MapId mapId = mapStack.get(DataComponents.MAP_ID);
        byte[] currentColors = null;
        if (mapId != null && this.client.level != null) {
            MapItemSavedData mapState = this.client.level.getMapData(mapId);
            if (mapState != null) {
                currentColors = mapState.colors;
            }
        }
        int resolution = this.targetColors.length;
        for (int y = 0; y < resolution; y++) {
            for (int x = 0; x < resolution; x++) {
                ArtMapPalette.MappedColor color = this.targetColors[x][y];
                if (color == null || color.baseEntry == null) continue;
                int mapX = CanvasLayout.mapCoordinate(x, resolution);
                int mapY = CanvasLayout.mapCoordinate(y, resolution);
                if (currentColors != null) {
                    int pixelIndex = mapX + mapY * 128;
                    if (pixelIndex >= 0 && pixelIndex < currentColors.length) {
                        byte currentByte = currentColors[pixelIndex];
                        int colorId = (currentByte & 0xFF) / 4;
                        if (colorId != 0) {
                            int currentRgb = this.getMapColorRgb(currentByte);
                            int rDiff = ((currentRgb >> 16) & 0xFF) - color.r;
                            int gDiff = ((currentRgb >> 8) & 0xFF) - color.g;
                            int bDiff = (currentRgb & 0xFF) - color.b;
                            double dist = Math.sqrt(rDiff * rDiff + gDiff * gDiff + bDiff * bDiff);
                            if (dist < 8.0) continue;
                        }
                    }
                }
                actions.add(new PixelDrawAction(x, y, color));
            }
        }
        this.sortActions(actions);
        return actions;
    }

    private void sortActions(List<PixelDrawAction> actions) {
        if ("Row by Row (L to R)".equalsIgnoreCase(this.paintOrder)) {
            actions.sort(Comparator.<PixelDrawAction>comparingInt(a -> a.y).thenComparingInt(a -> a.x));
        } else if ("Row by Row (R to L)".equalsIgnoreCase(this.paintOrder)) {
            actions.sort(Comparator.<PixelDrawAction>comparingInt(a -> a.y).thenComparing((a, b) -> Integer.compare(b.x, a.x)));
        } else if ("Column by Column".equalsIgnoreCase(this.paintOrder)) {
            actions.sort(Comparator.<PixelDrawAction>comparingInt(a -> a.x).thenComparingInt(a -> a.y));
        } else if ("Snake".equalsIgnoreCase(this.paintOrder)) {
            actions.sort((a, b) -> {
                if (a.y != b.y) {
                    return Integer.compare(a.y, b.y);
                }
                return a.y % 2 == 0 ? Integer.compare(a.x, b.x) : Integer.compare(b.x, a.x);
            });
        } else if ("Color-Optimized".equalsIgnoreCase(this.paintOrder)) {
            actions.sort(Comparator.<PixelDrawAction, String>comparing(a -> a.color.baseEntry.itemId).thenComparingInt(a -> a.y).thenComparingInt(a -> a.x));
        }
    }

    private synchronized void loadRotationsIfNeeded() {
        if (eastRotations != null && westRotations != null && northRotations != null && southRotations != null) {
            return;
        }
        eastRotations = this.loadRotationAsset("/assets/autopalette/east.ser");
        westRotations = this.loadRotationAsset("/assets/autopalette/west.ser");
        northRotations = this.loadRotationAsset("/assets/autopalette/north.ser");
        southRotations = this.loadRotationAsset("/assets/autopalette/south.ser");
    }

    @SuppressWarnings("unchecked")
    private float[][][] loadRotationAsset(String resourcePath) {
        float[][][] rotations = new float[128][128][2];
        try (InputStream is = AutoPainter.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                System.err.println("[AutoPalette] Rotation asset not found: " + resourcePath);
                return rotations;
            }
            try (ObjectInputStream ois = new ObjectInputStream(is)) {
                Map<List<Integer>, List<Float>> map = (Map<List<Integer>, List<Float>>) ois.readObject();
                for (Map.Entry<List<Integer>, List<Float>> entry : map.entrySet()) {
                    int x = entry.getKey().get(0);
                    int y = entry.getKey().get(1);
                    float yaw = entry.getValue().get(0);
                    float pitch = entry.getValue().get(1);
                    if (x < 0 || x >= 128 || y < 0 || y >= 128) continue;
                    rotations[x][y][0] = yaw;
                    rotations[x][y][1] = pitch;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return rotations;
    }

    private void buildStepQueue(List<PixelDrawAction> actions) {
        this.stepQueue.clear();
        this.totalClicksThisPass = 0;
        if (this.activeCanvas == null) {
            return;
        }
        this.loadRotationsIfNeeded();
        Direction facing = this.client.player != null ? this.client.player.getDirection() : Direction.NORTH;
        float[][][] rotationsCache = switch (facing) {
            case EAST -> eastRotations;
            case WEST -> westRotations;
            case SOUTH -> southRotations;
            default -> northRotations;
        };
        String lastItem = null;
        PixelDrawAction previous = null;
        for (PixelDrawAction act : actions) {
            int mapX = CanvasLayout.mapCoordinate(act.x, this.targetColors.length);
            int mapY = CanvasLayout.mapCoordinate(act.y, this.targetColors.length);
            float yaw = rotationsCache[mapX][mapY][0];
            float pitch = rotationsCache[mapX][mapY][1];
            this.stepQueue.add(ActionStep.rotate(yaw, pitch));
            if (previous == null || act.y != previous.y || Math.abs(act.x - previous.x) > 1) {
                this.stepQueue.add(ActionStep.waitTicks(2));
            }
            String baseDye = act.color.baseEntry.itemId;
            if (!sameItemFamily(baseDye, lastItem)) {
                this.stepQueue.add(ActionStep.equip(baseDye));
                lastItem = baseDye;
            }
            this.stepQueue.add(ActionStep.click());
            this.totalClicksThisPass++;
            if (act.color.shade == ArtMapPalette.ShadeLevel.LIGHTENED) {
                this.stepQueue.add(ActionStep.equip("minecraft:feather"));
                lastItem = "minecraft:feather";
                this.stepQueue.add(ActionStep.click());
                this.totalClicksThisPass++;
            } else if (act.color.shade == ArtMapPalette.ShadeLevel.DARKENED_1) {
                if (!sameItemFamily("minecraft:coal", lastItem)) {
                    this.stepQueue.add(ActionStep.equip("minecraft:coal"));
                    lastItem = "minecraft:coal";
                }
                this.stepQueue.add(ActionStep.click());
                this.totalClicksThisPass++;
            } else if (act.color.shade == ArtMapPalette.ShadeLevel.DARKENED_2) {
                if (!sameItemFamily("minecraft:coal", lastItem)) {
                    this.stepQueue.add(ActionStep.equip("minecraft:coal"));
                    lastItem = "minecraft:coal";
                }
                this.stepQueue.add(ActionStep.click());
                this.stepQueue.add(ActionStep.click());
                this.totalClicksThisPass += 2;
            }
            previous = act;
        }
        if (this.autoVerify) {
            this.stepQueue.add(ActionStep.waitTicks(20));
            this.stepQueue.add(ActionStep.checkPass());
        }
    }

    private static boolean sameItemFamily(String a, String b) {
        if (a == null || b == null) return false;
        return MaterialHighlighter.matchesItem(a, b);
    }

    private void onPaintingFinished() {
        long elapsed = this.jobStartMillis > 0 ? Math.max(0L, System.currentTimeMillis() - this.jobStartMillis) : 0L;
        String playerName = this.client.player != null ? this.client.player.getName().getString() : "";
        String serverName = "Singleplayer";
        ServerData serverData = this.client.getCurrentServer();
        if (serverData != null) {
            serverName = serverData.name + " (" + serverData.ip + ")";
        } else if (this.client.getSingleplayerServer() != null) {
            serverName = "Singleplayer: " + this.client.getSingleplayerServer().getWorldData().getLevelName();
        }
        if (this.client.player != null) {
            this.client.player.sendSystemMessage(Component.literal("§aDrawing successfully finished! (" + DiscordWebhookNotifier.formatDuration(elapsed) + ")"));
            if (this.autoSave && this.saveName != null && !this.saveName.trim().isEmpty()) {
                this.client.player.connection.sendCommand("artmap save " + this.saveName.trim());
            }
        }
        DiscordWebhookNotifier.sendFinished(
                this.jobImageName,
                this.jobResolution,
                this.jobDitheringName,
                this.totalPixelsPaintedOverall,
                this.currentPass,
                elapsed,
                playerName,
                serverName
        );
    }

    public static class ActionStep {
        public final Type type;
        public final String itemId;
        public final double targetYaw;
        public final double targetPitch;
        public final int ticks;

        public ActionStep(Type type, String itemId, double targetYaw, double targetPitch, int ticks) {
            this.type = type;
            this.itemId = itemId;
            this.targetYaw = targetYaw;
            this.targetPitch = targetPitch;
            this.ticks = ticks;
        }

        public static ActionStep equip(String itemId) {
            return new ActionStep(Type.EQUIP_ITEM, itemId, 0.0, 0.0, 0);
        }

        public static ActionStep rotate(double yaw, double pitch) {
            return new ActionStep(Type.ROTATE_TO, null, yaw, pitch, 0);
        }

        public static ActionStep click() {
            return new ActionStep(Type.CLICK_CANVAS, null, 0.0, 0.0, 0);
        }

        public static ActionStep rightClick() {
            return new ActionStep(Type.RIGHT_CLICK_CANVAS, null, 0.0, 0.0, 0);
        }

        public static ActionStep waitTicks(int ticks) {
            return new ActionStep(Type.WAIT_TICKS, null, 0.0, 0.0, ticks);
        }

        public static ActionStep checkPass() {
            return new ActionStep(Type.CHECK_PASS, null, 0.0, 0.0, 0);
        }

        public enum Type {
            EQUIP_ITEM,
            ROTATE_TO,
            CLICK_CANVAS,
            RIGHT_CLICK_CANVAS,
            WAIT_TICKS,
            CHECK_PASS
        }
    }

    public static class PixelDrawAction {
        public final int x;
        public final int y;
        public final ArtMapPalette.MappedColor color;

        public PixelDrawAction(int x, int y, ArtMapPalette.MappedColor color) {
            this.x = x;
            this.y = y;
            this.color = color;
        }
    }
}
