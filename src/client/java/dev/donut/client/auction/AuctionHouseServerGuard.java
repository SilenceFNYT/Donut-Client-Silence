package dev.donut.client.auction;

import net.minecraft.client.Minecraft;

import java.util.Locale;

/** Strict host allowlist for auction automation on the user's private server. */
public final class AuctionHouseServerGuard {
    public static final String PRIVATE_HOST = "fuckthejailbreak.com";

    private AuctionHouseServerGuard() { }

    public static boolean isPrivateServer(Minecraft client) {
        if (client == null || client.getCurrentServer() == null || client.getCurrentServer().ip == null) return false;
        return normalize(client.getCurrentServer().ip).equals(PRIVATE_HOST);
    }

    public static boolean supportsBalanceTracking(Minecraft client) {
        if (client == null || client.getCurrentServer() == null || client.getCurrentServer().ip == null) return false;
        String host = normalize(client.getCurrentServer().ip);
        return host.equals(PRIVATE_HOST) || host.equals("donutsmp.net") || host.endsWith(".donutsmp.net");
    }

    private static String normalize(String address) {
        String value = address.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("[")) {
            int end = value.indexOf(']');
            if (end >= 0) value = value.substring(1, end);
        } else {
            int colon = value.lastIndexOf(':');
            if (colon > 0 && value.indexOf(':') == colon) value = value.substring(0, colon);
        }
        while (value.endsWith(".")) value = value.substring(0, value.length() - 1);
        return value;
    }
}