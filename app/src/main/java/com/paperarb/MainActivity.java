package com.paperarb;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class MainActivity extends Activity {
    private static final String[] COINS = {"BTC", "ETH", "SOL", "XRP", "USDT"};
    private static final String[] NAMES = {"CoinDCX", "WazirX"};
    private static final long POLL_MS = 3000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService loop = Executors.newSingleThreadExecutor();
    private final ExecutorService net = Executors.newFixedThreadPool(2);
    private final EditText[] inputs = new EditText[7];
    private final StringBuilder csv = new StringBuilder(
            "time,coin,buy_on,sell_on,qty,expected_net_inr,filled_net_inr,fees_inr,tax_inr,tds_inr\n");

    private Spinner coinBox;
    private Button startButton;
    private TextView status, account, history;

    // Session state, touched only on the UI thread.
    private boolean running;
    private int session;
    private Engine.Settings settings;
    private Engine.Wallet[] wallets;
    private String coin;
    private int pendingBuy = -1;
    private double pendingQty, pendingExpected;
    private int checks, signals, fills, wins, errors;
    private double expectedTotal, filledTotal, tdsTotal;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        page.setPadding(pad, pad, pad, pad);
        page.setFitsSystemWindows(true);

        text(page, "PAPER TRADING ONLY. No real orders are placed.", 16);
        coinBox = new Spinner(this);
        coinBox.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, COINS));
        page.addView(coinBox);

        Engine.Settings d = new Engine.Settings();
        String[] labels = {"Trade size (INR)", "CoinDCX fee %", "WazirX fee %", "Slippage buffer %",
                "Tax on gain %", "Minimum net profit %", "Stop after losing (INR)"};
        double[] defaults = {d.tradeInr, d.feePctA, d.feePctB, d.bufferPct, d.taxPct, d.minNetPct, d.lossLimitInr};
        for (int i = 0; i < labels.length; i++) {
            text(page, labels[i], 13);
            inputs[i] = new EditText(this);
            inputs[i].setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            inputs[i].setText(String.valueOf(defaults[i]));
            page.addView(inputs[i]);
        }

        startButton = new Button(this);
        startButton.setText("Start");
        startButton.setOnClickListener(v -> { if (running) stop("Stopped."); else start(); });
        page.addView(startButton);
        Button share = new Button(this);
        share.setText("Share trade log (CSV)");
        share.setOnClickListener(v -> {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, csv.toString());
            startActivity(Intent.createChooser(send, "Share trade log"));
        });
        page.addView(share);

        status = text(page, "Press Start.", 15);
        account = text(page, "", 15);
        history = text(page, "", 13);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(page);
        setContentView(scroll);
    }

    private TextView text(LinearLayout parent, String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setPadding(0, 12, 0, 4);
        parent.addView(t);
        return t;
    }

    private void start() {
        Engine.Settings s = new Engine.Settings();
        double[] v = new double[inputs.length];
        for (int i = 0; i < v.length; i++) {
            try {
                v[i] = Double.parseDouble(inputs[i].getText().toString());
            } catch (NumberFormatException e) {
                status.setText("Check the settings: every box needs a number.");
                return;
            }
        }
        s.tradeInr = v[0]; s.feePctA = v[1]; s.feePctB = v[2]; s.bufferPct = v[3];
        s.taxPct = v[4]; s.minNetPct = v[5]; s.lossLimitInr = v[6];
        settings = s;
        coin = COINS[coinBox.getSelectedItemPosition()];
        wallets = null;
        pendingBuy = -1;
        checks = signals = fills = wins = errors = 0;
        expectedTotal = filledTotal = tdsTotal = 0;
        csv.setLength(csv.indexOf("\n") + 1);
        history.setText("");
        account.setText("");
        running = true;
        session++;
        startButton.setText("STOP (kill switch)");
        status.setText("Fetching prices...");
        poll(session, coin);
    }

    private void stop(String why) {
        running = false;
        pendingBuy = -1;
        startButton.setText("Start");
        status.setText(why);
    }

    private void poll(int id, String symbol) {
        loop.execute(() -> {
            try {
                long began = System.currentTimeMillis();
                Future<Engine.Book> a = net.submit(() -> Feeds.coinDcx(symbol));
                Future<Engine.Book> b = net.submit(() -> Feeds.wazirx(symbol));
                Engine.Book[] books = {a.get(), b.get()};
                long took = System.currentTimeMillis() - began;
                ui.post(() -> { if (running && id == session) onBooks(books, took); });
            } catch (Exception e) {
                String why = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
                ui.post(() -> {
                    if (running && id == session) {
                        errors++;
                        pendingBuy = -1;
                        status.setText("Price fetch failed: " + why);
                    }
                });
            }
            ui.postDelayed(() -> { if (running && id == session) poll(id, symbol); }, POLL_MS);
        });
    }

    private void onBooks(Engine.Book[] books, long tookMs) {
        checks++;
        if (tookMs > 2000) {
            pendingBuy = -1;
            status.setText("Skipped: prices took " + tookMs + " ms, too old to trust.");
            return;
        }
        if (wallets == null) {
            // Both exchanges start with equal cash and equal coins.
            double coins = settings.tradeInr * 5 / books[0].asks.get(0).price;
            wallets = new Engine.Wallet[]{
                    new Engine.Wallet(settings.tradeInr * 5, coins),
                    new Engine.Wallet(settings.tradeInr * 5, coins)};
        }
        double[] fee = {settings.feePctA, settings.feePctB};

        // A signal from the last check is filled at these newer prices, to mimic delay.
        if (pendingBuy >= 0) {
            int buy = pendingBuy, sell = 1 - buy;
            pendingBuy = -1;
            double qty = Math.min(pendingQty, Engine.size(books[buy], books[sell],
                    wallets[buy], wallets[sell], fee[buy], settings));
            Engine.Result r = Engine.evaluate(books[buy], books[sell], qty, fee[buy], fee[sell], settings);
            if (r != null) {
                Engine.apply(r, wallets[buy], wallets[sell], fee[buy], fee[sell], settings);
                double expected = pendingExpected * r.qty / pendingQty;
                fills++;
                if (r.net > 0) wins++;
                expectedTotal += expected;
                filledTotal += r.net;
                tdsTotal += r.tds;
                String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
                csv.append(String.format(Locale.US, "%s,%s,%s,%s,%.8f,%.2f,%.2f,%.2f,%.2f,%.2f%n",
                        time, coin, NAMES[buy], NAMES[sell], r.qty, expected, r.net, r.fees, r.tax, r.tds));
                history.setText(String.format(Locale.US, "%s  buy %s, sell %s: expected %.2f, got %.2f%n",
                        time.substring(11), NAMES[buy], NAMES[sell], expected, r.net) + history.getText());
            }
        }

        StringBuilder now = new StringBuilder(coin + "/INR, check " + checks + ", errors " + errors + "\n");
        for (int i = 0; i < 2; i++) {
            now.append(String.format(Locale.US, "%s  buy %.2f  sell %.2f%n",
                    NAMES[i], books[i].asks.get(0).price, books[i].bids.get(0).price));
        }
        double best = -1e18;
        for (int buy = 0; buy < 2; buy++) {
            int sell = 1 - buy;
            double qty = Engine.size(books[buy], books[sell], wallets[buy], wallets[sell], fee[buy], settings);
            Engine.Result r = Engine.evaluate(books[buy], books[sell], qty, fee[buy], fee[sell], settings);
            if (r == null) continue;
            now.append(String.format(Locale.US, "Buy %s, sell %s: net %.3f%%%n", NAMES[buy], NAMES[sell], r.netPct()));
            // Ignore tiny leftovers when a wallet is nearly empty.
            if (r.netPct() >= settings.minNetPct && r.buyValue >= settings.tradeInr * 0.1 && r.netPct() > best) {
                best = r.netPct();
                pendingBuy = buy;
                pendingQty = r.qty;
                pendingExpected = r.net;
            }
        }
        if (pendingBuy >= 0) signals++;
        status.setText(now);
        account.setText(String.format(Locale.US,
                "Signals %d, filled %d, profitable %d%nExpected %.2f INR, filled %.2f INR%nTDS held back %.2f INR%n"
                        + "CoinDCX: %.2f INR, %.6f %s%nWazirX: %.2f INR, %.6f %s",
                signals, fills, wins, expectedTotal, filledTotal, tdsTotal,
                wallets[0].inr, wallets[0].coin, coin, wallets[1].inr, wallets[1].coin, coin));
        if (filledTotal <= -settings.lossLimitInr) stop("Stopped: loss limit reached.");
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (running) stop("Stopped because the app left the screen.");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        loop.shutdownNow();
        net.shutdownNow();
    }
}
