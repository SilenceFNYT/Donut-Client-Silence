package dev.donut.client.auction;

import dev.donut.client.config.ClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Browses AH pages and ranks likely bargains. Purchases and relisting remain manual. */
public final class AuctionHouseScanner {
    private static final Pattern PRICE = Pattern.compile("\\$\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*([kKmMbB]?)\\b");
    private static final Pattern PAGE = Pattern.compile("(?i)page\\s*(\\d+)");
    private static final int MIN_COMPARABLES = 2;
    private static final int NEXT_PAGE_SLOT = 53; // Slot 54 as displayed to the player (zero-based menu index).
    private static final int STABLE_TICKS = 8;
    private static final int PAGE_CLICK_COOLDOWN = 24;
    private static final int MAX_PAGES = 100;

    private final ClientConfig config;
    private List<Deal> deals = List.of();
    private int visibleListings;
    private boolean auctionHouseOpen;
    private long currentBalance;
    private int stableTicks;
    private int clickCooldown;
    private int pagesScanned;
    private int lastContainerId = -1;
    private String lastTitle = "";
    private String candidateSignature = "";
    private final Set<String> scannedPages = new HashSet<>();
    private final Map<String, List<Listing>> allGroups = new HashMap<>();

    public AuctionHouseScanner(ClientConfig config) { this.config = config; }
    public List<Deal> deals() { return deals; }
    public int visibleListings() { return visibleListings; }
    public boolean isAuctionHouseOpen() { return auctionHouseOpen; }
    public long currentBalance() { return currentBalance; }
    public long spendingLimit() { return currentBalance * config.auctionHouseFlipper.maxSpendPercent / 100; }

    public void clear() {
        deals = List.of();
        visibleListings = 0;
        auctionHouseOpen = false;
        stableTicks = 0;
        clickCooldown = 0;
        pagesScanned = 0;
        lastContainerId = -1;
        lastTitle = "";
        candidateSignature = "";
        scannedPages.clear();
        allGroups.clear();
    }

    public void tick(Minecraft mc, long balance) {
        currentBalance = Math.max(0, balance);
        if (!config.auctionHouseFlipper.enabled || mc.player == null
                || !(mc.screen instanceof AbstractContainerScreen<?> screen)
                || !isAuctionTitle(screen.getTitle().getString())) {
            clear();
            return;
        }
        if (mc.gameMode == null) return;

        auctionHouseOpen = true;
        var menu = mc.player.containerMenu;
        String title = screen.getTitle().getString();
        if (menu.containerId != lastContainerId) {
            clear();
            auctionHouseOpen = true;
            lastContainerId = menu.containerId;
        }
        if (clickCooldown > 0) clickCooldown--;

        PageSnapshot snapshot = readPage(mc);
        if (!snapshot.signature.equals(candidateSignature)) {
            candidateSignature = snapshot.signature;
            stableTicks = 0;
        } else {
            stableTicks++;
        }
        if (stableTicks < STABLE_TICKS) return;

        String pageKey = title + "|" + snapshot.signature;
        if (scannedPages.add(pageKey)) {
            pagesScanned++;
            visibleListings += snapshot.listings.size();
            for (Listing listing : snapshot.listings) {
                allGroups.computeIfAbsent(listing.key, ignored -> new ArrayList<>())
                        .add(new Listing(listing.key, listing.name, listing.price));
            }
            rebuildDeals();
        }

        if (pagesScanned >= MAX_PAGES || clickCooldown > 0) return;
        ItemStack next = menu.slots.size() > NEXT_PAGE_SLOT
                ? menu.slots.get(NEXT_PAGE_SLOT).getItem() : ItemStack.EMPTY;
        if (isNextPageButton(next)) {
            mc.gameMode.handleInventoryMouseClick(menu.containerId, NEXT_PAGE_SLOT, 0, ClickType.PICKUP, mc.player);
            clickCooldown = PAGE_CLICK_COOLDOWN;
            stableTicks = 0;
            candidateSignature = "";
        }
    }

    private PageSnapshot readPage(Minecraft mc) {
        var slots = mc.player.containerMenu.slots;
        int containerSlots = Math.max(0, slots.size() - 36);
        Map<String, List<Listing>> unused = new HashMap<>();
        List<Listing> listings = new ArrayList<>();
        StringBuilder signature = new StringBuilder();
        for (int i = 0; i < containerSlots; i++) {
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
            String key = itemId + "|" + name.toLowerCase(Locale.ROOT) + "|" + stack.getCount()
                    + "|" + String.join("|", comparableLore);
            listings.add(new Listing(key, name, price));
            signature.append(i).append(':').append(key).append('@').append(price).append(';');
        }
        // Include page number/title so identical inventory snapshots on separate pages are distinct.
        return new PageSnapshot(List.copyOf(listings), signature.toString());
    }

    private static boolean isNextPageButton(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (stack.is(Items.ARROW)) return true;
        String name = stack.getHoverName().getString().toLowerCase(Locale.ROOT);
        return name.contains("next page") || name.equals("next");
    }

    private void rebuildDeals() {
        List<Deal> found = new ArrayList<>();
        for (var group : allGroups.values()) {
            if (group.size() < MIN_COMPARABLES) continue;
            List<Long> prices = group.stream().map(Listing::price).sorted().toList();
            long market = median(prices);
            for (Listing listing : group) {
                long profit = market - listing.price;
                int discount = market <= 0 ? 0 : (int) Math.floor((profit * 100.0) / market);
                if (listing.price <= spendingLimit() && currentBalance > 0
                        && discount >= config.auctionHouseFlipper.discountPercent
                        && profit >= config.auctionHouseFlipper.minimumProfit) {
                    found.add(new Deal(listing.name, listing.price, market, profit, discount, group.size()));
                }
            }
        }
        found.sort(Comparator.comparingLong(Deal::estimatedProfit).reversed()
                .thenComparing(Comparator.comparingInt((Deal deal) -> targetPriority(deal.itemName())).reversed())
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

    private record Listing(String key, String name, long price) { }
    private record PageSnapshot(List<Listing> listings, String signature) { }
    public record Deal(String itemName, long askingPrice, long estimatedMarketPrice,
                       long estimatedProfit, int discountPercent, int comparableCount) { }
}