package dev.donut.client.auction;

import net.minecraft.client.Minecraft;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Periodically refreshes the player's DonutSMP balance using the harmless /bal query. */
public final class BalanceTracker {
    private static final long REFRESH_TICKS = 6_000L; // five minutes at 20 TPS
    private static final Pattern BALANCE = Pattern.compile("(?i)(?:balance|bal)[^0-9]{0,32}\\$?\\s*([0-9][0-9,]*)");
    private long balance;
    private long ticks;
    private long lastRequest = -REFRESH_TICKS + 40;

    public long balance() { return balance; }

    public void tick(Minecraft client, boolean enabled) {
        if (!enabled || client.player == null || client.getCurrentServer() == null) return;
        String address = client.getCurrentServer().ip == null ? "" : client.getCurrentServer().ip.toLowerCase(java.util.Locale.ROOT);
        if (!address.contains("donutsmp")) return;
        ticks++;
        if (ticks - lastRequest < REFRESH_TICKS || client.screen != null) return;
        client.player.connection.sendCommand("bal");
        lastRequest = ticks;
    }

    public void onMessage(String message) {
        if (message == null) return;
        Matcher matcher = BALANCE.matcher(message);
        if (!matcher.find()) return;
        try {
            String digits = matcher.group(1).replace(",", "");
            long parsed = Long.parseLong(digits);
            if (parsed >= 0) balance = parsed;
        } catch (NumberFormatException ignored) { }
    }
}
