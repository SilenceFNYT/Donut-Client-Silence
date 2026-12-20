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

/** Scans Auction House pages and estimates safe resale prices. */
public final class AuctionHouseScanner {
    private static final Pattern PRICE = Pattern.compile("\\$\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*([kKmMbB]?)\\b");
    private static final int MIN_COMPARABLES = 3;
    private static final double BUYER_TAX_PERCENT = 2.0;
    private static final int NEXT_PAGE_SLOT = 53;
    private static final int STABLE_TICKS = 8;
    private static final int MAX_PAGES = 100;

    private final ClientConfig config;
    private List<Deal> deals = List.of();
    private List<PurchaseCandidate> currentPageCandidates = List.of();
    private int visibleListings;
    private boolean auctionHouseOpen;
    private boolean pageReady;
    private boolean scanComplete;
    private boolean tradePass;
    private long currentBalance;
    private int stableTicks;
    private int pageClicks;
    private String candidateSignature = "";
    private String currentPageKey = "";
    private final Set<String> scannedPages = new HashSet<>();
    private final Set<String> advancedPages = new HashSet<>();
    private final Map<String, List<Listing>> allGroups = new HashMap<>();

    public AuctionHouseScanner(ClientConfig config) { this.config = config; }
    public List<Deal> deals() { return deals; }
    public List<PurchaseCandidate> currentPageCandidates() { return currentPageCandidates; }
    public int visibleListings() { return visibleListings; }
    public boolean isAuctionHouseOpen() { return auctionHouseOpen; }
    public boolean isPageReady() { return pageReady; }
    public boolean isScanComplete() { return scanComplete; }
    public boolean isTradePass() { return tradePass; }

    /** Resets page navigation for a second pass while preserving the complete first-pass market sample. */
    public void beginTradePass() {
        tradePass = true;
        pageReady = false;
        scanComplete = false;
        tradePass = false;
        stableTicks = 0;
        pageClicks = 0;
        candidateSignature = "";
        currentPageKey = "";
        scannedPages.clear();
        advancedPages.clear();
        currentPageCandidates = List.of();
    }
    public int pagesScanned() { return scannedPages.size(); }
    public long currentBalance() { return currentBalance; }
    public long spendingLimit() { return currentBalance * config.auctionHouseFlipper.maxSpendPercent / 100; }

    public void clear() {
        deals = List.of();
        currentPageCandidates = List.of();
        visibleListings = 0;
        auctionHouseOpen = false;
        pageReady = false;
        scanComplete = false;
        stableTicks = 0;
        pageClicks = 0;
        candidateSignature = "";
        currentPageKey = "";
        scannedPages.clear();
        advancedPages.clear();
        allGroups.clear();
    }

    public void tick(Minecraft mc, long balance, boolean autoTradeEnabled) {
        currentBalance = Math.max(0, balance);
        if (!config.auctionHouseFlipper.enabled || mc.player == null
                || !(mc.screen instanceof AbstractContainerScreen<?> screen)
                || !isAuctionTitle(screen.getTitle().getString())) {
            clear();
            return;
        }
        auctionHouseOpen = true;
        PageSnapshot snapshot = readPage(mc);
        if (!snapshot.signature.equals(candidateSignature)) {
            candidateSignature = snapshot.signature;
            stableTicks = 0;
            pageReady = false;
        } else {
            stableTicks++;
        }
        if (stableTicks < STABLE_TICKS || pageReady || scanComplete) return;

        currentPageKey = screen.getTitle().getString() + "|" + snapshot.signature;
        if (scannedPages.add(currentPageKey)) {
            if (!tradePass) {
                visibleListings += snapshot.listings.size();
                for (Listing listing : snapshot.listings) {
                    allGroups.computeIfAbsent(listing.key, ignored -> new ArrayList<>()).add(listing);
                }
                rebuildDeals();
            }
        }
        currentPageCandidates = buildCandidates(snapshot.listings);
        pageReady = true;

        // Auto-trade does a complete market-collection pass before a separate buying pass.
        // Passive scanning also pages automatically, but all menu clicks are host-allowlisted.
        if (AuctionHouseServerGuard.isPrivateServer(mc) && (!autoTradeEnabled || !tradePass)) {
            advancePage(mc);
        }
    }

