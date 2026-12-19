package dev.donut.client.auction;

import dev.donut.client.config.ClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads visible Auction House listings and ranks likely bargains; never interacts with purchase controls. */
public final class AuctionHouseScanner {
    private static final Pattern PRICE = Pattern.compile("\\$\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*([kKmMbB]?)\\b");
    private static final int MIN_COMPARABLES = 3;
    private final ClientConfig config;
    private List<Deal> deals = List.of();
    private int visibleListings;
    private boolean auctionHouseOpen;
    private long currentBalance;

    public AuctionHouseScanner(ClientConfig config) { this.config = config; }
    public List<Deal> deals() { return deals; }
    public int visibleListings() { return visibleListings; }
    public boolean isAuctionHouseOpen() { return auctionHouseOpen; }
    public long currentBalance() { return currentBalance; }
    public long spendingLimit() { return currentBalance * config.auctionHouseFlipper.maxSpendPercent / 100; }
    public void clear() { deals = List.of(); visibleListings = 0; auctionHouseOpen = false; }

    public void tick(Minecraft mc, long balance) {
        currentBalance = Math.max(0, balance);
        if (!config.auctionHouseFlipper.enabled || mc.player == null
                || !(mc.screen instanceof AbstractContainerScreen<?> screen) || !isAuctionTitle(screen.getTitle().getString())) {
            clear();
            return;
        }
        auctionHouseOpen = true;
        var slots = mc.player.containerMenu.slots;
        int listingSlotCount = Math.max(0, slots.size() - 36);
        Map<String, List<Listing>> groups = new HashMap<>();
        List<Listing> listings = new ArrayList<>();
        for (int i = 0; i < listingSlotCount; i++) {
            ItemStack stack = slots.get(i).getItem();
            if (stack.isEmpty()) continue;
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore == null) continue;
            Long price = null;
            List<String> comparableLore = new ArrayList<>();
            for (var line : lore.lines()) {
                String text = line.getString().trim();
                Long parsed = parsePrice(text);
                if (parsed != null) price = parsed;
                else if (!text.isBlank()) comparableLore.add(text.toLowerCase(Locale.ROOT));
            }
            if (price == null || price <= 0) continue;
            String name = stack.getHoverName().getString().trim();
            if (name.isBlank()) continue;
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            String key = itemId + "|" + name.toLowerCase(Locale.ROOT) + "|" + stack.getCount() + "|" + String.join("|", comparableLore);
            Listing listing = new Listing(name, price);
            listings.add(listing);
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(listing);
        }
        visibleListings = listings.size();
        List<Deal> found = new ArrayList<>();
        for (var group : groups.values()) {
            if (group.size() < MIN_COMPARABLES) continue;
            List<Long> prices = group.stream().map(Listing::price).sorted().toList();
            long market = median(prices);
            for (Listing listing : group) {
                long profit = market - listing.price;
                int discount = market <= 0 ? 0 : (int) Math.floor((profit * 100.0) / market);
                if (listing.price() <= spendingLimit() && currentBalance > 0
                        && discount >= config.auctionHouseFlipper.discountPercent && profit >= config.auctionHouseFlipper.minimumProfit) {
                    found.add(new Deal(listing.name, listing.price, market, profit, discount, group.size()));
                }
            }
        }
        found.sort(Comparator.comparingInt((Deal deal) -> targetPriority(deal.itemName())).reversed()
                .thenComparing(Comparator.comparingLong(Deal::estimatedProfit).reversed())
                .thenComparingLong(Deal::askingPrice));
        deals = List.copyOf(found);
    }

    private static int targetPriority(String name) {
        String value = name.toLowerCase(Locale.ROOT);
        if (value.contains("totem of undying")) return 100;
        if (value.contains("shulker box")) return 95;
        if (value.contains("golden apple")) return 90;
        if (value.contains("bone meal")) return 85;
        if (value.contains("bone block")) return 80;
        if (value.contains("glass")) return 75;
        if (value.contains("iron block")) return 70;
        if (value.contains("gold ingot")) return 65;
        if (value.contains("moss")) return 60;
        return 0;
    }

    private static boolean isAuctionTitle(String title) {
        String value = title == null ? "" : title.toLowerCase(Locale.ROOT);
        return value.contains("auction") || value.contains("marketplace") || value.equals("market");
    }

    /** Supports plain values and k/m/b suffixes (for example $2.5m). */
    public static Long parsePrice(String line) {
        if (line == null) return null;
        Matcher matcher = PRICE.matcher(line);
        if (!matcher.find()) return null;
        try {
            double amount = Double.parseDouble(matcher.group(1).replace(",", ""));
            double multiplier = switch (matcher.group(2).toLowerCase(Locale.ROOT)) {
                case "k" -> 1_000d;
                case "m" -> 1_000_000d;
                case "b" -> 1_000_000_000d;
                default -> 1d;
            };
            double result = amount * multiplier;
            if (!Double.isFinite(result) || result <= 0 || result > Long.MAX_VALUE) return null;
            return Math.round(result);
        } catch (NumberFormatException ignored) { return null; }
    }

    private static long median(List<Long> sorted) {
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 0
                ? Math.round((sorted.get(middle - 1) / 2.0) + (sorted.get(middle) / 2.0))
                : sorted.get(middle);
    }

    private record Listing(String name, long price) { }
    public record Deal(String itemName, long askingPrice, long estimatedMarketPrice,
                       long estimatedProfit, int discountPercent, int comparableCount) { }
}
