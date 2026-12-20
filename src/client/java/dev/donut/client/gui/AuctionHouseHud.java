package dev.donut.client.gui;

import dev.donut.client.auction.AuctionHouseAutoTrader;
import dev.donut.client.auction.AuctionHouseScanner;
import dev.donut.client.config.ClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.util.Locale;

/** Compact deal and private-server trader panel drawn over the Auction House screen. */
public final class AuctionHouseHud {
    private AuctionHouseHud() { }

    public static void render(GuiGraphics graphics, ClientConfig config, AuctionHouseScanner scanner,
                              AuctionHouseAutoTrader autoTrader) {
        var settings = config.auctionHouseFlipper;
        Minecraft client = Minecraft.getInstance();
        if (!settings.enabled || !settings.showHud || !scanner.isAuctionHouseOpen()
                || client.player == null || client.options.hideGui) return;
        var deals = scanner.deals();
        int rows = Math.min(settings.maxRows, deals.size());
        int width = Math.min(270, Math.max(200, graphics.guiWidth() - 16));
        int height = 65 + rows * 25 + (deals.isEmpty() ? 14 : 0);
        int x = graphics.guiWidth() - width - 8;
        int y = 8;
        UiPaint.round(graphics, x, y, width, height, 7, 0xE5161C27);
        graphics.drawString(client.font, "AH FLIPPER", x + 10, y + 8, 0xFFCBDC56, false);
        String count = "Bal $" + money(scanner.currentBalance()) + " · budget $" + money(scanner.spendingLimit());
        graphics.drawString(client.font, client.font.plainSubstrByWidth(count, width - 20), x + 10, y + 21, 0xFFB7C2D1, false);
        String listings = scanner.visibleListings() + " listings · " + scanner.pagesScanned() + " pages";
        graphics.drawString(client.font, client.font.plainSubstrByWidth(listings, width - 20), x + 10, y + 33, 0xFFB7C2D1, false);
        String status = autoTrader == null ? "Auto-trade unavailable" : autoTrader.status();
        graphics.drawString(client.font, client.font.plainSubstrByWidth(status, width - 20), x + 10, y + 45, 0xFFFFC36B, false);
        if (deals.isEmpty()) {
            String empty = scanner.currentBalance() <= 0 ? "Waiting for /bal balance..." :
                    scanner.isScanComplete() ? "No more pages / no deals" : "Searching for matching listings";
            graphics.drawString(client.font, client.font.plainSubstrByWidth(empty, width - 20), x + 10, y + 59, 0xFFE5EAF2, false);
            return;
        }
        for (int i = 0; i < rows; i++) {
            var deal = deals.get(i);
            int rowY = y + 60 + i * 25;
            String name = client.font.plainSubstrByWidth(deal.itemName(), width - 20);
            graphics.drawString(client.font, name, x + 10, rowY, 0xFFFFFFFF, false);
            String detail = "$" + money(deal.askingPrice()) + " → $" + money(deal.estimatedResalePrice())
                    + "  (+$" + money(deal.estimatedProfit()) + ")";
            graphics.drawString(client.font, client.font.plainSubstrByWidth(detail, width - 20), x + 10, rowY + 11, 0xFF8FE0A5, false);
        }
    }

    private static String money(long value) {
        if (value >= 1_000_000_000L) return String.format(Locale.US, "%.2fb", value / 1_000_000_000d);
        if (value >= 1_000_000L) return String.format(Locale.US, "%.2fm", value / 1_000_000d);
        if (value >= 1_000L) return String.format(Locale.US, "%.1fk", value / 1_000d);
        return String.format(Locale.US, "%,d", value);
    }
}