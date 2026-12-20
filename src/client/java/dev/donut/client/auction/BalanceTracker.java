package dev.donut.client.auction;

import net.minecraft.client.Minecraft;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Tracks the player's DonutSMP money balance from /bal responses. */
public final class BalanceTracker {
    private static final long REFRESH_TICKS = 6_000L; // five minutes at 20 TPS
    private static final long RESPONSE_WINDOW_MS = 20_000L;

    private static final Pattern LABELED_BALANCE = Pattern.compile(
            "(?i)\\b(?:balance|bal|money)\\b[^0-9]{0,64}\\$?\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)");
    private static final Pattern DOLLAR_AMOUNT = Pattern.compile(
            "\\$\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)");
    private static final Pattern NUMBER = Pattern.compile(
            "(?<![\\w])([0-9][0-9,]*(?:\\.[0-9]+)?)(?![\\w])");

    private long balance;
    private long ticks;
    private long lastRequest = -REFRESH_TICKS + 40;
    private long pendingUntilMs;

    public long balance() {
        return balance;
    }

    /** Requests a fresh balance after an automated transaction. */
    public void requestNow(Minecraft client) {
        if (client == null || client.player == null || !AuctionHouseServerGuard.supportsBalanceTracking(client)) return;
        markRequest();
        lastRequest = ticks;
        client.player.connection.sendCommand("bal");
    }

    public void tick(Minecraft client, boolean enabled) {
        if (!enabled || client.player == null || client.getCurrentServer() == null) return;

        if (!AuctionHouseServerGuard.supportsBalanceTracking(client)) return;

        ticks++;
        if (ticks - lastRequest < REFRESH_TICKS || client.screen != null) return;

        markRequest();
        client.player.connection.sendCommand("bal");
        lastRequest = ticks;
    }

    /** Called for commands typed by the player, so a manual /bal refresh works too. */
    public void onCommand(String command) {
        if (command == null) return;
        String trimmed = command.trim();
        if (trimmed.isEmpty()) return;

        String name = trimmed.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        if (name.equals("bal") || name.equals("balance")) {
            markRequest();
            lastRequest = ticks;
        }
    }

    private void markRequest() {
        pendingUntilMs = System.currentTimeMillis() + RESPONSE_WINDOW_MS;
    }

    public void onMessage(String message) {
        if (message == null || pendingUntilMs == 0) return;
        if (System.currentTimeMillis() > pendingUntilMs) {
            pendingUntilMs = 0;
            return;
        }

        String text = message.replace('\u00A0', ' ').trim();
        if (text.isEmpty()) return;

        String amount = findAmount(LABELED_BALANCE, text);
        if (amount == null) amount = findAmount(DOLLAR_AMOUNT, text);

        if (amount == null) {
            // Some server formats return only the full number. Accept it only when
            // this message contains exactly one number and a /bal request is pending.
            Matcher numbers = NUMBER.matcher(text);
            if (!numbers.find()) return;
            amount = numbers.group(1);
            if (numbers.find()) return;
        }

        updateBalance(amount);
    }

    private static String findAmount(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    private void updateBalance(String amount) {
        try {
            BigDecimal parsed = new BigDecimal(amount.replace(",", ""));
            long value = parsed.setScale(0, RoundingMode.DOWN).longValueExact();
            if (value >= 0) {
                balance = value;
                pendingUntilMs = 0;
            }
        } catch (NumberFormatException | ArithmeticException ignored) {
            // Ignore malformed or out-of-range chat text.
        }
    }
}
