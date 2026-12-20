package dev.donut.client.auction;

import dev.donut.client.config.ClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Optional auto buyer/re-lister. It is hard-locked to the private host allowlist,
 * requires the in-game setting to be enabled, and never lists below the configured
 * estimated minimum-profit floor.
 */
public final class AuctionHouseAutoTrader {
    private enum Phase { IDLE, WAITING_FOR_ITEM, WAITING_FOR_SELL_CONFIRM, WAITING_FOR_LISTING }
    private final ClientConfig config;
    private final Set<String> attempted = new HashSet<>();
    private Phase phase = Phase.IDLE;
    private AuctionHouseScanner.PurchaseCandidate pending;
    private int phaseTicks;
    private int inventoryIndex = -1;
    private String status = "Auto-trade off";

    public AuctionHouseAutoTrader(ClientConfig config) {
        this.config = config;
    }

    public String status() { return status; }

    public void reset() {
        phase = Phase.IDLE;
        pending = null;
        phaseTicks = 0;
        inventoryIndex = -1;
        attempted.clear();
        status = "Auto-trade off";
    }

    public void tick(Minecraft mc, AuctionHouseScanner scanner, BalanceTracker balanceTracker) {
        if (!AuctionHouseServerGuard.isPrivateServer(mc)) {
            if (phase == Phase.IDLE) status = "Private server only";
            return;
        }
        if (mc.player == null || mc.gameMode == null) return;

        // Finish an already-started purchase/listing even if the user switches the toggle off.
        if (phase != Phase.IDLE) {
            phaseTicks++;
            tickPending(mc, scanner, balanceTracker);
            return;
        }
        if (!config.auctionHouseFlipper.enabled || !config.auctionHouseFlipper.autoTradeEnabled) {
            status = "Auto-trade off";
            return;
        }

        if (scanner.isScanComplete()) {
            if (!scanner.isTradePass()) {
                scanner.beginTradePass();
                mc.player.connection.sendCommand("ah");
                status = "Market scan complete — starting buying pass";
            } else {
                status = "Trading pass complete — no more pages";
            }
            return;
        }
        status = scanner.isTradePass() ? "Checking deals against full market scan" : "Collecting full market prices";
        if (!scanner.isPageReady()) return;

        for (AuctionHouseScanner.PurchaseCandidate candidate : scanner.currentPageCandidates()) {
            if (attempted.contains(candidate.id())) continue;
            if (hasExistingItem(mc, candidate)) {
                attempted.add(candidate.id());
                continue;
            }
            if (!(mc.screen instanceof AbstractContainerScreen<?>)) continue;
            var menu = mc.player.containerMenu;
            if (candidate.slot() < 0 || candidate.slot() >= menu.slots.size() - 36) continue;
            ItemStack live = menu.slots.get(candidate.slot()).getItem();
            if (live.isEmpty()
                    || !BuiltInRegistries.ITEM.getKey(live.getItem()).toString().equals(candidate.itemId())
                    || live.getCount() != candidate.count()
                    || !live.getHoverName().getString().equals(candidate.itemName())) {
                attempted.add(candidate.id());
                continue;
            }

            attempted.add(candidate.id());
            pending = candidate;
            phase = Phase.WAITING_FOR_ITEM;
            phaseTicks = 0;
            status = "Buying " + candidate.itemName();
            mc.gameMode.handleInventoryMouseClick(menu.containerId, candidate.slot(), 0, ClickType.PICKUP, mc.player);
            return;
        }

        if (scanner.advancePage(mc)) status = "Scanning next page";
        else if (scanner.isScanComplete()) status = "Scan complete — no more safe deals";
    }

    private void tickPending(Minecraft mc, AuctionHouseScanner scanner, BalanceTracker balanceTracker) {
        if (pending == null) {
            finish("Trade state cleared", mc, scanner, balanceTracker, false);
            return;
        }

        if (phase == Phase.WAITING_FOR_ITEM) {
            if (isPurchaseConfirmation(mc)) {
                int button = findConfirmationButton(mc, false);
                if (button >= 0) {
                    clickMenuSlot(mc, button);
                    phaseTicks = 0;
                    status = "Confirming purchase";
                    return;
                }
            }
            inventoryIndex = findPurchasedStack(mc, pending);
            if (inventoryIndex >= 0) {
                int hotbar = moveToHotbar(mc, inventoryIndex);
                if (hotbar < 0) {
                    finish("Bought item, but no inventory slot was available", mc, scanner, balanceTracker, false);
                    return;
                }
                mc.player.getInventory().setSelectedSlot(hotbar);
                mc.player.connection.sendCommand("ah sell " + pending.resalePrice());
                phase = Phase.WAITING_FOR_SELL_CONFIRM;
                phaseTicks = 0;
                status = "Preparing resale at $" + money(pending.resalePrice());
                return;
            }
            if (phaseTicks > 100) finish("Purchase not confirmed; skipping listing", mc, scanner, balanceTracker, false);
            return;
        }

        if (phase == Phase.WAITING_FOR_SELL_CONFIRM) {
            if (isSellConfirmation(mc)) {
                int button = findConfirmationButton(mc, true);
                if (button >= 0) {
                    clickMenuSlot(mc, button);
                    phase = Phase.WAITING_FOR_LISTING;
                    phaseTicks = 0;
                    status = "Confirming profitable listing";
                    return;
                }
            }
            if (!hasMatchingInventoryItem(mc, pending)) {
                finish("Listing submitted — refreshing balance", mc, scanner, balanceTracker, true);
                return;
            }
            if (phaseTicks > 100) finish("Listing needs manual confirmation", mc, scanner, balanceTracker, false);
            return;
        }

        if (phase == Phase.WAITING_FOR_LISTING) {
            if (!hasMatchingInventoryItem(mc, pending)) {
                finish("Listed at $" + money(pending.resalePrice()), mc, scanner, balanceTracker, true);
                return;
            }
            if (phaseTicks > 100) finish("Listing not verified; item left in inventory", mc, scanner, balanceTracker, false);
        }
    }

