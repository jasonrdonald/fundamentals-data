# Fundamentals: architecture and reference

The detail behind the app: what the data covers, what each screen does, how the data pipeline runs, how the app loads data, and how to build it. The design rationale (sync engine, offline mode, network calls, key decisions) is in [DESIGN.md](DESIGN.md).

## What's in the data
| Covered | Detail |
|---|---|
| Indices | Nifty 50, Next 50, 500 and Midcap 150 (broad market); Bank, Financial Services, PSU Bank, IT, Auto, FMCG, Pharma, Metal, Energy and Realty (sectoral); Infrastructure, PSE, Consumption and MNC (thematic); India VIX. Edit [tools/indices.json](../tools/indices.json) to change the list. |
| Previous day | Open, high, low and close of the latest completed session, plus the previous close |
| Month-on-month | 72 months of open, high, low, close and volume, built from daily sessions |
| Daily history | 300 sessions of open, high, low, close and volume |
| Classification | Nifty 50 constituents with NSE's industry classification |
| Constituent stocks | About 300 stocks: all members of the Nifty 50, Nifty Next 50 and Nifty Midcap 150 (lists from NSE), plus a wishlist of other stocks ([tools/wishlist.csv](../tools/wishlist.csv), measured against the Nifty 500; an optional Yahoo column gives the Yahoo symbol for BSE-only or SME listings, whose history is kept and extended day by day). For each: 10 years of monthly prices, about a year of daily closes, P/E, P/B and market cap at the latest close (from trailing four-quarter profit, latest book value and shares outstanding; companies filing in USD are converted to ₹), 4 fiscal years of financials (revenue, profit, operating income, equity, debt, EPS) and up to 5 quarters. Source: Yahoo Finance. Amounts are in ₹ crore. |
| Nifty 50 history | Full monthly history since September 2007 (other indices keep 72 months) |
| Nifty 50 valuation | Month-end P/E, P/B and dividend yield since April 2012, from NSE's official daily index archive (`archives.nseindia.com/content/indices/ind_close_all_DDMMYYYY.csv`) |

The app calculates these from the data:
- **Performance:** 1D, 1W, 1M, 3M, 6M, YTD and 1Y returns, plus 3Y and 5Y CAGR
- **Momentum:** RSI(14), position relative to the 50- and 200-day moving averages, trend, and distance from the 52-week high and low
- **Volume:** latest volume, 20-session average, relative volume, and the 3-month vs 1-year trend
- **Risk:** 1-month and 1-year volatility

Not included yet:
- **Valuation for indices other than the Nifty 50.** The same NSE archive covers them. To add one, give it a `valuation` block in `tools/indices.json`.
- **Shareholding** (promoter, FII and DII holdings). This is only published through NSE/BSE pages that sit behind bot protection.
- **5 years of quarterly results.** The open source returns only the last few quarters.

## Features
- **Macro vs index (optional, off by default):** turn on *Macroeconomic data* on the Data page to download a separate macro file and get an Overview card that opens the lead/lag analysis. It lines up the RBI repo rate, 10-year G-sec yield, real GDP growth, USD/INR and Brent crude with any index's returns, monthly or quarterly. It shows the correlation at lags of −4 to +4 periods (does the indicator lead, move with, or follow the index?), stacked charts on one time axis, the index's average return in periods after hikes or cuts (rises or falls), and the recent periods. Turning it off deletes the download and hides the card.
- **Overview:** the Nifty 50 headline with its previous session, returns, momentum and volume. Also market breadth, India VIX, sector performance for a chosen period, and the Nifty 50 industry mix.
- **Indices:** filter by category, sort by any metric, and star indices for your watchlist (stored on this device only).
- **Index detail:**
  - previous-session open/high/low/close and the full set of returns
  - a 3M, 6M or 1Y price chart with the 50- and 200-day moving averages
  - momentum, volume and risk readings
  - monthly returns chart and a month-on-month table
  - daily volume
  - industry classification (Nifty 50 only)
  - **Performance by year** (Nifty 50 only): one row per year and one column per month, showing month-on-month returns. The last column is the calendar-year return (year to date for the current year), and an Avg row shows seasonality.
  - **P/E history** (Nifty 50 only): the same layout with month-end P/E, switchable to P/B or dividend yield. The last column is the year's average (to date for the current year).

  Both tables export to CSV. The Year column stays visible when you scroll sideways.
