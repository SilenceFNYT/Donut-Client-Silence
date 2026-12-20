package dev.donut.client.config;

/** Settings for the Auction House scanner and allowlisted private-server trader. */
public final class AuctionHouseFlipperSettings {
    public boolean enabled = false;
    public boolean favorite = false;
    public boolean showHud = true;
    public boolean autoTradeEnabled = false;
    public int discountPercent = 25;
    public long minimumProfit = 1000;
    public int maxRows = 5;
    /** Maximum share of the current balance to risk on one listing. */
    public int maxSpendPercent = 25;
    /** Undercut the observed median by this percentage when listing a resale. */
    public int resaleUndercutPercent = 3;

    public void sanitize() {
        discountPercent = Math.clamp(discountPercent, 5, 60);
        minimumProfit = Math.clamp(minimumProfit, 0L, 1_000_000_000L);
        maxRows = Math.clamp(maxRows, 1, 8);
        maxSpendPercent = Math.clamp(maxSpendPercent, 5, 100);
        resaleUndercutPercent = Math.clamp(resaleUndercutPercent, 0, 20);
    }
}