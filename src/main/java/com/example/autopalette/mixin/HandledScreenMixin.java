/* Port changes for Minecraft 26.2: Copyright (c) 2026 NeonDev.
   MIT terms: LICENSE-NeonDev-MIT; original work: Apache 2.0. */
package com.example.autopalette.mixin;

import com.example.autopalette.client.util.MaterialHighlighter;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractContainerScreen.class)
public class HandledScreenMixin {
    @Inject(method = "renderSlot", at = @At("HEAD"))
    private void autopalette$highlightSlotBack(GuiGraphics context, Slot slot, CallbackInfo ci) {
        if (!MaterialHighlighter.isActive()) return;
        ItemStack stack = slot.getItem();
        if (stack.isEmpty()) return;
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if (!MaterialHighlighter.shouldHighlight(itemId)) return;
        int fillColor = MaterialHighlighter.isFocusedItem(itemId) ? 0x80FFCC22 : 0x5522EE55;
        context.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, fillColor);
    }

    @Inject(method = "renderSlot", at = @At("TAIL"))
    private void autopalette$highlightSlotBorder(GuiGraphics context, Slot slot, CallbackInfo ci) {
        if (!MaterialHighlighter.isActive()) return;
        ItemStack stack = slot.getItem();
        if (stack.isEmpty()) return;
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if (!MaterialHighlighter.shouldHighlight(itemId)) return;
        int borderColor = MaterialHighlighter.isFocusedItem(itemId) ? 0xFFFFDD33 : 0xFF55FF55;
        int x = slot.x;
        int y = slot.y;
        context.fill(x, y, x + 16, y + 1, borderColor);
        context.fill(x, y + 15, x + 16, y + 16, borderColor);
        context.fill(x, y + 1, x + 1, y + 15, borderColor);
        context.fill(x + 15, y + 1, x + 16, y + 15, borderColor);
    }
}
