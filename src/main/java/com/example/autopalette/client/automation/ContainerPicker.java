package com.example.autopalette.client.automation;

import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.gui.DrawScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * In-world container binding controller registered on {@code UseBlockCallback.EVENT}.
 * Allows toggling multiple Supply containers or picking a single Output container without
 * opening the container GUI.
 */
public final class ContainerPicker {
    public enum PickMode {
        NONE,
        SUPPLY,
        OUTPUT
    }

    public static final ContainerPicker INSTANCE = new ContainerPicker();
    public static final double MAX_REACH_SQ = 24.0;

    private PickMode mode = PickMode.NONE;

    private ContainerPicker() {
    }

    public PickMode getMode() {
        return this.mode;
    }

    public boolean isPicking() {
        return this.mode != PickMode.NONE;
    }

    public void startPicking(PickMode newMode) {
        this.mode = (newMode == null) ? PickMode.NONE : newMode;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || this.mode == PickMode.NONE) {
            return;
        }
        if (this.mode == PickMode.SUPPLY) {
            player.displayClientMessage(Component.literal(
                    "§d[AutoPalette] Right-click Supply containers to add/remove. Press H when done."
            ), false);
        } else {
            player.displayClientMessage(Component.literal(
                    "§d[AutoPalette] Right-click the Output container (for finished art). Press H to cancel."
            ), false);
        }
    }

    public void cancel() {
        this.mode = PickMode.NONE;
    }

    public static boolean isSupportedContainer(Level level, BlockPos pos) {
        if (level == null || pos == null) {
            return false;
        }
        Block block = level.getBlockState(pos).getBlock();
        if (block instanceof ChestBlock
                || block instanceof BarrelBlock
                || block instanceof ShulkerBoxBlock
                || block instanceof EnderChestBlock
                || block instanceof HopperBlock
                || block instanceof DispenserBlock) {
            return true;
        }
        BlockEntity be = level.getBlockEntity(pos);
        return be instanceof BaseContainerBlockEntity;
    }

    public static String getContainerLabel(Level level, BlockPos pos) {
        if (level == null || pos == null) {
            return "Container";
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof BaseContainerBlockEntity base && base.hasCustomName() && base.getCustomName() != null) {
            return base.getCustomName().getString();
        }
        return level.getBlockState(pos).getBlock().getName().getString();
    }

    public static String getDimensionId(Level level) {
        if (level == null) {
            return "minecraft:overworld";
        }
        return level.dimension().location().toString();
    }

    public static double distanceTo(LocalPlayer player, AutoPaletteConfig.ContainerPos pos) {
        if (player == null || pos == null) {
            return Double.POSITIVE_INFINITY;
        }
        return Math.sqrt(player.getEyePosition().distanceToSqr(Vec3.atCenterOf(new BlockPos(pos.x, pos.y, pos.z))));
    }

    public static boolean isWithinReach(LocalPlayer player, AutoPaletteConfig.ContainerPos pos) {
        if (player == null || pos == null || player.level() == null) {
            return false;
        }
        if (!pos.dimension.equals(getDimensionId(player.level()))) {
            return false;
        }
        return player.getEyePosition().distanceToSqr(Vec3.atCenterOf(new BlockPos(pos.x, pos.y, pos.z))) <= MAX_REACH_SQ;
    }

    public boolean addLookedAtContainer(PickMode targetMode) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !(mc.hitResult instanceof BlockHitResult bhr)) {
            return false;
        }
        return applyContainerPick(mc.player, mc.level, bhr.getBlockPos(), targetMode, false);
    }

    public InteractionResult onUseBlock(Player player, Level level, InteractionHand hand, BlockHitResult hitResult) {
        if (this.mode == PickMode.NONE || !level.isClientSide() || hand != InteractionHand.MAIN_HAND) {
            return InteractionResult.PASS;
        }
        BlockPos pos = hitResult.getBlockPos();
        if (!isSupportedContainer(level, pos)) {
            player.displayClientMessage(Component.literal("§e[AutoPalette] Not a supported container! Right-click a chest, barrel, shulker, hopper, or dispenser."), false);
            return InteractionResult.FAIL;
        }
        PickMode activeMode = this.mode;
        applyContainerPick(player, level, pos, activeMode, true);
        return InteractionResult.FAIL;
    }

    private boolean applyContainerPick(Player player, Level level, BlockPos pos, PickMode targetMode, boolean reopenOnOutput) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        String dim = getDimensionId(level);
        String label = getContainerLabel(level, pos);

        if (targetMode == PickMode.SUPPLY) {
            int existingIdx = -1;
            for (int i = 0; i < cfg.supplyContainers.size(); i++) {
                if (cfg.supplyContainers.get(i).sameBlock(pos.getX(), pos.getY(), pos.getZ(), dim)) {
                    existingIdx = i;
                    break;
                }
            }
            if (existingIdx >= 0) {
                cfg.supplyContainers.remove(existingIdx);
                cfg.save();
                player.displayClientMessage(Component.literal(
                        "§e[AutoPalette] Removed Supply " + label + " (" + pos.getX() + "," + pos.getY() + "," + pos.getZ() + ") · " + cfg.supplyContainers.size() + " bound."
                ), false);
            } else {
                cfg.supplyContainers.add(new AutoPaletteConfig.ContainerPos(pos.getX(), pos.getY(), pos.getZ(), dim, label));
                cfg.save();
                player.displayClientMessage(Component.literal(
                        "§a[AutoPalette] Added Supply " + label + " (" + pos.getX() + "," + pos.getY() + "," + pos.getZ() + ") · " + cfg.supplyContainers.size() + " bound."
                ), false);
            }
            return true;
        }

        if (targetMode == PickMode.OUTPUT) {
            cfg.outputContainer = new AutoPaletteConfig.ContainerPos(pos.getX(), pos.getY(), pos.getZ(), dim, label);
            cfg.activeTab = 2;
            cfg.save();
            this.mode = PickMode.NONE;
            player.displayClientMessage(Component.literal(
                    "§a[AutoPalette] Output set to " + label + " (" + pos.getX() + "," + pos.getY() + "," + pos.getZ() + ")."
            ), false);
            if (reopenOnOutput) {
                Minecraft mc = Minecraft.getInstance();
                mc.execute(() -> mc.setScreen(new DrawScreen()));
            }
            return true;
        }
        return false;
    }
}
