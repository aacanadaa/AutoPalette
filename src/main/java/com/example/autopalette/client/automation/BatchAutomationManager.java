package com.example.autopalette.client.automation;

import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.painter.AutoPainter;
import com.example.autopalette.client.palette.ArtMapPalette;
import com.example.autopalette.client.palette.DitherEngine;
import com.example.autopalette.client.state.ArtMapCache;
import com.example.autopalette.client.util.ImageFileHelper;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Full end-to-end automation orchestrator for AutoPalette Turbo:
 * <ul>
 *     <li>Single-image automated mode (restock + offhand canvas + auto-title + output deposit)</li>
 *     <li>Folder batch queue using shared settings in natural alphanumeric order</li>
 *     <li>No-look Supply & Output container opening and safe 3-click exact-1 splitting</li>
 *     <li>Multi-trip partial-inventory restocking for &gt;32-color murals or finite paint</li>
 *     <li>Offhand blank canvas auto-placement with strict non-shift easel clicks</li>
 *     <li>Auto-save with ArtMap-compliant titles and duplicate-collision retry</li>
 * </ul>
 */
public final class BatchAutomationManager implements AutoPainter.CompletionListener {
    public static final BatchAutomationManager INSTANCE = new BatchAutomationManager();

    private enum State {
        IDLE,
        PREPARE_NEXT,
        DISMOUNT_EASEL,
        OPEN_CONTAINER,
        WAIT_CONTAINER_OPEN,
        TRANSFER_CONTAINER,
        CLOSE_CONTAINER,
        ENSURE_CANVAS_PREP,
        ENSURE_CANVAS_SWAP_IN,
        ENSURE_CANVAS_CLICK,
        ENSURE_CANVAS_WAIT_MAP,
        ENSURE_CANVAS_SWAP_OUT,
        MOUNT_EASEL,
        WAIT_EASEL_MOUNT,
        PAINTING,
        SEND_SAVE,
        WAIT_SAVE_CONFIRM,
        WAIT_BETWEEN_STEPS
    }

    private enum ContainerPurpose {
        SUPPLY,
        OUTPUT
    }

    private final Minecraft client = Minecraft.getInstance();

    private boolean active = false;
    private boolean paused = false;
    private boolean isBatchMode = false;
    private State state = State.IDLE;
    private State afterDismountState = State.OPEN_CONTAINER;
    private State afterWaitState = State.PREPARE_NEXT;
    private State afterRestockState = State.ENSURE_CANVAS_PREP;
    private int waitTicks = 0;
    private int stateTicks = 0;
    private int clickCooldownTicks = 0;

    // Queue & progress
    private final List<Path> queue = new ArrayList<>();
    private int currentIndex = 0;
    private final Set<String> usedTitlesLower = new HashSet<>();
    private String basePlannedTitle = "";
    private String activeSaveTitle = "";
    private int saveAttempt = 0;
    private String statusText = "Idle";

    // Easel & canvas tracking
    private BlockPos easelAnchorPos = null;
    private int canvasReturnHotbarSlot = 8;
    private boolean canvasSwappedToMain = false;
    private final Set<Integer> preExistingMapIds = new HashSet<>();

    // Restock & container state
    private Map<String, Integer> currentRequiredMap = new HashMap<>();
    private boolean currentNeedBlankCanvas = false;
    private boolean midPaintingRestock = false;
    private String lastRestockSignature = "";
    private int restockRepeatsForState = 0;
    private final Deque<AutoPaletteConfig.ContainerPos> pendingContainers = new ArrayDeque<>();
    private AutoPaletteConfig.ContainerPos activeContainerPos = null;
    private ContainerPurpose activeContainerPurpose = ContainerPurpose.SUPPLY;
    private final Deque<ContainerTransferPlanner.TransferStep> pendingTransfers = new ArrayDeque<>();
    private int splitSubStep = 0;
    private int activeSplitDst = -1;
    private boolean containerOpenSent = false;
    private int mountRetries = 0;
    private int dismountRetries = 0;

    private BatchAutomationManager() {
    }

    public boolean isActive() {
        return this.active;
    }

    public boolean isPaused() {
        return this.active && this.paused;
    }

    public boolean isBatchMode() {
        return this.active && this.isBatchMode;
    }

    public String getStatusText() {
        return this.statusText;
    }

    public int getCurrentIndex() {
        return this.currentIndex;
    }

    public int getQueueSize() {
        return this.queue.size();
    }

    public int getOverallProgressPercent() {
        if (!this.active || this.queue.isEmpty()) {
            return 0;
        }
        int base = this.currentIndex * 100;
        int cur = (this.state == State.PAINTING && AutoPainter.INSTANCE.isActive())
                ? AutoPainter.INSTANCE.getProgressPercent()
                : (this.state == State.SEND_SAVE || this.state == State.WAIT_SAVE_CONFIRM ? 95 : 0);
        return Math.min(100, Math.max(0, (base + cur) / this.queue.size()));
    }