    private void finish(String result, Minecraft mc, AuctionHouseScanner scanner,
                        BalanceTracker balanceTracker, boolean listed) {
        status = result;
        if (listed) {
            balanceTracker.requestNow(mc);
            attempted.clear();
        }
        phase = Phase.IDLE;
        pending = null;
        phaseTicks = 0;
        inventoryIndex = -1;

        // A confirmation GUI may replace the AH. Re-open it only after a verified listing.
        if (listed && mc.player != null) {
            mc.player.connection.sendCommand("ah");
            scanner.clear();
        }
    }

    private static boolean hasExistingItem(Minecraft mc, AuctionHouseScanner.PurchaseCandidate candidate) {
        Inventory inventory = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty()
                    && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(candidate.itemId())
                    && stack.getHoverName().getString().equals(candidate.itemName())) return true;
        }
        return false;
    }

    private static boolean hasMatchingInventoryItem(Minecraft mc, AuctionHouseScanner.PurchaseCandidate candidate) {
        return findPurchasedStack(mc, candidate) >= 0;
    }

    private static int findPurchasedStack(Minecraft mc, AuctionHouseScanner.PurchaseCandidate candidate) {
        Inventory inventory = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty()
                    && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(candidate.itemId())
                    && stack.getCount() == candidate.count()
                    && stack.getHoverName().getString().equals(candidate.itemName())) return i;
        }
        return -1;
    }

    private static int moveToHotbar(Minecraft mc, int inventoryIndex) {
        if (inventoryIndex < 0 || inventoryIndex >= 36) return -1;
        if (inventoryIndex < 9) return inventoryIndex;

        Inventory inventory = mc.player.getInventory();
        int hotbarSlot = -1;
        for (int i = 0; i < 9; i++) {
            if (inventory.getItem(i).isEmpty()) { hotbarSlot = i; break; }
        }
        if (hotbarSlot < 0) hotbarSlot = inventory.getSelectedSlot();

        var menu = mc.player.containerMenu;
        int menuSlot;
        if (menu == mc.player.inventoryMenu) {
            menuSlot = inventoryIndex;
        } else {
            int containerSlots = Math.max(0, menu.slots.size() - 36);
            menuSlot = containerSlots + (inventoryIndex - 9);
        }
        if (menuSlot < 0 || menuSlot >= menu.slots.size()) return -1;
        mc.gameMode.handleInventoryMouseClick(menu.containerId, menuSlot, hotbarSlot, ClickType.SWAP, mc.player);
        return hotbarSlot;
    }

    private static boolean isPurchaseConfirmation(Minecraft mc) {
        if (!(mc.screen instanceof AbstractContainerScreen<?> screen)) return false;
        String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
        return title.contains("confirm") || title.contains("purchase") || title.contains("buy");
    }

    private static boolean isSellConfirmation(Minecraft mc) {
        if (!(mc.screen instanceof AbstractContainerScreen<?> screen)) return false;
        String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
        return title.contains("confirm") || title.contains("sell") || title.contains("listing");
    }

    private static int findConfirmationButton(Minecraft mc, boolean selling) {
        if (!(mc.screen instanceof AbstractContainerScreen<?> screen)) return -1;
        String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
        if (selling && !(title.contains("confirm") || title.contains("sell") || title.contains("listing"))) return -1;
        if (!selling && !(title.contains("confirm") || title.contains("purchase") || title.contains("buy"))) return -1;

        var slots = mc.player.containerMenu.slots;
        int containerSlots = Math.max(0, slots.size() - 36);
        for (int i = 0; i < containerSlots; i++) {
            ItemStack stack = slots.get(i).getItem();
            if (stack.isEmpty()) continue;
            String name = stack.getHoverName().getString().toLowerCase(Locale.ROOT);
            if (name.contains("confirm") || name.contains("purchase") || name.contains("buy")
                    || name.contains("list item") || name.equals("list") || name.equals("sell item")) return i;
        }
        return -1;
    }

    private static void clickMenuSlot(Minecraft mc, int slot) {
        if (mc.player != null && mc.gameMode != null) {
            mc.gameMode.handleInventoryMouseClick(mc.player.containerMenu.containerId, slot, 0,
                    ClickType.PICKUP, mc.player);
        }
    }

    private static String money(long value) {
        return String.format(Locale.US, "%,d", value);
    }
}