- **Stocks** (pick Nifty 50, Next 50, Midcap 150, Wishlist or F&O at the top; F&O gathers every tracked stock with futures and options on NSE; each stock is compared with its own index):
  - *Sectors* view: for 1M, 3M, 6M, YTD, 1Y or 3Y, shows which stocks in each NSE sector beat their index and by how many percentage points. It also gives each sector's beat count and equal-weighted average return.
  - *Rankings* view: top or bottom 10, 20 or 30 stocks for each section:
    - momentum (12-1 month)
    - valuation (P/E; top = cheapest)
    - growth (revenue)
    - quality (ROE)
    - performance (1Y return)
    - profit (profit growth)
    - volatility (top = steadiest)
    - alpha (Jensen's alpha vs the stock's index from 36 monthly returns)

    Each section also shows supporting measures.
  - *Distribution* view: a histogram of the index's stock returns for the chosen period, with a fitted normal curve (same mean and SD) and markers for the index return and the mean. It also shows:
    - mean, median, SD, skewness and excess kurtosis, with a plain-language reading
    - how many stocks beat the index, and the index's percentile among its stocks
    - actual vs normal-expected counts in each standard-deviation band, and outliers beyond 2σ
    - every stock with its z-score (exportable as CSV)
  - *All stocks*: a searchable list.
  - *Stock page*:
    - returns vs its index, with price rebased to 100 over 1Y, 3Y, 5Y or 10Y
    - every factor measure
    - a year-by-month return table
    - annual and quarterly financials

  The Sectors and Rankings views and the year-by-month table export to CSV.
- **Appearance:** tap the theme icon on the Overview to choose System default (follows the phone), Light or Dark. The choice is saved on the device. Charts and heat tables use colours tuned for each mode.
- **Compare:** up to 3 indices:
  - price rebased to 100 over 3M, 6M, 1Y (daily) or 3Y, 5Y (month-end)
  - a returns-by-period bar chart across 3M–5Y, switchable between total and annualised for 3Y/5Y, with exact values
  - every equity index ranked for the chosen window, with the compared ones marked
  - a side-by-side metric table
- **Reports:** a ranking by any metric, a trailing-returns matrix, a 12-month heat table of monthly returns, and the industry classification. Each report exports to CSV.
- **Portfolio** (the "Your portfolio" card on the Overview): import your own holdings from a broker backup file.
  - Template: the `superapp-portfolio` broker backup JSON (version 1). Only **Indian equity broker** accounts are imported: **Zerodha, HDFC Securities and Aionion Capital**. Other accounts in the file (US brokers, mutual fund houses, crypto wallets and exchanges) are listed in the preview and skipped.
  - Imported per broker: the holdings snapshot, trades, corporate actions and transfers, notes, and charges. Re-importing replaces those brokers' data.
  - A preview shows what will be imported and skipped before anything is stored.
  - *Holdings*: one position per security across brokers (merged by ISIN), with value, P&L on cost and the brokers that hold it. Stocks in the Nifty 50, Next 50 or Midcap 150 are priced at the dataset's latest close and open their stock page; everything else uses the broker's snapshot price.
  - *Allocation*: by sector, broker, index membership, and the largest positions.
  - *vs Index*: how many tracked holdings beat their own index over 1M–1Y, the value-weighted return, and each holding's 1Y return vs its index.
  - *Activity*: amounts bought and sold and charges paid by year, corporate actions, and the trade list.
  - **Privacy:** the portfolio is stored only in the app's database on the phone. It is never uploaded, the database is excluded from cloud backups, and client IDs are stored masked. Delete it any time from the Portfolio screen.
- **Data** (the storage icon on the Overview, or tap the dataset line under the title):
  - what is on the device vs what is published, and when it was last checked
  - **Check for updates**, **Download all again** and **Reset to bundled** (the watchlist and settings are kept)
  - the load order, with each part's version, size, record count, origin and load time
  - the precomputed analytics tables and their row counts
  - how the data is updated from public sources, with a link to run the pipeline on GitHub
  - an update timeline: published pipeline runs (what changed, failures) and this device's checks, downloads and loads

