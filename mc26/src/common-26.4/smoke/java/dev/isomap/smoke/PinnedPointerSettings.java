package dev.isomap.smoke;

import dev.isomap.client.ui.screen.SettingsScreen;
import dev.isomap.client.ui.widget.IsoButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Settings screen with the pointer pinned over one button, to show the hover state without moving the real cursor. */
final class PinnedPointerSettings extends SettingsScreen {
    PinnedPointerSettings() {
        super(null);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        IsoButton first = (IsoButton) children().stream().filter(c -> c instanceof IsoButton).skip(1).findFirst().orElse(null);
        // The extractor keeps the pointer position it was built with, so draw through one with the pinned pointer.
        GuiGraphicsExtractor pinned = new GuiGraphicsExtractor(Minecraft.getInstance(),
                Minecraft.getInstance().gameRenderer.gameRenderState().guiRenderState,
                first == null ? 0 : first.getX() + 4, first == null ? 0 : first.getY() + 4);
        super.extractRenderState(pinned);
    }
}
