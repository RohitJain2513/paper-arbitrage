package com.paperarb;

import java.util.ArrayList;
import java.util.List;

/** Pure trading maths. No Android code, so it can be tested on any computer. */
public final class Engine {
    private Engine() {}

    public static final class Level {
        public final double price, qty;
        public Level(double price, double qty) { this.price = price; this.qty = qty; }
    }

    /** asks sorted lowest first, bids sorted highest first. */
    public static final class Book {
        public final List<Level> asks, bids;
        public Book(List<Level> asks, List<Level> bids) {
            this.asks = new ArrayList<>(asks);
            this.bids = new ArrayList<>(bids);
            this.asks.sort((a, b) -> Double.compare(a.price, b.price));
            this.bids.sort((a, b) -> Double.compare(b.price, a.price));
        }
    }

    public static final class Settings {
        public double tradeInr = 10000;
        public double feePctA = 0.5, feePctB = 0.5; // placeholders: enter your own fee tier
        public double gstPct = 18;                  // GST charged on the fee
        public double bufferPct = 0.1;              // extra safety margin for slippage
        public double taxPct = 30;                  // tax on gain, losses not set off
        public double tdsPct = 1;                   // withheld on sales, not counted as a cost
        public double minNetPct = 0.1;
        public double lossLimitInr = 500;
    }

    public static final class Wallet {
        public double inr, coin;
        public Wallet(double inr, double coin) { this.inr = inr; this.coin = coin; }
    }

    public static final class Result {
        public double qty, buyValue, sellValue, fees, buffer, tax, tds, net;
        public double netPct() { return buyValue == 0 ? 0 : net / buyValue * 100; }
    }

    /** Value of taking qty from the levels, or -1 if the book is not deep enough. */
    static double fill(List<Level> levels, double qty) {
        double left = qty, value = 0;
        for (Level l : levels) {
            double take = Math.min(left, l.qty);
            value += take * l.price;
            left -= take;
            if (left <= 1e-12) return value;
        }
        return -1;
    }

    static double depth(List<Level> levels) {
        double total = 0;
        for (Level l : levels) total += l.qty;
        return total;
    }

    /** Largest quantity allowed by trade size, order book depth and both wallets. */
    public static double size(Book buy, Book sell, Wallet buyW, Wallet sellW, double buyFeePct, Settings s) {
        if (buy.asks.isEmpty() || sell.bids.isEmpty()) return 0;
        double qty = Math.min(s.tradeInr / buy.asks.get(0).price, sellW.coin);
        qty = Math.min(qty, Math.min(depth(buy.asks), depth(sell.bids)));
        double cashPerRupee = 1 + buyFeePct * (1 + s.gstPct / 100) / 100;
        for (int i = 0; i < 20 && qty > 0; i++) {
            double cost = fill(buy.asks, qty) * cashPerRupee;
            if (cost <= buyW.inr) break;
            qty *= buyW.inr / cost * 0.999999;
        }
        return Math.max(qty, 0);
    }

    /** Result of buying qty on one book and selling it on the other; null if it cannot fill. */
    public static Result evaluate(Book buy, Book sell, double qty, double buyFeePct, double sellFeePct, Settings s) {
        if (qty <= 0) return null;
        double bv = fill(buy.asks, qty), sv = fill(sell.bids, qty);
        if (bv < 0 || sv < 0) return null;
        Result r = new Result();
        r.qty = qty;
        r.buyValue = bv;
        r.sellValue = sv;
        double gst = 1 + s.gstPct / 100;
        r.fees = (bv * buyFeePct + sv * sellFeePct) / 100 * gst;
        r.buffer = bv * s.bufferPct / 100;
        // Approximation: cost of the coins sold = price paid for the replacement coins.
        r.tax = Math.max(0, sv - bv) * s.taxPct / 100;
        r.tds = sv * s.tdsPct / 100;
        r.net = sv - bv - r.fees - r.buffer - r.tax;
        return r;
    }

    /** Move simulated money. TDS is held back from the sale proceeds. */
    public static void apply(Result r, Wallet buyW, Wallet sellW, double buyFeePct, double sellFeePct, Settings s) {
        double gst = 1 + s.gstPct / 100;
        buyW.inr -= r.buyValue * (1 + buyFeePct / 100 * gst);
        buyW.coin += r.qty;
        sellW.coin -= r.qty;
        sellW.inr += r.sellValue * (1 - sellFeePct / 100 * gst) - r.tds;
    }
}