## Architecture
```
tools/build_dataset.py   pipeline step 1: public sources -> shared-data/dataset.json (stdlib Python)
tools/derive_parts.py    pipeline step 2: dataset.json -> shared-data/v4/ (3 parts + precomputed analytics)
tools/derive_v5.py       pipeline step 3: dataset.json -> shared-data/v5/ (a file per month/year; app 1.8.0+)
.github/workflows/       daily prices, weekly fundamentals, monthly full refresh; each commits changes
shared-data/v5/          what the app downloads: manifest.json, analytics, core, daily-YYYY-MM, monthly-YYYY, fundamentals
shared-data/v4/          the previous format, still published for app 1.7.0 and older
shared-data/dataset.json the full dataset (schemaVersion 3), still read by app versions up to 1.1
app/                     Android app
  ui/       Compose screens + @HiltViewModel (StateFlow UiState per screen, built off the main thread)
  domain/   models, analytics calculators (reference implementation), use cases
  data/     Room (single source of truth), sync engine, Retrofit + kotlinx.serialization,
            bundled seed (assets/seed = a copy of shared-data/v5)
  di/       Hilt modules
```

### Loading data without freezing the app
The dataset (schema 5, `shared-data/v5/`) is split into small files by how often they change:

| Files | Size (gzip) | Contents | Changes | Loads |
|---|---|---|---|---|
| `analytics` | ~300 KB (73 KB) | Precomputed metrics for every index and stock, benchmark returns, sector aggregates and the Nifty 50 calendar tables | Daily | Before the first screen |
| `core` | ~85 KB (16 KB) | Index list, constituents, stock list with market cap, P/E and P/B | Weekly | Before the first screen |
| `daily-YYYY-MM` (about 15) | ~70 KB (27 KB) each | One month of daily index bars and stock closes | Current month daily; closed months fixed | Before the first screen |
| `monthly-YYYY` (one per year) | up to ~50 KB (18 KB) each | One year of month-end index bars, stock closes and Nifty 50 valuation | Current year daily; closed years fixed | Last two years before the first screen, the rest in the background |
| `fundamentals` | ~270 KB (59 KB) | Annual and quarterly financials per stock | Weekly | In the background |

On a normal day only `analytics`, the current month, the current year and the manifest change: about 115 KB compressed, against about 600 KB for the three files of schema 4. Closed months and years change only when a split or bonus restates a stock's history, or the monthly full refresh corrects a past value. The oldest daily month is dropped whole when the window moves on.

