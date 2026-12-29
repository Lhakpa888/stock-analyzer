# Stock Research & Quant Trading Platform

## Project Overview

An intelligent stock research and quantitative trading platform designed to discover, analyze, validate, and simulate trading opportunities using data-driven strategies.

## Technology Stack
- **Backend:** Java 21, Spring Boot 4.1
- **Frontend:** React, TypeScript, Vite
- **Database:** PostgreSQL
- **Market Data:** Alpaca API
- **Testing:** JUnit 5, Playwright, Vitest

## Core Features

### Stock Analysis
- CAN SLIM stock screening
- Fundamental and technical analysis
- Financial health scoring
- Market regime detection
- Candlestick chart analysis

### Quantitative Research
- Historical candlestick pattern validation
- Directional bias analysis
- Momentum and breakout strategies
- Historical strategy backtesting
- Statistical confidence and risk analysis

### Fund managers (SEC 13F)
- The **Managers** tab lists the fund managers the app tracks (14 to start with), with each fund's latest quarter, filing date, number of holdings, last load and any error.
- Click a fund to see its holdings: ticker (linked to Analyze), company, shares, value, percent of the reported holdings, and whether the position is New, Increased, Reduced, Unchanged or Sold out since the quarter before.
- Add a fund by its SEC number (CIK), or remove one. **Load filings now** loads new filings for every fund and shows progress.
- 13F filings show quarter-end holdings. Funds file them up to 45 days after the quarter ends, so they can be weeks old, and they are not live trades.
- Loading needs LIVE mode and `SEC_USER_AGENT` (a contact e-mail; SEC requires it). Without either, the tab says why and the load and add controls are off.
- New filings are loaded every Saturday at 8 AM New York time, but only while the app is running (`THIRTEENF_CRON` changes the schedule).
- Optional `OPENFIGI_API_KEY`: OpenFIGI turns each holding's CUSIP into a ticker. It works without a key, and a free key makes it about 10 times faster.

### Trading Simulation
- Simulated paper trading on an internal ledger (the **Paper** tab never sends an order to Alpaca or any broker)
- Strategy performance tracking
- Risk management
- Trade entry and exit evaluation

### Trading at Alpaca
The **Trade** tab buys and sells through your Alpaca account. It uses Alpaca's practice account by default. Real orders are sent only when you click **Place REAL order**, and only with `TRADING_MODE=REAL`. Nothing in the app places an order by itself.

- Every order has a review step: practice or real money, shares, price, total, and the estimated loss if the stop is hit.
- Buys are limit orders in whole shares, paid from cash only. Each carries a stop-loss held at Alpaca, so it works while the app is closed. A sharp drop can still sell below the stop price.
- The stop starts working only when the buy has filled completely. The tab warns about any shares without a stop and offers to protect them.
- An unfilled buy and a stop both expire after 90 days. The tab shows the date.
- Sells are market orders during regular hours only. The stop has to be cancelled first; if the sell fails, the app puts it back.
- **Cancel all unfilled buys** never cancels a protective stop.
- If Alpaca doesn't answer, the order is shown as unknown and is never sent again by itself. Click **Check again** to resolve it.

## Setup

### Requirements

- **JDK 21.** The Gradle toolchain asks for Java 21 and finds an installed JDK 21 by itself. See "Java 21" below for installing it and for pointing Gradle at a JDK it does not find.
- **Node.js** 20.19+ or 22.12+ (for the frontend).
- **PostgreSQL**, running locally on port 5432.

### Database

Create the database once:

```bash
createdb stockradar
```

The backend connects to `jdbc:postgresql://localhost:5432/stockradar` as your operating-system user with no password. Flyway creates the tables on the first start. To use other settings, set `DB_URL`, `DB_USER`, `DB_PASSWORD` (and `DB_DRIVER`) in the environment or in `secret.env`. Tests never use this database; they run on an in-memory H2 database.

### Settings and secrets

```bash
cp secret.env.example secret.env
```

`secret.env` is gitignored and read from the folder you start the backend in. Real environment variables win over it. Never commit real keys.

