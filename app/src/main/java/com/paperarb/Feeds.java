package com.paperarb;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Public order books. No API keys, and no code that can place an order. */
public final class Feeds {
    private Feeds() {}

    public static Engine.Book coinDcx(String coin) throws Exception {
        return parse(get("https://api.coindcx.com/market_data/orderbook?pair=I-" + coin + "_INR"));
    }

    public static Engine.Book wazirx(String coin) throws Exception {
        return parse(get("https://api.wazirx.com/sapi/v1/depth?limit=20&symbol=" + coin.toLowerCase(java.util.Locale.ROOT) + "inr"));
    }

    private static String get(String address) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(4000);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code + " from " + c.getURL().getHost());
            StringBuilder out = new StringBuilder();
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) out.append(line);
            }
            return out.toString();
        } finally {
            c.disconnect();
        }
    }

    private static Engine.Book parse(String body) throws Exception {
        JSONObject o = new JSONObject(body);
        Engine.Book book = new Engine.Book(side(o.get("asks")), side(o.get("bids")));
        if (book.asks.isEmpty() || book.bids.isEmpty()) throw new Exception("Empty order book");
        return book;
    }

    /** Accepts [[price, qty], ...] or {"price": "qty", ...}. */
    private static List<Engine.Level> side(Object raw) throws Exception {
        List<Engine.Level> out = new ArrayList<>();
        if (raw instanceof JSONArray) {
            JSONArray a = (JSONArray) raw;
            for (int i = 0; i < a.length(); i++) {
                JSONArray row = a.getJSONArray(i);
                add(out, row.getString(0), row.getString(1));
            }
        } else {
            JSONObject m = (JSONObject) raw;
            Iterator<String> keys = m.keys();
            while (keys.hasNext()) {
                String price = keys.next();
                add(out, price, m.getString(price));
            }
        }
        return out;
    }

    private static void add(List<Engine.Level> out, String price, String qty) {
        double p = Double.parseDouble(price), q = Double.parseDouble(qty);
        if (p > 0 && q > 0) out.add(new Engine.Level(p, q));
    }
}
