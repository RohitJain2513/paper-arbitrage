# Paper Arbitrage (Android)

Watches CoinDCX and WazirX INR order books and simulates cross-exchange trades.
It uses no API keys and cannot place real orders.

## Get the APK

**GitHub (no Android Studio):**
1. Create a private repository and push this whole folder, including the hidden `.github` folder.
2. Open the Actions tab, wait for "Build APK", and download `paper-arbitrage-apk`.
3. Unzip it, copy `app-debug.apk` to your phone, and allow installing from that source.

**Android Studio:** open this folder, let it sync, connect your phone with USB debugging, press Run.
If it offers to upgrade the Gradle plugin, you can decline.

## How the simulation works
- Prices are fetched about every 3 seconds. A signal is filled at the NEXT fetch, to mimic delay.
- Fills walk the order book, so a larger trade gets a worse price.
- Each exchange starts with cash and coins worth 5 times the trade size.
- Net = spread - fees (plus 18% GST) - buffer - tax on the gain.
- TDS (1%) is withheld from sale cash and shown separately, not counted as a cost.
- The app stops when it leaves the screen.

## Check accuracy
1. At a few signals, compare the app's buy and sell prices with both exchanges' order book screens.
2. Recalculate one row of the shared CSV by hand.
3. Run for several days, at different hours, and compare expected with filled profit.

## What it does not model
- One order filling while the other fails.
- Minimum order size, price and quantity rounding, API rate limits.
- Real queue position, rebalancing costs, withdrawal fees.
- Gains or losses on the coins you hold as the market moves.
- Your actual tax position. Ask a tax professional.

Good paper results do not show that real trading will be profitable.