    public boolean startFolderBatch(Path folder) {
        if (this.client.player == null || this.client.level == null) {
            return false;
        }
        List<Path> images = ImageFileHelper.listImagesInFolder(folder);
        if (images.isEmpty()) {
            this.client.player.sendSystemMessage(Component.literal("§c[AutoPalette] No supported images found in selected folder."));
            return false;
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int startIdx = Math.max(0, Math.min(images.size() - 1, cfg.batchStartIndex));
        return beginQueue(images, startIdx, true);
    }

    public boolean startSingleAutomated(Path imagePath) {
        if (this.client.player == null || this.client.level == null || imagePath == null) {
            return false;
        }
        return beginQueue(List.of(imagePath.toAbsolutePath().normalize()), 0, false);
    }

    private boolean beginQueue(List<Path> images, int startIndex, boolean batchMode) {
        LocalPlayer player = this.client.player;
        if (player == null || this.client.level == null) {
            return false;
        }
        ItemFrame frame = this.findEaselFrameNear(null, 4.5);
        if (frame == null) {
            player.sendSystemMessage(Component.literal("§c[AutoPalette] No ArtMap easel found within 4.5 blocks!"));
            return false;
        }
        this.easelAnchorPos = frame.blockPosition();
        this.preExistingMapIds.clear();
        this.snapshotExistingMaps(player);

        this.queue.clear();
        this.queue.addAll(images);
        this.currentIndex = Math.max(0, Math.min(images.size() - 1, startIndex));
        this.isBatchMode = batchMode;
        this.usedTitlesLower.clear();
        this.active = true;
        this.paused = false;
        this.canvasSwappedToMain = false;
        this.midPaintingRestock = false;
        this.lastRestockSignature = "";
        this.restockRepeatsForState = 0;
        this.pendingContainers.clear();
        this.pendingTransfers.clear();
        this.splitSubStep = 0;
        this.waitTicks = 0;
        this.stateTicks = 0;
        this.clickCooldownTicks = 0;
        this.state = State.PREPARE_NEXT;
        this.statusText = batchMode
                ? "Batch starting (" + (this.currentIndex + 1) + "/" + this.queue.size() + ")..."
                : "Preparing...";
        player.sendSystemMessage(Component.literal(
                batchMode
                        ? "§d[AutoPalette] Starting folder batch (" + (this.queue.size() - this.currentIndex) + " images, starting at #" + (this.currentIndex + 1) + ")..."
                        : "§d[AutoPalette] Starting automated painting..."
        ));
        return true;
    }

    public void togglePause() {
        if (!this.active) {
            return;
        }
        this.paused = !this.paused;
        if (this.state == State.PAINTING && AutoPainter.INSTANCE.isActive()) {
            if (AutoPainter.INSTANCE.isPaused() != this.paused) {
                AutoPainter.INSTANCE.togglePause();
            }
        }
        if (this.client.player != null) {
            this.client.player.sendSystemMessage(Component.literal(
                    this.paused ? "§e[AutoPalette] Automation paused." : "§a[AutoPalette] Automation resumed."
            ));
        }
        this.statusText = this.paused ? "Paused" : "Resuming...";
    }

    public void stopByUser() {
        boolean wasActive = this.active;
        this.cleanupAndStop("Stopped by user");
        if (wasActive && this.client.player != null) {
            this.client.player.sendSystemMessage(Component.literal("§e[AutoPalette] Automation stopped."));
        }
    }

    private void stopWithError(String message) {
        if (this.client.player != null) {
            this.client.player.sendSystemMessage(Component.literal("§c[AutoPalette] " + message));
        }
        this.cleanupAndStop(message);
    }

    private void cleanupAndStop(String reason) {
        this.active = false;
        this.paused = false;
        this.state = State.IDLE;
        this.pendingContainers.clear();
        this.pendingTransfers.clear();
        this.splitSubStep = 0;
        if (AutoPainter.INSTANCE.isActive()) {
            AutoPainter.INSTANCE.stopPainting();
        }
        LocalPlayer player = this.client.player;
        if (player != null) {
            if (player.connection != null) {
                player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
            }
            if (this.client.level != null && player.containerMenu != player.inventoryMenu) {
                this.returnCarriedItemSafely(player, player.containerMenu);
                player.closeContainer();
            }
            this.restoreCanvasOffhandSafety(player);
        }
        this.statusText = reason == null ? "Idle" : reason;
    }

    private void restoreCanvasOffhandSafety(LocalPlayer player) {
        if (!this.canvasSwappedToMain) {
            return;
        }
        try {
            if (player.connection != null) {
                player.getInventory().setSelectedSlot(this.canvasReturnHotbarSlot);
                player.connection.send(new ServerboundSetCarriedItemPacket(this.canvasReturnHotbarSlot));
                player.connection.send(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                        BlockPos.ZERO,
                        Direction.DOWN
                ));
            }
        } catch (Exception ignored) {
        } finally {
            this.canvasSwappedToMain = false;
        }
    }

    public void clientTick() {
        if (!this.active || this.paused) {
            return;
        }
        LocalPlayer player = this.client.player;
        if (player == null || this.client.level == null || this.client.gameMode == null) {
            this.cleanupAndStop("Disconnected");
            return;
        }
        if (this.clickCooldownTicks > 0) {
            this.clickCooldownTicks--;
            return;
        }
        if (this.waitTicks > 0) {
            this.waitTicks--;
            return;
        }
        this.stateTicks++;

        switch (this.state) {
            case IDLE -> {
            }
            case PREPARE_NEXT -> this.tickPrepareNext(player);
            case DISMOUNT_EASEL -> this.tickDismount(player);
            case OPEN_CONTAINER -> this.tickOpenContainer(player);
            case WAIT_CONTAINER_OPEN -> this.tickWaitContainerOpen(player);
            case TRANSFER_CONTAINER -> this.tickTransferContainer(player);
            case CLOSE_CONTAINER -> this.tickCloseContainer(player);
            case ENSURE_CANVAS_PREP -> this.tickEnsureCanvasPrep(player);
            case ENSURE_CANVAS_SWAP_IN -> this.tickEnsureCanvasSwapIn(player);
            case ENSURE_CANVAS_CLICK -> this.tickEnsureCanvasClick(player);
            case ENSURE_CANVAS_WAIT_MAP -> this.tickEnsureCanvasWaitMap(player);
            case ENSURE_CANVAS_SWAP_OUT -> this.tickEnsureCanvasSwapOut(player);
            case MOUNT_EASEL -> this.tickMountEasel(player);
            case WAIT_EASEL_MOUNT -> this.tickWaitEaselMount(player);
            case PAINTING -> this.tickPainting();
            case SEND_SAVE -> this.tickSendSave(player);
            case WAIT_SAVE_CONFIRM -> this.tickWaitSaveConfirm(player);
            case WAIT_BETWEEN_STEPS -> {
                this.state = this.afterWaitState;
                this.stateTicks = 0;
            }
        }
    }

