package com.example.autopalette.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Base screen for fixed-layout panels that automatically centers and scales down
 * when the Minecraft window / default Auto GUI scale is smaller than the panel.
 * <p>
 * All subclass widgets, drawing, and hit-testing operate in local logical coordinates
 * {@code (0..panelWidth, 0..panelHeight)}.
 */
public abstract class ScaledPanelScreen extends Screen {
    protected final int panelWidth;
    protected final int panelHeight;

    private float panelScale = 1.0f;
    private float panelOffsetX = 0.0f;
    private float panelOffsetY = 0.0f;

    protected ScaledPanelScreen(Component title, int panelWidth, int panelHeight) {
        super(title);
        this.panelWidth = panelWidth;
        this.panelHeight = panelHeight;
    }

    protected static void drawOutline(GuiGraphics context, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0) return;
        context.fill(x, y, x + w, y + 1, color);
        if (h > 1) {
            context.fill(x, y + h - 1, x + w, y + h, color);
        }
        if (h > 2) {
            context.fill(x, y + 1, x + 1, y + h - 1, color);
            if (w > 1) {
                context.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
            }
        }
    }

    protected float getPanelScale() {
        return this.panelScale;
    }

    protected void updatePanelTransform() {
        float marginX = this.width >= 380 ? 6.0f : 3.0f;
        float marginY = this.height >= 260 ? 6.0f : 3.0f;
        float availW = Math.max(64.0f, this.width - marginX * 2.0f);
        float availH = Math.max(64.0f, this.height - marginY * 2.0f);

        float rawScale = Math.min(1.0f, Math.min(availW / this.panelWidth, availH / this.panelHeight));
        // Snap near-1.0 scales to exact 1.0 for crisp pixel-aligned text
        this.panelScale = rawScale >= 0.99f ? 1.0f : Math.max(0.35f, rawScale);

        float renderedW = this.panelWidth * this.panelScale;
        float renderedH = this.panelHeight * this.panelScale;
        // Round offset to whole pixels so 1.0x renders sharp without subpixel shimmer
        this.panelOffsetX = Math.round((this.width - renderedW) * 0.5f);
        this.panelOffsetY = Math.round((this.height - renderedH) * 0.5f);
    }

    protected double toLocalX(double screenX) {
        return (screenX - this.panelOffsetX) / this.panelScale;
    }

    protected double toLocalY(double screenY) {
        return (screenY - this.panelOffsetY) / this.panelScale;
    }

    protected int toLocalMouseX(int screenX) {
        return (int) Math.floor(this.toLocalX(screenX));
    }

    protected int toLocalMouseY(int screenY) {
        return (int) Math.floor(this.toLocalY(screenY));
    }

    @Override
    protected void init() {
        this.updatePanelTransform();
        this.initPanel();
    }

    protected abstract void initPanel();

    @Override
    public void renderBackground(GuiGraphics context, int mouseX, int mouseY, float delta) {
        // Rendered once in unscaled screen space inside render() before pushMatrix()
        // so super.render() in extractWidgets() never shrinks the fullscreen backdrop.
    }

    protected void extractBackdrop(GuiGraphics context, float delta) {
        if (this.minecraft.level == null) {
            this.renderPanorama(context, delta);
        }
        this.renderBlurredBackground(context);
        context.fill(0, 0, this.width, this.height, 0x38000000);
    }

    protected abstract void extractPanel(GuiGraphics context, int mouseX, int mouseY, float delta);

    /**
     * Render overlays that must remain in unscaled screen coordinates (e.g. tooltips).
     */
    protected void extractScreenOverlays(GuiGraphics context, int screenMouseX, int screenMouseY) {
    }

    @Override
    public final void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
        this.updatePanelTransform();
        this.extractBackdrop(context, delta);

        int localMouseX = this.toLocalMouseX(mouseX);
        int localMouseY = this.toLocalMouseY(mouseY);

        context.pose().pushMatrix();
        context.pose().translate(this.panelOffsetX, this.panelOffsetY);
        context.pose().scale(this.panelScale, this.panelScale);
        this.extractPanel(context, localMouseX, localMouseY, delta);
        context.pose().popMatrix();

        this.extractScreenOverlays(context, mouseX, mouseY);
    }

    protected final void extractWidgets(GuiGraphics context, int localMouseX, int localMouseY, float delta) {
        super.render(context, localMouseX, localMouseY, delta);
    }

    @Override
    public final boolean mouseClicked(double mouseX, double mouseY, int button) {
        return this.onPanelMouseClicked(this.toLocalX(mouseX), this.toLocalY(mouseY), button);
    }

    protected boolean onPanelMouseClicked(double localX, double localY, int button) {
        return super.mouseClicked(localX, localY, button);
    }

    @Override
    public final boolean mouseReleased(double mouseX, double mouseY, int button) {
        return this.onPanelMouseReleased(this.toLocalX(mouseX), this.toLocalY(mouseY), button);
    }

    protected boolean onPanelMouseReleased(double localX, double localY, int button) {
        return super.mouseReleased(localX, localY, button);
    }

    @Override
    public final boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        return this.onPanelMouseDragged(
                this.toLocalX(mouseX),
                this.toLocalY(mouseY),
                button,
                dragX / this.panelScale,
                dragY / this.panelScale
        );
    }

    protected boolean onPanelMouseDragged(double localX, double localY, int button, double localDragX, double localDragY) {
        return super.mouseDragged(localX, localY, button, localDragX, localDragY);
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        super.mouseMoved(this.toLocalX(mouseX), this.toLocalY(mouseY));
    }

    @Override
    public final boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        return this.onPanelMouseScrolled(this.toLocalX(mouseX), this.toLocalY(mouseY), horizontalAmount, verticalAmount);
    }

    protected boolean onPanelMouseScrolled(double localX, double localY, double horizontalAmount, double verticalAmount) {
        return super.mouseScrolled(localX, localY, horizontalAmount, verticalAmount);
    }

    protected final boolean superMouseClickedLocal(double localX, double localY, int button) {
        return super.mouseClicked(localX, localY, button);
    }

    protected final boolean superMouseReleasedLocal(double localX, double localY, int button) {
        return super.mouseReleased(localX, localY, button);
    }

    protected final boolean superMouseDraggedLocal(double localX, double localY, int button, double localDragX, double localDragY) {
        return super.mouseDragged(localX, localY, button, localDragX, localDragY);
    }

    protected final boolean superMouseScrolledLocal(double localX, double localY, double horizontalAmount, double verticalAmount) {
        return super.mouseScrolled(localX, localY, horizontalAmount, verticalAmount);
    }

    protected String trimToWidth(String text, int maxPx) {
        if (this.font.width(text) <= maxPx) return text;
        String s = text;
        while (s.length() > 3 && this.font.width(s + "...") > maxPx) {
            s = s.substring(0, s.length() - 1);
        }
        return s + "...";
    }
}