    /** Advances only after the caller has finished processing the currently scanned page. */
    public boolean advancePage(Minecraft mc) {
        if (!pageReady || mc.player == null || mc.gameMode == null
                || !AuctionHouseServerGuard.isPrivateServer(mc)) return false;
        pageReady = false;
        if (!advancedPages.add(currentPageKey) || pageClicks >= MAX_PAGES) {
            scanComplete = true;
            return false;
        }
        var menu = mc.player.containerMenu;
        ItemStack next = menu.slots.size() > NEXT_PAGE_SLOT
                ? menu.slots.get(NEXT_PAGE_SLOT).getItem() : ItemStack.EMPTY;
        if (!isNextPageButton(next)) {
            scanComplete = true;
            return false;
        }
        mc.gameMode.handleInventoryMouseClick(menu.containerId, NEXT_PAGE_SLOT, 0, ClickType.PICKUP, mc.player);
        pageClicks++;
        stableTicks = 0;
        candidateSignature = "";
        currentPageCandidates = List.of();
        return true;
    }

    private PageSnapshot readPage(Minecraft mc) {
        var slots = mc.player.containerMenu.slots;
        int containerSlots = Math.max(0, slots.size() - 36);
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
            listings.add(new Listing(i, key, itemId, name, stack.getCount(), price));
            signature.append(i).append(':').append(key).append('@').append(price).append(';');
        }
        return new PageSnapshot(List.copyOf(listings), signature.toString());
    }

    private List<PurchaseCandidate> buildCandidates(List<Listing> pageListings) {
        List<PurchaseCandidate> result = new ArrayList<>();
        if (currentBalance <= 0) return result;
        for (Listing listing : pageListings) {
            List<Listing> group = allGroups.getOrDefault(listing.key, List.of());
            if (group.size() < MIN_COMPARABLES) continue;
            long market = median(group.stream().map(Listing::price).sorted().toList());
            long resale = (long) Math.floor((market / (1.0 + BUYER_TAX_PERCENT / 100.0))
                    * (100 - config.auctionHouseFlipper.resaleUndercutPercent) / 100.0);
            long profit = resale - listing.price;
            int discount = market <= 0 ? 0 : (int) Math.floor((market - listing.price) * 100.0 / market);
            if (listing.price <= spendingLimit()
                    && discount >= config.auctionHouseFlipper.discountPercent
                    && profit >= config.auctionHouseFlipper.minimumProfit) {
                result.add(new PurchaseCandidate(currentPageKey + "|" + listing.slot + "|" + listing.key + "|" + listing.price,
                        listing.slot, listing.key, listing.itemId, listing.name, listing.count,
                        listing.price, market, resale, profit, discount, group.size()));
            }
        }
        result.sort(Comparator.comparingLong(PurchaseCandidate::estimatedProfit).reversed()
                .thenComparing(Comparator.comparingInt((PurchaseCandidate d) -> targetPriority(d.itemName())).reversed())
                .thenComparingLong(PurchaseCandidate::askingPrice));
        return List.copyOf(result);
    }

    private void rebuildDeals() {
        List<Deal> found = new ArrayList<>();
        for (var group : allGroups.values()) {
            if (group.size() < MIN_COMPARABLES) continue;
            long market = median(group.stream().map(Listing::price).sorted().toList());
            for (Listing listing : group) {
                long resale = (long) Math.floor(market * (100 - config.auctionHouseFlipper.resaleUndercutPercent) / 100.0);
                long profit = resale - listing.price;
                int discount = market <= 0 ? 0 : (int) Math.floor((market - listing.price) * 100.0 / market);
                if (listing.price <= spendingLimit() && currentBalance > 0
                        && discount >= config.auctionHouseFlipper.discountPercent
                        && profit >= config.auctionHouseFlipper.minimumProfit) {
                    found.add(new Deal(listing.name, listing.price, market, resale, profit, discount, group.size()));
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

    private static boolean isNextPageButton(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (stack.is(Items.ARROW)) return true;
        String name = stack.getHoverName().getString().toLowerCase(Locale.ROOT);
        return name.contains("next page") || name.equals("next");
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

    private record Listing(int slot, String key, String itemId, String name, int count, long price) { }
    private record PageSnapshot(List<Listing> listings, String signature) { }
    public record PurchaseCandidate(String id, int slot, String itemKey, String itemId, String itemName,
                                    int count, long askingPrice, long marketPrice, long resalePrice,
                                    long estimatedProfit, int discountPercent, int comparableCount) { }
    public record Deal(String itemName, long askingPrice, long estimatedMarketPrice, long estimatedResalePrice,
                       long estimatedProfit, int discountPercent, int comparableCount) { }
}