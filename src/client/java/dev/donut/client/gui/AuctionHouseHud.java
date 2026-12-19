package dev.donut.client.gui;

import dev.donut.client.auction.AuctionHouseScanner;
import dev.donut.client.config.ClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.util.Locale;

/** Compact deal panel drawn over the Auction House screen. */
public final class AuctionHouseHud {
    private AuctionHouseHud() { }

    public static void render(GuiGraphics graphics, ClientConfig config, AuctionHouseScanner scanner) {
        var settings = config.auctionHouseFlipper;
        Minecraft client = Minecraft.getInstance();
        if (!settings.enabled || !settings.showHud || !scanner.isAuctionHouseOpen()
                || client.player == null || client.options.hideGui) return;
        var deals = scanner.deals();
        int rows = Math.min(settings.maxRows, deals.size());
        int width = Math.min(250, Math.max(190, graphics.guiWidth() - 16));
        int height = 50 + rows * 25 + (deals.isEmpty() ? 14 : 0);
        int x = graphics.guiWidth() - width - 8;
        int y = 8;
        UiPaint.round(graphics, x, y, width, height, 7, 0xE5161C27);
        graphics.drawString(client.font, "AH FLIPPER", x + 10, y + 8, 0xFFCBDC56, false);
        String count = "Balance: $" + money(scanner.currentBalance()) + " · budget: $" + money(scanner.spendingLimit());
        graphics.drawString(client.font, client.font.plainSubstrByWidth(count, width - 20), x + 10, y + 21, 0xFFB7C2D1, false);
        graphics.drawString(client.font, client.font.plainSubstrByWidth(listings, width - 20), x + 10, y + 33, 0xFFB7C2D1, false);
        String listings = scanner.visibleListings() + " priced listings · page estimate";
        graphics.drawString(client.font, client.font.plainSubstrByWidth(count, width - 20), x + 10, y + 21, 0xFFB7C2D1, false);
        if (deals.isEmpty()) {
            graphics.drawString(client.font, scanner.currentBalance() <= 0 ? "Waiting for /bal balance..." : "No affordable matching deals", x + 10, y + 51, 0xFFE5EAF2, false);
            return;
        }
        for (int i = 0; i < rows; i++) {
            var deal = deals.get(i);
            int rowY = y + 51 + i * 25;
            String name = client.font.plainSubstrByWidth(deal.itemName(), width - 20);
            graphics.drawString(client.font, name, x + 10, rowY, 0xFFFFFFFF, false);
            String detail = "$" + money(deal.askingPrice()) + "  ·  est. +$" + money(deal.estimatedProfit())
                    + " (" + deal.discountPercent() + "% off)";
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