    private void tickPrepareNext(LocalPlayer player) {
        if (this.currentIndex >= this.queue.size()) {
            AutoPaletteConfig cfg = AutoPaletteConfig.get();
            if (this.isBatchMode) {
                cfg.batchStartIndex = 0;
                cfg.save();
            }
            player.sendSystemMessage(Component.literal(
                    this.isBatchMode
                            ? "§a[AutoPalette] Batch finished! Completed all " + this.queue.size() + " paintings."
                            : "§a[AutoPalette] Automated painting finished!"
            ));
            this.active = false;
            this.state = State.IDLE;
            this.statusText = "Batch Finished";
            return;
        }

        Path imagePath = this.queue.get(this.currentIndex);
        boolean loaded = ArtMapCache.INSTANCE.selectImage(imagePath);
        if (!loaded || !ArtMapCache.INSTANCE.hasActiveArtMap()) {
            this.stopWithError("Failed to load image: " + imagePath.getFileName());
            return;
        }

        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        String fileName = imagePath.getFileName().toString();
        if (cfg.autoTitleEnabled) {
            this.basePlannedTitle = ArtTitleFormatter.buildTitle(fileName, cfg.autoTitleCustomWord, this.usedTitlesLower);
        } else if (cfg.saveName != null && !cfg.saveName.isBlank()) {
            this.basePlannedTitle = this.isBatchMode
                    ? ArtTitleFormatter.buildTitle(fileName, cfg.saveName, this.usedTitlesLower)
                    : cfg.saveName.trim();
        } else {
            this.basePlannedTitle = ArtTitleFormatter.buildTitle(fileName, "", this.usedTitlesLower);
        }
        this.activeSaveTitle = this.basePlannedTitle;
        this.saveAttempt = 0;
        this.midPaintingRestock = false;
        this.lastRestockSignature = "";
        this.restockRepeatsForState = 0;

        Map<String, Integer> pixelCounts = new HashMap<>();
        for (ArtMapCache.MaterialEntry entry : ArtMapCache.INSTANCE.getMaterialsList()) {
            pixelCounts.put(entry.itemId, entry.count);
        }
        this.currentRequiredMap = ContainerTransferPlanner.computeRequiredItems(
                pixelCounts,
                cfg.infinitePaint,
                cfg.turboBucketFill && !cfg.supplyContainers.isEmpty()
        );

        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        boolean frameHasMap = frame != null && frame.getItem().getItem() == Items.FILLED_MAP;
        boolean hasAnyCanvas = hasOffhandBlankCanvas(player) || findBlankCanvasInInventory(player) != -1;
        this.currentNeedBlankCanvas = cfg.autoOffhandCanvas && !frameHasMap && !hasAnyCanvas;

        Map<String, Integer> deficits = ContainerTransferPlanner.computeDeficits(
                this.currentRequiredMap,
                countInventoryItems(player)
        );
        // Never block solely on optional bucket
        boolean missingEssential = false;
        for (String id : deficits.keySet()) {
            if (!"minecraft:bucket".equals(id)) {
                missingEssential = true;
                break;
            }
        }

        this.statusText = prefix() + "Preparing " + fileName;

        if ((missingEssential || this.currentNeedBlankCanvas) && !cfg.supplyContainers.isEmpty()) {
            this.queueSupplyContainers(player, ContainerPurpose.SUPPLY, State.ENSURE_CANVAS_PREP);
            if (!this.pendingContainers.isEmpty()) {
                this.transitionToContainerTrip(player);
                return;
            }
            this.stopWithError("Bound supply containers are out of reach (>4.9m or wrong dimension)!");
            return;
        }

        if (this.currentNeedBlankCanvas) {
            this.stopWithError("Need a blank ArtMap canvas (offhand, inventory, or a Supply container)!");
            return;
        }

        if (missingEssential && cfg.supplyContainers.isEmpty()) {
            // Check if partial work is still possible? In single mode with no supply chests, let AutoPainter report missing cleanly.
            this.statusText = prefix() + "Mounting easel...";
        }

        this.state = State.ENSURE_CANVAS_PREP;
        this.stateTicks = 0;
    }