- **DEMO mode** (the default when `DATA_MODE` isn't set): fully synthetic data, no keys and no network for prices. Good for trying the app.
- **LIVE mode** (`DATA_MODE=LIVE`, as in the example file): real data from Alpaca and SEC EDGAR. Fill in `ALPACA_API_KEY` and `ALPACA_API_SECRET` (use paper-account keys: the Trade tab's practice mode uses them too), `ALPACA_FEED` (`iex` is free, `sip` is the paid full feed) and `SEC_USER_AGENT` (must include a contact e-mail, per SEC policy).

Trading settings, all optional and only used in LIVE data mode:

| Setting | Default | Meaning |
|---|---|---|
| `TRADING_MODE` | `PRACTICE` | `OFF`, `PRACTICE` (Alpaca paper account) or `REAL` (real money) |
| `ALPACA_LIVE_API_KEY`, `ALPACA_LIVE_API_SECRET` | none | Live-account keys, used only when `TRADING_MODE=REAL` |
| `MAX_ORDER_USD` | `1000` | Largest single buy in dollars; never limits a sell |

The app has no login, so trading turns itself off if `SERVER_ADDRESS` opens the app to other computers. It also works only on this computer, from http://localhost:5173 (or http://127.0.0.1:5173).

Other useful settings, all optional: `SCAN_UNIVERSE` (default `ALPACA_LIQUID`; or `SP500`, `NASDAQ100`, `NASDAQ_ALL`, `NASDAQ_ETFS`, `ETFS`, `ALL` once universes are refreshed), `SCAN_UNIVERSE_MAX` (default 250, 0 = no cap), `SCAN_PRICE_FILTER_ENABLED` (default `false`, so the scan covers every price; set `true` to apply `SCAN_MIN_PRICE` / `SCAN_MAX_PRICE`, default $20 to $50), `INGESTION_ENABLED` (scheduled price download, default off), `INGESTION_SYMBOLS`, `INGESTION_UNIVERSE_SIZE`. See `src/main/resources/application.properties` for the full list.

### Run it

Backend (port 8080):

```bash
./gradlew bootRun
```

Frontend (port 5173, proxies `/api` to the backend):

```bash
cd frontend
npm ci
npm run dev
```

Then open http://localhost:5173.

### First run in LIVE mode

1. Refresh the stock universes (symbol master and index members):

   ```bash
   curl -X POST localhost:8080/api/v1/universes/refresh
   ```

2. Download price history. Use the **Ingestion** tab, or:

   ```bash
   curl -X POST "localhost:8080/api/v1/ingestion/runs"                 # benchmarks + INGESTION_SYMBOLS (+ liquid stocks if INGESTION_UNIVERSE_SIZE > 0)
   curl -X POST "localhost:8080/api/v1/ingestion/runs?symbols=AAPL,MSFT" # specific symbols
   ```

   Price download is only available in LIVE mode.

3. Run a scan from the **Radar** tab (**Run scan**). A scheduled scan also runs after the US close on weekdays.

4. Load SEC 13F filings for the tracked fund managers from the **Managers** tab (**Load filings now**). This needs `SEC_USER_AGENT`.

### Tests

```bash
./gradlew clean test bootJar             # backend tests (H2) and the runnable jar
cd frontend && npm run lint && npm test && npm run build   # frontend lint, unit tests, build
cd frontend && npm run test:e2e          # Playwright, needs the backend on :8080 and the frontend on :5173
```

## Development Roadmap

- [ ] Improve historical pattern validation and signal quality
- [ ] Strengthen out-of-sample strategy testing
- [ ] Research quantitative forecasting techniques
- [ ] Implement automated paper-trading workflows
- [ ] Improve strategy risk management
- [ ] Enhance the research dashboard
- [ ] Expand automated end-to-end testing
- [ ] Evaluate potential machine-learning integrations

## Java 21

The backend builds and runs on **Java 21 LTS**. The Gradle toolchain asks for Java 21, and Gradle finds an installed JDK 21 by itself in the usual places (on a Mac, `/Library/Java/JavaVirtualMachines`, which `/usr/libexec/java_home` lists).

Install JDK 21 on a Mac with either of these:

```bash
brew install --cask temurin@21
```

or download the Temurin 21 `.pkg` installer for macOS from https://adoptium.net/temurin/releases/?version=21 and run it.

Then check that Gradle sees it, and do a clean build:

```bash
/usr/libexec/java_home -v 21      # prints the JDK 21 folder
./gradlew -q javaToolchains       # should list a JDK 21
./gradlew clean test bootJar
```

If Gradle does not find the JDK (for example because it is in a folder Gradle does not search), point Gradle at it in your own `~/.gradle/gradle.properties`, not in the project's files:

```properties
org.gradle.java.installations.paths=/path/to/jdk-21/Contents/Home
```

Setting `JAVA_HOME` to the JDK 21 folder also works.

## Project Goal

Develop a reliable, transparent, and extensible quantitative research system that evaluates stock trading opportunities using reproducible analysis, realistic simulations, and statistical evidence.

**Status:** Active development

*Research and simulation only. Historical performance does not guarantee future results.*
