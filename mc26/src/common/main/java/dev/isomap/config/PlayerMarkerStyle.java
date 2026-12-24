package dev.isomap.config;

/** How other players are marked on the map: a coloured dot, or the face of their skin. */
public enum PlayerMarkerStyle implements Labeled {
    DOT,
    HEAD;

    @Override
    public String labelKey() {
        return "isomap.player_style." + name().toLowerCase(java.util.Locale.ROOT);
    }
}
