package dev.isomap.client.integration;

import dev.isomap.IsoMap;
import java.lang.reflect.Method;
import java.util.OptionalInt;
import java.util.UUID;
import javax.annotation.Nullable;

/**
 * Guild colours from the GuildCraft mod, when it is installed. GuildCraft is looked up by name, so IsoMap neither needs
 * it nor breaks without it: on Fabric, on Minecraft 26 or without the mod every player simply has no guild colour.
 */
public final class GuildColors {
    private static final String API = "dev.guildcraft.api.GuildCraftClientApi";
    @Nullable
    private static final Method GUILD_COLOR = find();
    private static boolean failed;

    private GuildColors() {}

    @Nullable
    private static Method find() {
        try {
            Class<?> api = Class.forName(API, true, GuildColors.class.getClassLoader());
            return api.getMethod("guildColor", UUID.class);
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    /** Whether GuildCraft is there to ask. */
    public static boolean available() {
        return GUILD_COLOR != null && !failed;
    }

    /** The player's guild colour as 0xRRGGBB, or empty. */
    public static OptionalInt of(UUID player) {
        if (!available()) {
            return OptionalInt.empty();
        }
        try {
            return (OptionalInt) GUILD_COLOR.invoke(null, player);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // One warning, then IsoMap stops asking: a changed GuildCraft must not spam the log every frame.
            failed = true;
            IsoMap.LOGGER.warn("GuildCraft guild colours are not available", e);
            return OptionalInt.empty();
        }
    }
}