    private void queueSupplyContainers(LocalPlayer player, ContainerPurpose purpose, State nextAfterAll) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        this.pendingContainers.clear();
        this.activeContainerPurpose = purpose;
        this.afterRestockState = nextAfterAll;
        if (purpose == ContainerPurpose.OUTPUT) {
            if (cfg.outputContainer != null && ContainerPicker.isWithinReach(player, cfg.outputContainer)) {
                this.pendingContainers.addLast(cfg.outputContainer);
            }
            return;
        }
        for (AutoPaletteConfig.ContainerPos cp : cfg.supplyContainers) {
            if (ContainerPicker.isWithinReach(player, cp)) {
                this.pendingContainers.addLast(cp);
            }
        }
    }

    private void transitionToContainerTrip(LocalPlayer player) {
        if (this.pendingContainers.isEmpty()) {
            this.state = this.afterRestockState;
            this.stateTicks = 0;
            return;
        }
        if (player.isPassenger()) {
            this.afterDismountState = State.OPEN_CONTAINER;
            this.dismountRetries = 0;
            this.state = State.DISMOUNT_EASEL;
            this.stateTicks = 0;
        } else {
            this.state = State.OPEN_CONTAINER;
            this.stateTicks = 0;
        }
    }

    private void tickDismount(LocalPlayer player) {
        if (!player.isPassenger()) {
            if (player.connection != null) {
                player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
            }
            this.waitTicks = 3;
            this.state = this.afterDismountState;
            this.stateTicks = 0;
            return;
        }
        this.statusText = prefix() + "Dismounting easel...";
        if (this.stateTicks == 1 || (this.stateTicks == 20 && this.dismountRetries < 2)) {
            this.dismountRetries++;
            player.connection.send(new ServerboundPlayerInputPacket(new Input(false, false, false, false, false, true, false)));
        } else if (this.stateTicks == 3 || this.stateTicks == 22) {
            player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        } else if (this.stateTicks > 45) {
            player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
            this.stopWithError("Could not dismount easel.");
        }
    }

    private void tickOpenContainer(LocalPlayer player) {
        if (this.pendingContainers.isEmpty()) {
            this.state = this.afterRestockState;
            this.stateTicks = 0;
            return;
        }
        if (player.isPassenger()) {
            this.afterDismountState = State.OPEN_CONTAINER;
            this.dismountRetries = 0;
            this.state = State.DISMOUNT_EASEL;
            this.stateTicks = 0;
            return;
        }
        this.activeContainerPos = this.pendingContainers.pollFirst();
        if (!ContainerPicker.isWithinReach(player, this.activeContainerPos)) {
            player.sendSystemMessage(Component.literal(
                    "§e[AutoPalette] Skipping out-of-range container " + this.activeContainerPos.shortCoords() + "."
            ));
            return;
        }

        // Clear any shift state so chest opens normally
        player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        BlockPos pos = new BlockPos(this.activeContainerPos.x, this.activeContainerPos.y, this.activeContainerPos.z);
        Vec3 center = Vec3.atCenterOf(pos);
        Direction face = closestFaceToward(center, player.getEyePosition());

        if (!AutoPaletteConfig.get().openContainersNoLook) {
            snapLookToward(player, center);
        }

        this.statusText = prefix() + (this.activeContainerPurpose == ContainerPurpose.OUTPUT ? "Depositing art " : "Opening ")
                + this.activeContainerPos.shortCoords();
        this.client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(center, face, pos, false));
        this.containerOpenSent = true;
        this.state = State.WAIT_CONTAINER_OPEN;
        this.stateTicks = 0;
    }

    private void tickWaitContainerOpen(LocalPlayer player) {
        if (player.containerMenu != player.inventoryMenu) {
            this.waitTicks = 4; // Let server finish syncing slots
            this.pendingTransfers.clear();
            this.splitSubStep = 0;
            this.activeSplitDst = -1;
            this.state = State.TRANSFER_CONTAINER;
            this.stateTicks = 0;
            return;
        }
        if (this.stateTicks > 30) {
            if (this.activeContainerPurpose == ContainerPurpose.OUTPUT) {
                this.stopWithError("Could not open Output container " + this.activeContainerPos.shortCoords() + " (move closer or disable NoLook).");
            } else {
                player.sendSystemMessage(Component.literal(
                        "§e[AutoPalette] Timed out opening " + this.activeContainerPos.shortCoords() + " — trying next container."
                ));
                this.state = this.pendingContainers.isEmpty() ? this.afterRestockState : State.OPEN_CONTAINER;
                this.stateTicks = 0;
            }
        }
    }

    private void tickTransferContainer(LocalPlayer player) {
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == player.inventoryMenu) {
            this.state = State.CLOSE_CONTAINER;
            this.stateTicks = 0;
            return;
        }

        if (this.pendingTransfers.isEmpty() && this.splitSubStep == 0) {
            if (this.stateTicks <= 1) {
                // First tick inside container: plan transfers from synced slots
                List<ContainerTransferPlanner.SlotSnapshot> snapshots = buildSlotSnapshots(menu);
                AutoPaletteConfig cfg = AutoPaletteConfig.get();
                List<ContainerTransferPlanner.TransferStep> plan;
                if (this.activeContainerPurpose == ContainerPurpose.OUTPUT) {
                    plan = ContainerTransferPlanner.planOutputDeposit(snapshots, this.preExistingMapIds);
                } else {
                    Set<String> paletteIds = getAllPaletteItemIds();
                    plan = ContainerTransferPlanner.planSupplyTransfer(
                            snapshots,
                            this.currentRequiredMap,
                            paletteIds,
                            cfg.infinitePaint,
                            this.currentNeedBlankCanvas,
                            Set.of()
                    );
                }
                this.pendingTransfers.addAll(plan);
                if (this.pendingTransfers.isEmpty()) {
                    this.state = State.CLOSE_CONTAINER;
                    this.stateTicks = 0;
                    return;
                }
            } else {
                this.state = State.CLOSE_CONTAINER;
                this.stateTicks = 0;
                return;
            }
        }

        ContainerTransferPlanner.TransferStep step = this.pendingTransfers.peekFirst();
        if (step == null) {
            this.state = State.CLOSE_CONTAINER;
            this.stateTicks = 0;
            return;
        }

        if (step.kind() == ContainerTransferPlanner.TransferStep.Kind.QUICK_MOVE
                || step.kind() == ContainerTransferPlanner.TransferStep.Kind.DEPOSIT_QUICK_MOVE) {
            this.client.gameMode.handleContainerInput(menu.containerId, step.menuSlot(), 0, ContainerInput.QUICK_MOVE, player);
            this.pendingTransfers.pollFirst();
            this.clickCooldownTicks = 2;
            return;
        }

        // Exact-1 split: 3 safe clicks (pickup all -> right-click 1 into empty player slot -> put remainder back)
        if (step.kind() == ContainerTransferPlanner.TransferStep.Kind.SPLIT_ONE) {
            if (this.splitSubStep == 0) {
                int containerSize = Math.max(0, menu.slots.size() - 36);
                if (step.menuSlot() < 0 || step.menuSlot() >= menu.slots.size()
                        || menu.slots.get(step.menuSlot()).getItem().isEmpty()) {
                    this.pendingTransfers.pollFirst();
                    this.activeSplitDst = -1;
                    return;
                }
                int dst = step.secondarySlot();
                if (dst < containerSize || dst >= menu.slots.size() || !menu.slots.get(dst).getItem().isEmpty()) {
                    dst = -1;
                    for (int i = containerSize; i < menu.slots.size(); i++) {
                        if (menu.slots.get(i).getItem().isEmpty()) {
                            dst = i;
                            break;
                        }
                    }
                }
                if (dst == -1) {
                    this.pendingTransfers.pollFirst();
                    this.activeSplitDst = -1;
                    return;
                }
                this.activeSplitDst = dst;
                this.client.gameMode.handleContainerInput(menu.containerId, step.menuSlot(), 0, ContainerInput.PICKUP, player);
                this.splitSubStep = 1;
                this.clickCooldownTicks = 2;
            } else if (this.splitSubStep == 1) {
                int dst = this.activeSplitDst;
                if (dst >= 0 && dst < menu.slots.size() && menu.slots.get(dst).getItem().isEmpty()) {
                    this.client.gameMode.handleContainerInput(menu.containerId, dst, 1, ContainerInput.PICKUP, player);
                }
                this.splitSubStep = 2;
                this.clickCooldownTicks = 2;
            } else {
                if (!menu.getCarried().isEmpty()) {
                    this.client.gameMode.handleContainerInput(menu.containerId, step.menuSlot(), 0, ContainerInput.PICKUP, player);
                }
                this.splitSubStep = 0;
                this.activeSplitDst = -1;
                this.pendingTransfers.pollFirst();
                this.clickCooldownTicks = 2;
            }
        }
    }

    private void tickCloseContainer(LocalPlayer player) {
        if (player.containerMenu != player.inventoryMenu) {
            this.returnCarriedItemSafely(player, player.containerMenu);
            player.closeContainer();
            this.waitTicks = 3;
        }

        if (this.activeContainerPurpose == ContainerPurpose.OUTPUT) {
            // Confirm no newly finished artworks remain un-deposited
            boolean leftOverMap = false;
            for (int i = 0; i < 36; i++) {
                ItemStack s = player.getInventory().getItem(i);
                if (isFinishedArtworkStack(s)) {
                    int id = getMapIdOf(s);
                    if (id >= 0 && !this.preExistingMapIds.contains(id)) {
                        leftOverMap = true;
                        break;
                    }
                }
            }
            if (leftOverMap) {
                this.stopWithError("Output container " + (this.activeContainerPos != null ? this.activeContainerPos.shortCoords() : "") + " appears full — artwork kept in inventory!");
                return;
            }
            this.advanceToNextImage(player);
            return;
        }

        // Update remaining canvas / deficit check after closing supply chest
        if (this.currentNeedBlankCanvas && (hasOffhandBlankCanvas(player) || findBlankCanvasInInventory(player) != -1)) {
            this.currentNeedBlankCanvas = false;
        }
        Map<String, Integer> deficits = ContainerTransferPlanner.computeDeficits(
                this.currentRequiredMap,
                countInventoryItems(player)
        );
        boolean stillMissingEssential = false;
        for (String id : deficits.keySet()) {
            if (!"minecraft:bucket".equals(id)) {
                stillMissingEssential = true;
                break;
            }
        }

        if ((stillMissingEssential || this.currentNeedBlankCanvas) && !this.pendingContainers.isEmpty()) {
            this.state = State.OPEN_CONTAINER;
            this.stateTicks = 0;
            return;
        }

        if (this.midPaintingRestock && stillMissingEssential) {
            // Check whether we at least got SOME of the missing items so we can do another trip;
            // if none at all, stop cleanly with a clear error.
            Set<String> invIds = countInventoryItems(player).keySet();
            boolean anyAvailable = false;
            for (String id : this.currentRequiredMap.keySet()) {
                if (!"minecraft:bucket".equals(id) && invIds.contains(id)) {
                    anyAvailable = true;
                    break;
                }
            }
            if (!anyAvailable) {
                this.stopWithError("Out of required materials in all Supply containers: " + deficits.keySet());
                return;
            }
        }

        this.state = this.afterRestockState;
        this.stateTicks = 0;
    }

    private void tickEnsureCanvasPrep(LocalPlayer player) {
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        if (frame == null) {
            this.stopWithError("Lost sight of ArtMap easel!");
            return;
        }
        if (frame.getItem().getItem() == Items.FILLED_MAP) {
            this.state = State.MOUNT_EASEL;
            this.stateTicks = 0;
            return;
        }
        if (!AutoPaletteConfig.get().autoOffhandCanvas) {
            this.stopWithError("Easel has no canvas! Place a canvas or enable Offhand Canvas in Auto tab.");
            return;
        }
        if (player.isPassenger()) {
            this.afterDismountState = State.ENSURE_CANVAS_PREP;
            this.dismountRetries = 0;
            this.state = State.DISMOUNT_EASEL;
            this.stateTicks = 0;
            return;
        }
        if (!hasOffhandBlankCanvas(player)) {
            if (this.stateTicks > 25) {
                this.stopWithError("Could not move blank canvas into offhand!");
                return;
            }
            int invSlot = findBlankCanvasInInventory(player);
            if (invSlot == -1) {
                this.stopWithError("No blank ArtMap canvas found in offhand or inventory!");
                return;
            }
            int menuSlot = (invSlot < 9) ? (36 + invSlot) : invSlot;
            this.client.gameMode.handleContainerInput(player.inventoryMenu.containerId, menuSlot, 0, ContainerInput.PICKUP, player);
            this.client.gameMode.handleContainerInput(player.inventoryMenu.containerId, InventoryMenu.SHIELD_SLOT, 0, ContainerInput.PICKUP, player);
            if (!player.inventoryMenu.getCarried().isEmpty()) {
                this.client.gameMode.handleContainerInput(player.inventoryMenu.containerId, menuSlot, 0, ContainerInput.PICKUP, player);
            }
            this.waitTicks = 4;
            return;
        }

        this.canvasReturnHotbarSlot = chooseEmptyHotbarSlot(player);
        this.state = State.ENSURE_CANVAS_SWAP_IN;
        this.stateTicks = 0;
    }

    private void tickEnsureCanvasSwapIn(LocalPlayer player) {
        this.statusText = prefix() + "Placing canvas...";
        player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        player.getInventory().setSelectedSlot(this.canvasReturnHotbarSlot);
        player.connection.send(new ServerboundSetCarriedItemPacket(this.canvasReturnHotbarSlot));
        player.connection.send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                BlockPos.ZERO,
                Direction.DOWN
        ));
        this.canvasSwappedToMain = true;
        this.waitTicks = 4;
        this.state = State.ENSURE_CANVAS_CLICK;
        this.stateTicks = 0;
    }

    private void tickEnsureCanvasClick(LocalPlayer player) {
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        if (frame == null) {
            this.restoreCanvasOffhandSafety(player);
            this.stopWithError("Lost sight of ArtMap easel!");
            return;
        }
        // Strictly non-shift interact so ArtMap NEVER breaks the easel!
        player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        player.connection.send(new ServerboundInteractPacket(frame.getId(), InteractionHand.MAIN_HAND, Vec3.ZERO, false));
        this.state = State.ENSURE_CANVAS_WAIT_MAP;
        this.stateTicks = 0;
    }

    private void tickEnsureCanvasWaitMap(LocalPlayer player) {
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        if (frame != null && frame.getItem().getItem() == Items.FILLED_MAP) {
            this.state = State.ENSURE_CANVAS_SWAP_OUT;
            this.stateTicks = 0;
            return;
        }
        if (this.stateTicks == 20 && frame != null) {
            player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
            player.connection.send(new ServerboundInteractPacket(frame.getId(), InteractionHand.MAIN_HAND, Vec3.ZERO, false));
        } else if (this.stateTicks > 40) {
            this.restoreCanvasOffhandSafety(player);
            this.stopWithError("Failed to place blank canvas onto easel!");
        }
    }

    private void tickEnsureCanvasSwapOut(LocalPlayer player) {
        this.restoreCanvasOffhandSafety(player);
        this.waitTicks = 4;
        this.state = State.MOUNT_EASEL;
        this.stateTicks = 0;
    }

    private void tickMountEasel(LocalPlayer player) {
        if (player.isPassenger()) {
            this.state = State.WAIT_EASEL_MOUNT;
            this.stateTicks = 0;
            return;
        }
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        if (frame == null || frame.getItem().getItem() != Items.FILLED_MAP) {
            this.state = State.ENSURE_CANVAS_PREP;
            this.stateTicks = 0;
            return;
        }
        this.statusText = prefix() + "Mounting easel...";
        player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        player.connection.send(new ServerboundInteractPacket(frame.getId(), InteractionHand.MAIN_HAND, Vec3.ZERO, false));
        this.mountRetries = 0;
        this.state = State.WAIT_EASEL_MOUNT;
        this.stateTicks = 0;
    }

    private void tickWaitEaselMount(LocalPlayer player) {
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        if (player.isPassenger() && frame != null && getLiveMapColors(frame) != null) {
            this.waitTicks = 4;
            this.launchAutoPainter();
            return;
        }
        if (this.stateTicks == 20 && this.mountRetries < 1 && frame != null) {
            this.mountRetries++;
            player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
            player.connection.send(new ServerboundInteractPacket(frame.getId(), InteractionHand.MAIN_HAND, Vec3.ZERO, false));
        } else if (this.stateTicks > 45) {
            this.stopWithError("Could not mount easel (ensure it has a canvas and is within reach).");
        }
    }

    private void launchAutoPainter() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);
        boolean allowPartial = !cfg.supplyContainers.isEmpty();
        boolean externalSave = this.isBatchMode || cfg.autoSave || cfg.outputContainer != null;

        this.state = State.PAINTING;
        this.stateTicks = 0;
        this.statusText = prefix() + "Painting " + ArtMapCache.INSTANCE.getSelectedImageName();

        AutoPainter.INSTANCE.startPaintingAutomated(
                ArtMapCache.INSTANCE.getMappedGrid(),
                cfg.speedMode,
                cfg.drawDelayTicks,
                cfg.turboClicksPerTick,
                cfg.turboFlowLines,
                cfg.turboBucketFill,
                cfg.smoothCam,
                cfg.rotationSpeed,
                ArtMapCache.PAINT_ORDERS[cfg.paintOrderIndex],
                cfg.autoVerify,
                cfg.autoSave,
                this.activeSaveTitle,
                ArtMapCache.INSTANCE.getSelectedImageName(),
                mode.displayName,
                allowPartial,
                externalSave,
                this
        );
    }

    private void tickPainting() {
        if (AutoPainter.INSTANCE.isActive()) {
            this.statusText = prefix() + AutoPainter.INSTANCE.getStatusText();
            return;
        }
        // AutoPainter finished/restocked/stopped via CompletionListener callbacks.
    }

    private void tickSendSave(LocalPlayer player) {
        this.statusText = prefix() + "Saving '" + this.activeSaveTitle + "'...";
        player.connection.sendCommand("artmap save " + this.activeSaveTitle);
        this.state = State.WAIT_SAVE_CONFIRM;
        this.stateTicks = 0;
    }

    private void tickWaitSaveConfirm(LocalPlayer player) {
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        boolean saved = !player.isPassenger() && (frame == null || frame.getItem().isEmpty());
        if (!saved && !player.isPassenger() && this.stateTicks >= 10) {
            saved = true;
        }
        if (saved) {
            this.waitTicks = 6;
            AutoPaletteConfig cfg = AutoPaletteConfig.get();
            if (cfg.outputContainer != null) {
                this.queueSupplyContainers(player, ContainerPurpose.OUTPUT, State.PREPARE_NEXT);
                if (this.pendingContainers.isEmpty()) {
                    this.stopWithError("Output container is out of reach (>4.9m or wrong dimension)! Artwork is in your inventory.");
                    return;
                }
                this.afterWaitState = State.OPEN_CONTAINER;
            } else {
                this.afterWaitState = State.WAIT_BETWEEN_STEPS;
                this.advanceToNextImage(player);
                return;
            }
            this.state = State.WAIT_BETWEEN_STEPS;
            this.stateTicks = 0;
            return;
        }
        if (this.stateTicks > 50) {
            this.saveAttempt++;
            if (this.saveAttempt <= 3) {
                this.activeSaveTitle = ArtTitleFormatter.buildRetryTitle(this.basePlannedTitle, this.saveAttempt + 1);
                player.sendSystemMessage(Component.literal(
                        "§e[AutoPalette] Save did not finish — retrying title '" + this.activeSaveTitle + "'..."
                ));
                this.state = State.SEND_SAVE;
                this.stateTicks = 0;
            } else {
                this.stopWithError("/artmap save failed after 3 retries (check title rules or permissions).");
            }
        }
    }

    private void advanceToNextImage(LocalPlayer player) {
        this.currentIndex++;
        if (this.isBatchMode) {
            AutoPaletteConfig cfg = AutoPaletteConfig.get();
            cfg.batchStartIndex = this.currentIndex < this.queue.size() ? this.currentIndex : 0;
            cfg.save();
        }
        if (this.currentIndex < this.queue.size()) {
            player.sendSystemMessage(Component.literal(
                    "§a[AutoPalette] Saved '" + this.activeSaveTitle + "' — advancing to #" + (this.currentIndex + 1) + "/" + this.queue.size() + "."
            ));
        }
        this.waitTicks = 10;
        this.afterWaitState = State.PREPARE_NEXT;
        this.state = State.WAIT_BETWEEN_STEPS;
        this.stateTicks = 0;
    }

    // =========================================================================
    // AutoPainter.CompletionListener
    // =========================================================================

    @Override
    public void onPaintingFinished(boolean completedAllPixels, String savedTitle) {
        if (!this.active) {
            return;
        }
        if (!completedAllPixels) {
            this.stopWithError("Painting ended with unmatched pixels — did not save or advance.");
            return;
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (this.isBatchMode || cfg.autoSave || cfg.outputContainer != null) {
            if (savedTitle != null && !savedTitle.isBlank()) {
                this.activeSaveTitle = savedTitle;
            }
            this.saveAttempt = 0;
            this.state = State.SEND_SAVE;
            this.stateTicks = 0;
        } else {
            this.active = false;
            this.state = State.IDLE;
            this.statusText = "Finished";
        }
    }

    @Override
    public void onNeedsRestock(Map<String, Integer> remainingMaterialCounts) {
        if (!this.active) {
            return;
        }
        LocalPlayer player = this.client.player;
        if (player == null) {
            this.cleanupAndStop("Disconnected");
            return;
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (cfg.supplyContainers.isEmpty()) {
            this.stopWithError("Missing materials (bind Supply containers in Auto tab): " + remainingMaterialCounts.keySet());
            return;
        }
        String sig = remainingMaterialCounts.toString();
        if (sig.equals(this.lastRestockSignature)) {
            this.restockRepeatsForState++;
            if (this.restockRepeatsForState >= 2) {
                this.stopWithError("No progress after restock — missing materials: " + remainingMaterialCounts.keySet());
                return;
            }
        } else {
            this.lastRestockSignature = sig;
            this.restockRepeatsForState = 0;
        }

        this.midPaintingRestock = true;
        this.currentRequiredMap = ContainerTransferPlanner.computeRequiredItems(
                remainingMaterialCounts, cfg.infinitePaint, false
        );
        this.currentNeedBlankCanvas = false;
        this.queueSupplyContainers(player, ContainerPurpose.SUPPLY, State.MOUNT_EASEL);
        if (this.pendingContainers.isEmpty()) {
            this.stopWithError("Supply containers out of reach for mid-painting restock!");
            return;
        }
        player.sendSystemMessage(Component.literal(
                "§d[AutoPalette] Restocking remaining " + remainingMaterialCounts.size() + " material(s)..."
        ));
        this.transitionToContainerTrip(player);
    }

    @Override
    public void onPaintingStopped(String reason) {
        if (!this.active) {
            return;
        }
        this.cleanupAndStop(reason == null ? "Stopped" : reason);
    }

    // =========================================================================
    // HUD Overlay
    // =========================================================================

    public void renderHud(GuiGraphicsExtractor context, DeltaTracker delta) {
        if (this.client.player == null || this.client.gui.screen() != null) {
            return;
        }
        String text = null;
        int accent = 0xFFEE88FF;
        if (ContainerPicker.INSTANCE.getMode() == ContainerPicker.PickMode.SUPPLY) {
            text = "§d[Pick Supply] §fRight-click chests to toggle · §eH§f to finish";
            accent = 0xFF55FF88;
        } else if (ContainerPicker.INSTANCE.getMode() == ContainerPicker.PickMode.OUTPUT) {
            text = "§d[Pick Output] §fRight-click chest for finished art · §eH§f to cancel";
            accent = 0xFFFFDD55;
        } else if (this.active) {
            text = "§dAutoPalette §f" + this.statusText;
            accent = this.paused ? 0xFFFFCC33 : 0xFFEE88FF;
        }
        if (text == null) {
            return;
        }
        int sw = this.client.getWindow().getGuiScaledWidth();
        int w = this.client.font.width(text) + 14;
        int x = (sw - w) / 2;
        int y = 6;
        context.fill(x, y, x + w, y + 16, 0xAA101012);
        context.outline(x, y, w, 16, (accent & 0x00FFFFFF) | 0x88000000);
        context.centeredText(this.client.font, text, sw / 2, y + 4, 0xFFFFFFFF);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private String prefix() {
        return this.isBatchMode ? "[" + (this.currentIndex + 1) + "/" + this.queue.size() + "] " : "";
    }

    private ItemFrame findEaselFrameNear(BlockPos anchor, double radius) {
        if (this.client.level == null || this.client.player == null) {
            return null;
        }
        AABB box = anchor != null
                ? new AABB(anchor).inflate(2.0)
                : this.client.player.getBoundingBox().inflate(radius);
        List<ItemFrame> frames = this.client.level.getEntitiesOfClass(
                ItemFrame.class,
                box,
                f -> f.getItem().isEmpty() || f.getItem().getItem() == Items.FILLED_MAP
        );
        if (frames.isEmpty()) {
            return null;
        }
        Vec3 ref = anchor != null ? Vec3.atCenterOf(anchor) : this.client.player.position();
        ItemFrame best = null;
        double bestDist = Double.MAX_VALUE;
        for (ItemFrame f : frames) {
            double d = f.position().distanceToSqr(ref);
            // Slightly prefer frames already holding a map if equidistant
            if (f.getItem().getItem() == Items.FILLED_MAP) {
                d -= 0.05;
            }
            if (d < bestDist) {
                bestDist = d;
                best = f;
            }
        }
        return best;
    }

    private byte[] getLiveMapColors(ItemFrame frame) {
        if (frame == null || this.client.level == null) {
            return null;
        }
        MapId mapId = frame.getItem().get(DataComponents.MAP_ID);
        if (mapId == null) {
            return null;
        }
        MapItemSavedData data = this.client.level.getMapData(mapId);
        return data != null ? data.colors : null;
    }

    private void snapshotExistingMaps(LocalPlayer player) {
        for (int i = 0; i < 36; i++) {
            int id = getMapIdOf(player.getInventory().getItem(i));
            if (id >= 0) this.preExistingMapIds.add(id);
        }
        int offId = getMapIdOf(player.getOffhandItem());
        if (offId >= 0) this.preExistingMapIds.add(offId);
    }

    private static int getMapIdOf(ItemStack stack) {
        if (stack.isEmpty() || stack.getItem() != Items.FILLED_MAP) {
            return -1;
        }
        MapId id = stack.get(DataComponents.MAP_ID);
        return id != null ? id.id() : -1;
    }

    public static boolean isBlankCanvasStack(ItemStack stack, boolean allowPlainPaperOrMap) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (stack.getItem() != Items.PAPER && stack.getItem() != Items.MAP) {
            return false;
        }
        if (allowPlainPaperOrMap) {
            return true;
        }
        if (stack.getHoverName().getString().toLowerCase(Locale.ROOT).contains("canvas")) {
            return true;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore != null) {
            for (Component line : lore.lines()) {
                if (line.getString().toLowerCase(Locale.ROOT).contains("canvas")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isFinishedArtworkStack(ItemStack stack) {
        if (stack == null || stack.isEmpty() || stack.getItem() != Items.FILLED_MAP) {
            return false;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore != null) {
            for (Component line : lore.lines()) {
                if (line.getString().toLowerCase(Locale.ROOT).contains("artwork")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasOffhandBlankCanvas(LocalPlayer player) {
        return isBlankCanvasStack(player.getOffhandItem(), true);
    }

    private static int findBlankCanvasInInventory(LocalPlayer player) {
        for (int i = 0; i < 36; i++) {
            if (isBlankCanvasStack(player.getInventory().getItem(i), false)) {
                return i;
            }
        }
        return -1;
    }

    private static int chooseEmptyHotbarSlot(LocalPlayer player) {
        for (int s = 8; s >= 0; s--) {
            if (player.getInventory().getItem(s).isEmpty()) {
                return s;
            }
        }
        return 8;
    }

    private static Map<String, Integer> countInventoryItems(LocalPlayer player) {
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (s.isEmpty()) continue;
            String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
            counts.merge(id, s.getCount(), Integer::sum);
        }
        return counts;
    }

    private static Set<String> getAllPaletteItemIds() {
        Set<String> ids = new HashSet<>();
        for (ArtMapPalette.PaletteEntry e : ArtMapPalette.getInstance().getBaseEntries()) {
            if (e.itemId != null && !e.itemId.isEmpty()) {
                ids.add(e.itemId);
            }
        }
        return ids;
    }

    private List<ContainerTransferPlanner.SlotSnapshot> buildSlotSnapshots(AbstractContainerMenu menu) {
        int total = menu.slots.size();
        int containerSize = Math.max(0, total - 36);
        List<ContainerTransferPlanner.SlotSnapshot> list = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            Slot slot = menu.slots.get(i);
            ItemStack s = slot.getItem();
            boolean isPlayer = i >= containerSize;
            String id = s.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
            list.add(new ContainerTransferPlanner.SlotSnapshot(
                    i,
                    id,
                    s.isEmpty() ? 0 : s.getCount(),
                    isPlayer,
                    isBlankCanvasStack(s, false),
                    isFinishedArtworkStack(s),
                    getMapIdOf(s)
            ));
        }
        return list;
    }

    private void returnCarriedItemSafely(LocalPlayer player, AbstractContainerMenu menu) {
        if (menu.getCarried().isEmpty()) {
            return;
        }
        int total = menu.slots.size();
        // Prefer an empty container or player slot so cursor item is NEVER dropped
        for (int i = 0; i < total; i++) {
            if (menu.slots.get(i).getItem().isEmpty()) {
                this.client.gameMode.handleContainerInput(menu.containerId, i, 0, ContainerInput.PICKUP, player);
                if (menu.getCarried().isEmpty()) {
                    return;
                }
            }
        }
    }

    private static Direction closestFaceToward(Vec3 blockCenter, Vec3 eyePos) {
        double dx = eyePos.x - blockCenter.x;
        double dy = eyePos.y - blockCenter.y;
        double dz = eyePos.z - blockCenter.z;
        double ax = Math.abs(dx);
        double ay = Math.abs(dy);
        double az = Math.abs(dz);
        if (ay >= ax && ay >= az) {
            return dy >= 0 ? Direction.UP : Direction.DOWN;
        }
        if (ax >= az) {
            return dx >= 0 ? Direction.EAST : Direction.WEST;
        }
        return dz >= 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static void snapLookToward(LocalPlayer player, Vec3 target) {
        Vec3 eye = player.getEyePosition();
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        double distXZ = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
        float pitch = (float) -(Mth.atan2(dy, distXZ) * (180.0 / Math.PI));
        player.setYRot(yaw);
        player.setXRot(pitch);
        player.connection.send(new ServerboundMovePlayerPacket.Rot(
                yaw, pitch, player.onGround(), player.horizontalCollision
        ));
    }
}
