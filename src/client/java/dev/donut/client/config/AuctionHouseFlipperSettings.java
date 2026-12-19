package dev.donut.client.config;

/** Settings for the manual-only Auction House deal scanner. */
public final class AuctionHouseFlipperSettings {
    public boolean enabled = false;
    public boolean favorite = false;
    public boolean showHud = true;
    public int discountPercent = 25;
    public long minimumProfit = 1000;
    public int maxRows = 5;
    /** Maximum share of the current balance to risk on one listing. */
    public int maxSpendPercent = 25;

    public void sanitize() {
        discountPercent = Math.clamp(discountPercent, 5, 60);
        minimumProfit = Math.clamp(minimumProfit, 0L, 1_000_000_000L);
        maxRows = Math.clamp(maxRows, 1, 8);
        maxSpendPercent = Math.clamp(maxSpendPercent, 5, 100);
    }
}
