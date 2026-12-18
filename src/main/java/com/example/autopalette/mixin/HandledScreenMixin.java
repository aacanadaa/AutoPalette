/* Port changes for Minecraft 26.2: Copyright (c) 2026 NeonDev.
   MIT terms: LICENSE-NeonDev-MIT; original work: Apache 2.0. */
package com.example.autopalette.mixin;

import com.example.autopalette.client.util.MaterialHighlighter;
import net.minecraft.client.gui.GuiGraphicsExtractor;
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
    @Inject(method = "extractSlot", at = @At("HEAD"))
    private void autopalette$highlightSlotBack(GuiGraphicsExtractor context, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        if (!MaterialHighlighter.isActive()) return;
        ItemStack stack = slot.getItem();
        if (stack.isEmpty()) return;
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if (!MaterialHighlighter.shouldHighlight(itemId)) return;
        int fillColor = MaterialHighlighter.isFocusedItem(itemId) ? 0x80FFCC22 : 0x5522EE55;
        context.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, fillColor);
    }

    @Inject(method = "extractSlot", at = @At("TAIL"))
    private void autopalette$highlightSlotBorder(GuiGraphicsExtractor context, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        if (!MaterialHighlighter.isActive()) return;
        ItemStack stack = slot.getItem();
        if (stack.isEmpty()) return;
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if (!MaterialHighlighter.shouldHighlight(itemId)) return;
        int borderColor = MaterialHighlighter.isFocusedItem(itemId) ? 0xFFFFDD33 : 0xFF55FF55;
        context.outline(slot.x, slot.y, 16, 16, borderColor);
    }
}
