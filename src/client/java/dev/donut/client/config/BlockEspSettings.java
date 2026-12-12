package dev.donut.client.config;

/** Vanilla 1.21.11 seed prediction preferences. Keep seeds as text to preserve all 64 bits in JSON. */
public final class BlockEspSettings {
    public static final String DEFAULT_SEED = "6608149111735331168";
    public boolean enabled, favorite;
    public String seed = DEFAULT_SEED;
    public boolean emerald = true, coal = true, ancientDebris = true, tracers, showHud = true;
    public int radius = 4, emeraldColor = 0x55EE88, coalColor = 0xA7B7CB, ancientDebrisColor = 0xE68A35, opacity = 210;

    public static long parseSeed(String text) {
        if (text == null || !text.trim().matches("-?[0-9]{1,19}"))
            throw new IllegalArgumentException("Enter a signed 64-bit numeric world seed.");
        try { return Long.parseLong(text.trim()); }
        catch (NumberFormatException error) { throw new IllegalArgumentException("Seed is outside the signed 64-bit range."); }
    }

    public void sanitize() {
        // Preserve invalid input so the module reports it instead of silently predicting a different world.
        if (seed == null) seed = "";
        seed = seed.trim();
        if (seed.length() > 64) seed = seed.substring(0, 64);
        radius = Math.clamp(radius, 1, 8);
        opacity = Math.clamp(opacity, 0, 255);
        emeraldColor &= 0xFFFFFF;
        coalColor &= 0xFFFFFF;
        ancientDebrisColor &= 0xFFFFFF;
    }
}