How it works:
- **First launch** stores the primary files from the APK, shows the app, then loads the history files in the background. Every screen works from the primary files. Views that need older data (3Y/5Y comparisons, 3Y–10Y stock charts, a stock's year table and financials) show "Loading older history…" until the history lands, then fill in by themselves. After an app update that changes the data format, the stored data is cleared and reloaded from the APK (the watchlist and portfolio stay).
- **Every launch** downloads only `manifest.json` (about 3 KB compressed, revalidated with its ETag) and then only the files whose version changed. Each month and year file is merged into the stored series by date, and all primary files are written in one transaction so screens never mix two versions. Each file is checked against the manifest's SHA-256 before use.
- **Precomputed analytics:** metrics, group-bys and calendar tables are calculated once by the pipeline instead of on every phone at every launch. The app's Kotlin calculators remain the reference: `PublishedDatasetTest` recomputes every precomputed number from the raw data and fails if Python and Kotlin disagree.
- **Storage:** price history is packed into one database row per series (`BarCodec`, `PriceCodec`); writing one row per bar took about 3 s for the indices alone. Lists never load price history.
- **No main-thread work:** repository mapping and every screen's state are built on background dispatchers.

Measured on the emulator (release build):

| | Before | After |
|---|---|---|
| First launch, until the Overview shows data | ~6.5 s blocked (parse 0.9 s + write 5.6 s) | ~0.3 s for parts 1–2; history follows in ~0.3 s in the background |
| Every launch | downloads and parses the full 1.5 MB dataset (~1.9 s) | one ~2 KB manifest request; parts only when they change |
| Opening Stocks | 0.5 s of stock analytics | none (precomputed) |

Data flow:
- The app is offline-first: Room is the single source of truth, filled by `DatasetSync`.
- It ignores a manifest whose `schemaVersion` is newer than it supports, so a future format change can't crash older installs.
- Upgrading from 1.1 migrates the database (schema 5 to 6) and keeps the watchlist.

Stack: Kotlin 2.4, AGP 9.5, Compose BOM 2026.09, Material 3, type-safe Navigation, Hilt, Room, DataStore, Retrofit 3, OkHttp 5. minSdk 26, target/compile 37.

## Data pipeline
Sources (open endpoints, no login or cookies):
- **Prices and volume:** Yahoo Finance's chart endpoint, `query1.finance.yahoo.com/v8/finance/chart`. It's unofficial and has no service guarantee, so if it breaks, swap the fetcher in `build_dataset.py`.
- **Constituents and industries:** NSE's published CSV, `archives.nseindia.com/content/indices/ind_nifty50list.csv`.
- **F&O and surveillance markers:** NSE's daily F&O bhavcopy (`archives.nseindia.com/content/fo/BhavCopy_NSE_FO_0_0_0_YYYYMMDD_F_0000.csv.zip`; stocks with futures or options) and regulatory measures file (`archives.nseindia.com/content/cm/REG1_INDDDMMYY.csv`; ASM, GSM, ESM and IRP stages). The app shows them as tags after each stock's symbol.
- **Macro indicators** (separate file, `shared-data/macro/macro.json`, built by [`tools/build_macro.py`](../tools/build_macro.py)):
  - **RBI repo rate:** from the MPC decision history in [`tools/macro/repo_rate.csv`](../tools/macro/repo_rate.csv). Each run reads the current rate from rbi.org.in and, if it has changed, adds a row dated that day for review.
  - **10-year G-sec yield and real GDP growth:** OECD series via FRED CSV (`INDIRLTLT01STM`, `INDGDPRQPSMEI`).
  - **USD/INR and Brent:** month-ends taken from Yahoo Finance daily bars (`INR=X`, `BZ=F`).

Run it locally (`--mode` is `daily`, `weekly` or `full`; the default, `full`, downloads everything):
```bash
python tools/build_dataset.py --mode daily
```
```bash
python tools/derive_parts.py
```
```bash
python tools/derive_v5.py
```
To also refresh the copy bundled inside the app (do this before building a release):
```bash
python tools/derive_v5.py --seed-dir app/src/main/assets/seed
```

How the pipeline behaves:
- It increases `version` only when the data actually changed. The derive step gives each part its own version, so an update that only changes recent prices doesn't make phones download the history again.
- If a single index fails to download, it keeps the last good copy of that index and lists it under `failures`.
- It stops without writing anything if the Nifty 50 can't be fetched.
- Three scheduled workflows run both steps and commit any change. They share one queue, so two never write the dataset at once:

  | Workflow | Mode | When | What it downloads |
  |---|---|---|---|
  | [`update-dataset.yml`](../.github/workflows/update-dataset.yml) | `daily` | 22:53 IST Monday–Friday, retried at 02:11 and 06:47 IST (GitHub starts scheduled runs late or drops them) | Only the last few sessions per index and stock, appended to the stored prices. If a stock's stored closes no longer match Yahoo's (a split or bonus restates its history), that stock is re-downloaded in full. New index members and wishlist stocks are backfilled. |
  | [`update-fundamentals.yml`](../.github/workflows/update-fundamentals.yml) | `weekly` | Saturday 08:37 IST | Constituent lists and every stock's fundamentals. Prices are reused. |
  | [`refresh-history.yml`](../.github/workflows/refresh-history.yml) | `full` | 1st of the month, 08:43 IST | Everything (10 years of prices), replacing the stored copy to pick up any revisions |

  | [`update-macro.yml`](../.github/workflows/update-macro.yml) | — | 12th of the month, 10:00 IST | Macro indicators only (`tools/build_macro.py`), after that month's MPC decision. Writes `shared-data/macro/`; the price dataset is untouched |
  | [`add-to-wishlist.yml`](../.github/workflows/add-to-wishlist.yml) | — | By hand, to approve a request | Checks the requested tickers on Yahoo Finance, adds the valid ones to `tools/wishlist.csv` ([`tools/add_to_wishlist.py`](../tools/add_to_wishlist.py)), then starts a daily run so they're published |

  Each can also be started by hand from the repo's Actions tab; the daily one, which the app's Data page links to, lets you pick any mode.
- Each run that changes something is added to the manifest's `history`, which the app shows as the pipeline timeline.

Check that the published files match what the app expects. This parses them with the app's own decoder, checks sizes and checksums against the manifest, dates, OHLC consistency and history length, and compares every precomputed number with the app's calculators:
```bash
./gradlew :app:testDebugUnitTest --tests "*PublishedDatasetTest*"
```

The app reads the dataset from this repo through `dataset.manifestUrl` in `gradle.properties`; parts are fetched from the same folder:
```properties
dataset.manifestUrl=https://raw.githubusercontent.com/jasonrdonald/fundamentals-data/main/shared-data/v5/manifest.json
```
This repository is public, so anyone can read the dataset. Don't commit private data.

## Build
```bash
./gradlew :app:assembleDebug
```
```bash
./gradlew :app:testDebugUnitTest
```
Requires JDK 17+ (Android Studio's bundled JBR works).
