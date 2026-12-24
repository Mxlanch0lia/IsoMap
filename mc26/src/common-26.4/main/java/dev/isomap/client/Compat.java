package dev.isomap.client;

import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;

/** The few calls whose shape differs between Minecraft 26.1, 26.3 and 26.4. This is the 26.4 side. */
public final class Compat {
    private Compat() {}

    @Nullable
    public static Screen screen(Minecraft mc) {
        return mc.gui.screen();
    }

    public static void setScreen(Minecraft mc, @Nullable Screen screen) {
        mc.gui.setScreen(screen);
    }

    /** The camera the level is drawn from. */
    public static net.minecraft.client.Camera camera(Minecraft mc) {
        return mc.gameRenderer.mainCamera();
    }

    /** The projection the level was last drawn with. */
    public static org.joml.Matrix4f cameraProjection(Minecraft mc) {
        return mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState.projectionMatrix;
    }

    /** F1: the player hid the HUD. */
    public static boolean hudHidden(Minecraft mc) {
        return mc.gui.hud.isHidden();
    }

    /** Version-independent clamp for the shared UI code. */
    public static int clamp(int value, int min, int max) {
        return Math.clamp(value, min, max);
    }

    public static float clamp(float value, float min, float max) {
        return Math.clamp(value, min, max);
    }

    public static double clamp(double value, double min, double max) {
        return Math.clamp(value, min, max);
    }

    /** A UI sound made from a sound event that is not in the registry. */
    public static SimpleSoundInstance uiSound(SoundEvent event, float pitch, float volume) {
        return SimpleSoundInstance.forUI(Holder.direct(event), pitch, volume);
    }
}
