# Family Wealth Manager

A transaction-first family wealth and portfolio tracker. Every holding, cost basis and P&L figure is
**derived from a central transaction ledger** and can be rebuilt from it at any time.

> Tracking only. The app never stores brokerage logins, trading passwords or OTPs, and never places trades or redemptions.

## Status

| Phase | Scope | State |
|---|---|---|
| 1 Foundation | Spring Boot + React apps, PostgreSQL/Flyway, auth (JWT + rotating refresh cookie), roles, family members, groups, investment accounts, user/permission admin | **Done** |
| 2 Transaction engine | Ledger, validation, processing service, FIFO lots, holdings projection, corporate actions (split, bonus, rights, merger, demerger), transfers between members, realized & unrealized P&L, corrections/reversals with audit, reconciliation | **Done** |
| 3 Import | CSV/Excel upload (template, Zerodha trade book, any spreadsheet with column mapping), row-level preview with errors/warnings, oversell check before posting, exact and possible-duplicate detection, remembered value mappings, all-or-nothing commit through the shared posting service, undo, holdings-statement reconciliation | **Done** (the CAMS/KFintech mutual fund CAS PDF is read too; the NSDL/CDSL depository CAS and contract notes are not yet supported) |
| 4 Market data | Provider abstraction and registry; AMFI daily NAVs (no key), mfapi.in NAV history (no key), EODHD stocks/ETFs/FX (needs `EODHD_API_KEY`); scheduled + on-demand refresh with run log, single-run lock, history back-fill, coverage report naming missing settings | **Done** |
| 5 Valuation snapshots | Daily values per family member (rebuilt automatically after imports, back-dated trades or new price history), value-over-time chart, change since the previous weekday, account-level fees/dividends in totals, keyless NSE closing prices (latest + history) | **Done** |
| 6 Analytics | Money-weighted return (XIRR) for any scope, each member and each holding; money in/out and gain; comparison with Nifty 50, Nifty Next 50, Nifty Midcap 150 and gold on the same cash flows; Analytics page and dashboard XIRR | **Done** |
| 7 Advanced | Dividend register (TDS, yield, by year/holding/member) and capital gains by financial year (short/long term under Indian holding-period rules, CSV), SIP manager (plans checked against ledger purchases, missed/due instalments, SIPs spotted in history), net worth (deposits, property, gold, PPF/EPF/NPS, loans; dated values, FD interest calculated, monthly history), watchlists (prices, day/period changes, target-price and move alerts, in-app alert notifications), notification centre (bell, inbox, per-type preferences with thresholds, email when SMTP is set), encrypted document store (content-checked uploads, search, audited download/delete) | **Done** |
| 8 Testing & deployment | Security tests, architecture rules, acceptance-test traceability, HTTPS production overlay, encrypted backups and restore, health checks, readiness report | **Done** |
| 9 Insights & planning | Look-through exposure and fund overlap, tax harvesting, asset allocation and rebalancing, fund costs, goals, risk and returns; alerts from them and a monthly family summary; planners (what if markets fall, loan prepayment, retirement) | **Done** |
| 10 Safety & onboarding | Two-step sign-in (authenticator codes, recovery codes, family rule, admin reset), mutual fund CAS PDF import, family emergency file (nominees, contacts, encrypted notes), first-time guided tour, Help page with a guide video | **Done** |

Navigation items for unbuilt modules are visible but disabled and labelled with their phase.

## Architecture

```
frontend/  React 18 + TypeScript + Vite + MUI + Recharts + React Hook Form + Zod
backend/   Java 21, Spring Boot 3.5, Spring Security, Data JPA, Flyway, PostgreSQL
```

Modular monolith (`com.familywealth.*`): `auth`, `family`, `account`, `instrument`, `transaction`,
`holdings`, `marketdata`, `analytics`, `audit`, `notification`.

**One calculation path.** `TransactionProcessingService` is the only way to create, correct or reverse
ledger entries (manual entry and every importer call the same method with a different
`PostingContext`). After every change it replays the affected positions' *entire* ledger through the
pure-Java `PositionLedgerEngine` inside one DB transaction, guarded by PostgreSQL advisory locks.
A back-dated or corrected entry that would make any later sale invalid is rejected and nothing is saved.

### Accounting rules
- Acquisition cost = gross + charges + taxes. Disposal proceeds = gross - charges - taxes.
- Lots are matched **FIFO** by acquisition date (stocks and MF units).
- Split: quantity × ratio, cost unchanged. Bonus: zero-cost lot dated on allotment. Fractional bonus entitlements are not credited.
- Transfers, mergers and demergers carry cost and original acquisition dates. No P&L is realized.
- Dividends/IDCW are income (gross; TDS tracked separately), never a cost reduction. IDCW reinvestment = income + new lot at the reinvested amount.
- Standalone charges are expensed; charges on a trade are capitalized/netted.
- Money: `BigDecimal`, scale 4 stored / 2 reported, `HALF_EVEN`. Quantities scale 8. No float/double for money.
- Corrections never overwrite: the original row becomes `SUPERSEDED`, a new `ACTIVE` row references it; deletions become `REVERSED`. Every change is in `audit_logs`.
- Missing prices are **never zero**: the holding is reported as unvalued and totals say they are incomplete. Price freshness (`LIVE`, `END_OF_DAY`, `LAST_KNOWN`, `STALE`, `MANUAL`…) and source are shown for every valuation.

## Running locally

### Option A: Docker (recommended)
```bash
cp .env.example .env        # set DB_PASSWORD and JWT_SECRET (openssl rand -base64 48)
docker compose up --build
```
Open http://localhost:3000. The first registered user becomes the administrator.

### Option B: from source
Requirements: **JDK 21+**, **Node 20+**, PostgreSQL 14+.

```bash
# database
createuser familywealth -P          # password: familywealth (dev default)
createdb -O familywealth familywealth

# backend (dev profile: dev JWT secret, open registration, reset links logged when SMTP is unset)
cd backend && ./mvnw spring-boot:run

# frontend (proxies /api to :8080)
cd frontend && npm install && npm run dev     # http://localhost:5173
```
API docs: http://localhost:8080/swagger-ui.html (disabled in `prod` unless `SWAGGER_ENABLED=true`).

## Deploying to a server (production)

The production overlay adds **HTTPS with automatic certificates** (Caddy), secure cookies, required secrets, and **encrypted daily
backups**. You need a Linux server with Docker, a domain whose DNS points at it, and ports 80 and 443 open.

```bash
git clone <your repo> && cd family-portfolio-manager
cp .env.example .env && chmod 600 .env
# Fill in .env (generate each secret separately, never reuse one):
#   DOMAIN=wealth.example.com           ACME_EMAIL=you@example.com
#   DB_PASSWORD=$(openssl rand -hex 24)
#   JWT_SECRET=$(openssl rand -base64 48)
#   DOCUMENT_ENCRYPTION_KEY=$(openssl rand -base64 32)
#   BACKUP_PASSPHRASE=$(openssl rand -hex 32)
#   optional: SMTP_* (password reset, email notifications), EODHD_API_KEY (BSE/foreign prices)
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build
docker compose -f docker-compose.yml -f docker-compose.prod.yml ps        # all services "healthy"
```

Open `https://<DOMAIN>`: the first person to register becomes the administrator; everyone else is created by the administrator
(Admin → Users & Access). Then open **Settings → System readiness**, which lists anything still missing or risky.

| Piece | What it does |
|---|---|
| `caddy` | The only public service. Gets and renews certificates, redirects HTTP to HTTPS, adds HSTS |
| `frontend` | nginx serving the app and proxying `/api` to the backend, with strict security headers (CSP, no framing, no sniffing) |
| `backend` | Runs as a non-root user; health-checked on `/actuator/health/readiness` (includes the database); not published |
| `postgres` | Published only on `127.0.0.1` for local maintenance |
| `backup` | Encrypted `pg_dump` and uploaded files, at start and every `BACKUP_INTERVAL_HOURS` (24), kept `BACKUP_KEEP_DAYS` (30) in `BACKUP_DIR` (`./backups`) |

**Keep these safe, away from the server:** `.env` (above all `DOCUMENT_ENCRYPTION_KEY` and `BACKUP_PASSPHRASE`, without which
documents and backups cannot be opened) and copies of `BACKUP_DIR` (for example `rclone` or `rsync` to another machine nightly).

**Restore** (replaces the database; stop the backend first):
```bash
docker compose -f docker-compose.yml -f docker-compose.prod.yml stop backend
docker compose -f docker-compose.yml -f docker-compose.prod.yml run --rm -v family-portfolio-manager_uploads:/uploads \
  --entrypoint restore.sh backup 20261212-020000          # the date-time prefix of the backup files
docker compose -f docker-compose.yml -f docker-compose.prod.yml start backend
```
Test a restore now and then on a spare machine: an untested backup is not a backup.

**Updating:** `git pull`, then the same `up -d --build`. Database changes are applied automatically (Flyway) and never edit past
migrations. **Logs:** `docker compose ... logs -f backend` (rotated, 5 × 10 MB per service).
**Monitoring:** point an uptime checker at `https://<DOMAIN>/actuator/health` (returns `{"status":"UP"}`, no details).

Environments: `dev` profile (from source, open registration, dev secret), `test` profile (automated tests, Testcontainers), and
`prod` (default in Docker: errors without internals, Swagger off, secrets required).

## Troubleshooting

- **`class file version 65.0 ... only recognizes class file versions up to 62.0`** or *"This project needs JDK 21 or newer"*: Maven is running on an older JDK. Point `JAVA_HOME` at JDK 21+ (`java -version` must report 21 or later).
- **Integration tests are skipped**: Docker is not reachable. With Docker Engine 29+, `src/test/resources/docker-java.properties` pins the API version Testcontainers uses.
- **Market data run says "could not open network connections"** (seen with recent JDKs on some Windows machines, where the default temp folder cannot hold the JDK's internal socket): start the backend with `-Djdk.net.unixdomain.tmpdir=C:\Temp` (any writable folder with a short path).
- **Docker Compose: port already in use**: PostgreSQL is published on host port 5433 (`POSTGRES_HOST_PORT`) so it does not clash with a local PostgreSQL.

## Configuration

| Variable | Purpose |
|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | PostgreSQL connection |
| `JWT_SECRET` | Base64, ≥ 32 bytes. **Required outside dev** |
| `JWT_ACCESS_TTL` / `JWT_REFRESH_TTL` | ISO-8601 durations (default 15 min / 14 days) |
| `REFRESH_COOKIE_SECURE` | `true` behind HTTPS (required in production) |
| `REGISTRATION_MODE` | `INVITE_ONLY` (default: new families join with an invite link) or `OPEN` (anyone can create a family space). The platform administrator can switch this in the app; `FIRST_USER_ONLY` is the old name of `INVITE_ONLY`. |
| `HTTP_BIND` | `127.0.0.1` (default: only this computer can open the app on port 3000) or `0.0.0.0` to allow other devices on your network. Plain HTTP: use `docker-compose.prod.yml` (HTTPS) for anything beyond your home network. |
| `SESSION_IDLE_TIMEOUT` | Sign out after this long without activity (default `PT30M`, i.e. 30 minutes). A warning appears 2 minutes before. |
| `SESSION_MAX_AGE` | Password needed again after this long, however active (default `P7D`, i.e. 7 days). |
| `TOPUP_CHECK_CRON` | When the Lumpsum Check runs (default `0 0 12 * * MON-FRI`: 12:00 on weekdays, India time). `TOPUP_SCHEDULER_ENABLED=false` turns it off. Needs `EODHD_API_KEY` with real-time (delayed) quotes. |
| `CORS_ALLOWED_ORIGINS`, `FRONTEND_URL` | Frontend origin (used for CORS and reset links) |
| `SMTP_*`, `MAIL_FROM` | Email for password reset. If unset, emails are **not sent** and a warning names the missing settings |

| `APP_TIME_ZONE` | The family's calendar for "today": trade-date checks, SIP due dates, valuations (default `Asia/Kolkata`; timestamps are stored in UTC) |
| `DOCUMENT_ENCRYPTION_KEY` | Base64 of 32 random bytes (`openssl rand -base64 32`). Documents are stored encrypted with it; **without it uploads are refused**. Back it up: stored documents cannot be opened without it |
| `EODHD_API_KEY` | Stock/ETF/FX prices from eodhd.com. Empty = disabled; affected holdings show “no price” and Admin → Market Data names this setting |
| `AMFI_ENABLED` | Mutual fund NAVs from AMFI (public, default `true`) |
| `NSE_BHAVCOPY_ENABLED` | NSE's public daily closing prices for NSE-listed securities (default `true`, no key) |
| `NOTIFICATION_SCHEDULER_ENABLED` | Run the daily notification checks in this instance (default `true`): summary/portfolio move/missing prices at 18:00 on weekdays, SIP reminders at 08:00 |
| `SNAPSHOT_SCHEDULER_ENABLED` | Rebuild daily portfolio values in this instance (default `true`) |
| `MARKET_DATA_SCHEDULER_ENABLED` | Run scheduled refreshes in this instance (default `true`) |
| `app.notifications.insights-cron` | When Insights alerts run (default `0 30 9 * * *`): asset mix off target, tax-free allowance unused (Feb–Mar), goals behind. Off with the notification scheduler. |
| `app.notifications.monthly-cron` | When the monthly family summary is sent (default `0 0 8 1 * *`: 08:00 on the 1st). By email too when SMTP is set and the person has email on for it. |
| `STORAGE_DIR` | Where uploaded import files are kept for audit (default `./data/files`; a Docker volume in Compose) |

Never commit `.env`, real API keys or passwords.

## Market data

Prices are stored as normalized rows (`market_prices`, `fx_rates`) with their source, date and quality; valuation never knows which
provider supplied them, so providers can be swapped by editing `ProviderRegistry` alone.

| Provider | Covers | Credentials | Stored as |
|---|---|---|---|
| AMFI daily file | Latest NAV of every Indian MF scheme (matched by scheme code, then ISIN) | none | `END_OF_DAY`, type NAV |
| mfapi.in | MF NAV history for back-fill (public mirror of AMFI data) | none | `END_OF_DAY` |
| NSE daily closing prices (bhavcopy) | Closing prices of everything traded on NSE, today and history (UDiFF files since July 2024, legacy files before), matched by ISIN then symbol | none | `END_OF_DAY`, type CLOSE |
| EODHD | Stocks/ETFs on NSE, BSE, US, LSE (ticker `SYMBOL.EXCHANGE`, or the instrument's *market data symbol*), USD/GBP/... → INR rates | `EODHD_API_KEY` | quotes `DELAYED` (never `LIVE`), history `END_OF_DAY` (unadjusted close: splits are applied by the ledger) |

- **Order**: for NSE-listed securities EODHD is used when configured (intraday, delayed quotes); otherwise NSE's daily closing prices. BSE-only shares need EODHD or manual prices.
- **History**: Admin → Market Data → *Load history for all holdings* fetches daily prices for every investment ever held, from its first transaction, in the background (NSE: one public file per trading day).
- **Schedule** (Asia/Kolkata): Mon–Fri 16:15 prices + FX; Mon–Sat 23:15 prices (after AMFI publishes). Admins can refresh or back-fill on demand under **Admin → Market Data**.
- **Never fabricated**: values that are not positive, dated in the future, or in the wrong currency are rejected and logged. A provider outage keeps the last known price, which then ages to `STALE` (after 4 days). Holdings with no price are shown as unpriced and excluded from totals, never valued at zero.
- **Checks**: a move of more than 40% since the previous price is stored but flagged in the run log (usually an unrecorded split/bonus).
- **One run at a time** across instances (unique index on running runs); runs stuck for over 2 hours are marked abandoned.

## Tax-year reports (Phase 7)

- **Capital gains** (Reports): every sale in a financial year (April–March), matched first-in first-out, classified by holding
  period: listed shares and equity funds are long term after more than 12 months; other listed securities (e.g. gold ETFs) after
  12 months for sales from 23 Jul 2024 (36 months before); debt funds bought from 1 Apr 2023 are always short term; other assets
  24 months (36 before 23 Jul 2024). Same-day trades are marked intraday, shares bought before 1 Feb 2018 are flagged for
  grandfathering, and funds without a category (or hybrid funds) are flagged instead of guessed. It classifies; it does not compute tax.
  Costs include STT as recorded, which is not deductible for tax: add it back for a return.
- **Dividends**: dividend and IDCW income by month, investment and member with TDS, plus yield on cost and current yield over the
  last 12 months. Both reports download as CSV.

## SIP manager (Phase 7)

- A SIP plan records what you intend to invest: fund, member, account, amount, monthly/quarterly/weekly day, start/end date and an
  optional yearly step-up. **It never places, changes or cancels orders**; set up mandates with your fund house or broker.
- Each due instalment is matched to a purchase already in the ledger (imported or manual) from 5 days before to 10 days after the due
  date, within 2% (minimum ₹10) of the amount; each purchase counts once. Unmatched instalments are *due* for 10 days, then *missed*;
  instalments falling inside a pause are *skipped*.
- **Record a payment** posts an ordinary `SIP_PURCHASE` (or `BUY` for stocks) through the transaction processing service, keyed by
  plan and due date so a double click does not record it twice. Removing a plan leaves its purchases in the ledger.
- Regular monthly purchases of the same scheme (3+ consecutive months, similar amount and day) that are not tracked yet are offered
  as one-click plans. Holding value is shown only when the scheme has a current price.

## Net worth (Phase 7)

- **Net worth = total assets − total liabilities.** Total assets = investments at market value (from the ledger and prices) + assets
  recorded on the Net Worth page: fixed/recurring deposits, bank balances, physical gold, SGBs, bonds, PPF, EPF, NPS, real estate,
  insurance surrender value, crypto, cash. Liabilities: home, personal, vehicle and education loans, credit cards, other.
- Values are **dated entries** (your estimate or from a statement) and kept as history; a second value for the same date is refused
  rather than overwritten. Each item shows its valuation date and source; values older than 180 days are flagged for update.
- A fixed deposit can instead be **calculated from its terms** (amount, rate, compounding, start, maturity): interest compounds on each
  completed period and accrues simply for the part-period, stopping at maturity. Before tax.
- Items with no value yet are listed and **left out of totals, never counted as zero**; the same goes for unpriced investments.
- Jointly held items count only the family's ownership share. Closing an item (sold, matured, repaid) makes it zero from that date only.
- History shows month-end net worth for the last 24 months; today's point uses the live valuation.

## Watchlists (Phase 7)

- Each user has their own watchlists (other users, admins included, cannot see them) of stocks, ETFs and funds, with notes.
- Each row shows the latest end-of-day price or NAV with its date and source, the day's change and the change over 1W/1M/3M/1Y and since
  it was added. A period is left blank when price history does not reach back that far; it is never shown as 0%.
- Watched investments are part of the scheduled price refresh; **Refresh prices** fetches one watchlist now. Admin → Market Data →
  back-fill also loads a year of history for watched investments.
- **Alerts:** price at or above / at or below a target (fires once, then switches off until re-armed), or a daily move of a given % up,
  down or either way (at most once per price date). Alerts are checked whenever new prices are stored, only on current prices (never
  stale ones), and arrive as in-app notifications. **They never buy or sell anything.**

## Notifications (Phase 7)

- The bell in the top bar shows unread notifications; **Notifications** has the full inbox (filter by type) and **Settings**.
- Types: watchlist alerts, a big daily move in a holding (default 5%), a big daily move in the portfolio (2%), the daily summary,
  mutual fund NAV updates (off by default), upcoming SIP instalments (3 days ahead), holdings without a current price (only when that
  list changes), market data refresh failures (administrators) and finished imports. Thresholds are per user.
- Each user only hears about family members they are allowed to see. Every notification has a dedupe key, so a check that runs again
  (a second refresh, a restart) never repeats it.
- Channels: in-app always; **email** when SMTP is configured (otherwise the settings page names the missing `SMTP_*` settings and email
  cannot be switched on); **WhatsApp** is not available: it needs an approved WhatsApp Business API provider, which is not configured.
- Price-related notifications are checked as soon as new prices are stored; the others run on the schedule above. Administrators can
  run them now with `POST /api/v1/notifications/run-checks`. Notifications never trade.

## Two-step sign-in, CAS import, emergency file, tour and Help (Phase 10)

- **Two-step sign-in** (Settings): after the password, a 6-digit code from an authenticator app (RFC 6238; Google/Microsoft
  Authenticator and others). Setup shows a key to type in and a link that opens the phone's app; 10 one-time recovery codes are shown
  once. The secret is stored encrypted with `DOCUMENT_ENCRYPTION_KEY` (setup is refused, naming the setting, without it); recovery
  codes and sign-in tickets are stored only as hashes. A code works once; wrong codes count towards the same lockout as wrong
  passwords. A family administrator can **require** it for everyone (the server then answers `TWO_FACTOR_SETUP_REQUIRED` to anything
  but setting it up) and can **reset** it for someone who lost their phone, which also ends their sessions. There is no QR code yet
  (it needs a small extra library): the key or the link adds the account.
- **CAS import** (Import → Mutual fund CAS (PDF)): the Consolidated Account Statement CAMS or KFintech email. The PDF password
  (usually the PAN in capitals) opens it once and is never stored or logged. Purchases, SIPs, redemptions, switches, IDCW and stamp
  duty become rows in the usual review screen; reversed transactions are left out with the one they reverse; anything unclear is left
  out and listed. Each scheme is checked against the statement's closing units, and re-importing a statement flags duplicates.
  Rows go into the account chosen at upload, with the folio in the notes.
- **Emergency file** (family administrators): nominees for each account and asset (shares must add up to 100%), people to contact,
  and where the will, papers and locker are (encrypted). A readiness score lists what is missing; the page prints as one sheet; the
  family data download includes it. Recording a nominee here does not register it with the bank or fund house.
- **Planners**: what a market fall does to net worth and each goal, prepaying a loan against investing the money, and retirement
  (corpus needed, on course for, extra monthly investing, how long it lasts, retiring 3 years earlier or later). Calculations only.
- **Tour and Help**: a short guided tour shows once to each new person (Next, Back, Skip; Esc and arrow keys) and can be taken again
  from the account menu or Help. Help has the guide video with chapters, how the parts fit together, and every part in a sentence.
  The video is `frontend/public/help/family-wealth-guide.webm` (about 3 minutes, captions in the picture, no sound). To remake it
  after the screens change, run the app with **demo data only** and:

  ```
  cd frontend
  DEMO_EMAIL=demo@example.test DEMO_PASSWORD=... node scripts/make-guide-video.mjs
  ```

  It uses a hidden Edge or Chrome (`CHROME_PATH` to choose) and nothing else; chapters and captions are in `src/help/guide.json`.

## Documents (Phase 7)

- Upload contract notes, fund statements, CAS, capital gains and dividend statements, account statements and tax papers as **PDF,
  Excel (.xlsx/.xls) or CSV**, up to 20 MB. Each belongs to a family member and can also be linked to an account and an investment.
- Files are **checked by their content**, not their name or the browser's MIME type: a renamed file (for example a zip called
  `.pdf`) is rejected. File names are cleaned of paths. The same file cannot be stored twice (SHA-256).
- Files are **encrypted at rest** (AES-256-GCM, a fresh IV per file, bound to its storage key) with `DOCUMENT_ENCRYPTION_KEY`; the
  database holds only metadata and the checksum, which is checked again on download.
- Seeing a document needs view access to its family member; uploading, editing and deleting need edit access. Someone without
  access gets "not found". Uploads, downloads, edits and deletions are written to the audit log.
- Deleting needs a reason. The document disappears from the list; the encrypted file and the reason are kept for the audit trail.
- Downloads are always attachments (`nosniff`, no caching). To read the transactions out of a mutual fund CAS, import it under
  Import → Mutual fund CAS (PDF) instead (see below).

## Returns and benchmarks (Phase 6)

- **XIRR** is computed from the ledger's actual cash flows: purchases, fees and taxes are money in; sale proceeds and dividends are
  money out; today's value of open holdings closes the series. Reinvested dividends, splits, bonuses and cash deposits are not flows.
  Transfers between family members are not flows for the family view, but count at their carried cost for each member's own view.
- If any holding has no price, today's value is unknown and the XIRR is reported as **unavailable** with the reason, never as 0%.
- **Benchmarks** use the same cash flows: each rupee buys index units on the day it was invested, each rupee taken out sells them
  (public-market equivalent). Indices are tracked through NSE-listed index ETFs (NIFTYBEES, JUNIORBEES, MID150BEES, GOLDBEES by
  default, configurable under `app.analytics.benchmarks`), priced from NSE's daily files and loaded with the price history.
- For holdings held under a year, XIRR annualises a short result and can look extreme; the absolute return is shown alongside.

## Daily values (Phase 5)

`member_daily_values` holds one row per family member per weekday: invested amount, market value of priced holdings and the cost of
those holdings, and cumulative realized P&L, income and charges (including account-level fees and dividends). It is derived data:

- Any ledger change (manual entry, import, correction, reversal) or new price/exchange rate marks the affected members from that date;
  a background job rebuilds marked members every couple of minutes, and records every member's values each night (23:45 IST).
- A day's price is the latest stored price on or before that day. Older than the staleness limit → used but counted as stale; older
  than 90 days → not used. Holdings without a usable price are counted, never valued at zero; the chart shows such days as incomplete
  and compares value with the cost of the priced holdings only.
- *Change since the previous weekday* is the change in total P&L at current prices, so buying or selling does not show up as a gain or loss.
- Admins can rebuild everything (Admin → Market Data → *Rebuild daily values*); `SNAPSHOT_SCHEDULER_ENABLED=false` disables the job.

## Importing statements

1. **Import → Upload file**, choose the kind of file:
   - **Family Wealth template**: download it from the Import page. Columns: `member, account, type, trade_date, settlement_date, symbol, exchange, isin, scheme_code, instrument_name, quantity, price, gross_amount, charges, taxes, currency, fx_rate, ratio_from, ratio_to, external_reference, notes`. Member/account columns are optional if you pick defaults.
   - **Zerodha trade book**: Console → Reports → Tradebook (equity) CSV/Excel. `trade_id` becomes the reference, so re-importing the same trades is caught as an exact duplicate. Trade books carry no brokerage/STT, so cost basis excludes them unless you add them.
   - **Nuvama P&L report** (Equity Overview & Historical, .xlsx): real trades from *Detail Realised* + *Unrealised Details* (a buy split across both sheets is merged back), with brokerage/GST/exchange/SEBI fees as charges and STT/stamp duty as taxes, plus IPO allotments, bonus credits and dated dividends. Depository (NSDL/CDSL) credits have no cost in the report; record those yourself, then re-check.
   - **Groww stocks P&L report** (.xlsx, *Trade Level* sheet): trades are rebuilt from the matched lots (same ISIN + buy date + price = one purchase; same ISIN + sell date + price = one sale), using Groww's exact lot values. Split lots merge into the original purchase at the split-adjusted price, bonus lots become bonus credits, demerger lots become purchases at Groww's apportioned cost. Only a period total of charges is given; it is imported as one account-level fee. Sales before the report period are not in the file.
   - **Demergers in broker reports**: brokers date the new company's shares with the parent's original purchase and split the cost (Groww labels only some of them). *Import → Demergers to record* finds them (labelled lots, and purchases dated before the shares ever traded, which needs price history), suggests the parent (same purchase dates, already trading then), and after you enter the demerger date and check a preview, restates them in one transaction: parent purchases corrected to full cost (originals kept in history), the demerger recorded on that date with the broker's cost split, placeholder purchases reversed. Re-importing the report afterwards does not bring the placeholders back.
   - Re-importing overlapping periods is safe: each trade gets a stable reference, so trades already imported from another report are flagged as duplicates.
   - **Other spreadsheet**: any one-row-per-transaction file; you confirm which column holds which field.
   - **Holdings statement**: a broker/RTA holdings list (template or e.g. Zerodha holdings export). It is compared with the ledger as of the statement date and **never changes anything**.
2. The file is read and every row is validated with the same rules as manual entry, then each affected holding is replayed with the new rows so a sale of more units than held is flagged before anything is saved.
3. Review: rows are **Ready**, **Ready · check** (warnings, e.g. an amount that does not equal qty × price, or a value that was rounded), **Error**, **Duplicate** (same reference already in the ledger, never imported), or **Possible duplicate** (same holding, type, date and quantity; you choose import or skip).
4. Broker reports identify shares by ISIN. Investments not yet in the instrument list are shown with **Review and add**: they are matched against NSE's public listing files (main board, SME, ETFs) and created in one step after you confirm. BSE-only shares are not in those files; enter their BSE symbol or scrip code.
5. Unrecognised values (an unknown symbol, member name, account or transaction description) can be fixed with **Fix**: the answer is remembered for future imports and all matching rows are checked again.
6. **Import** posts every ready row in one database transaction. If the ledger rejects any row, nothing is saved and that row is marked with the reason.
7. **Undo import** later reverses (never deletes) every transaction it created, provided nothing recorded afterwards depends on them.

Dates are read as ISO (`2024-03-05`) or day-first (`05/03/2024` = 5 March). A date that only makes sense month-first is rejected rather than guessed; set the date format for that import instead. Blank numbers stay blank (never 0); unreadable values are errors.

## Tests

```bash
cd backend && ./mvnw test     # engine, XIRR/CAGR and import parser unit tests; API integration tests need Docker (Testcontainers)
cd frontend && npm test
```

Import parsing is covered by `FileReadersTest`, `ValueParsersTest`, `RowNormalizerTest` and `BrokerReportAdaptersTest` (made-up workbooks in each broker's layout; set `FW_REAL_REPORTS_DIR` to also run `RealReportsSmokeTest` over your own reports locally); `ImportApiIntegrationTest` runs preview → commit → duplicate detection → reconciliation → undo against PostgreSQL.
Key deterministic ledger cases (`PositionLedgerEngineTest`, `XirrCalculatorTest`, `LedgerApiIntegrationTest`) cover
multiple purchases, partial/complete FIFO sales, split, bonus, SIP, partial/full redemption, IDCW reinvestment,
dividends, FX P&L, transfers, merger, demerger, back-dated entries, idempotency, corrections, consolidated = sum of
members, member-level authorization, and XIRR against Excel's reference result.

### Frontend tests

`cd frontend && npm test` (Vitest, React Testing Library, user-event). Flow tests render the **whole app** (router, sign-in,
layout, page) against an in-memory fake backend plugged into the real API client (`src/test/server.ts`), so interceptors, token
renewal and error handling run as in the browser, and every request can be checked:

| Area | What is tested |
|---|---|
| Forms | Sign-in and registration validation (email, password rules, confirmation) before any request; transaction entry validation, exact decimal payload and idempotency key; server rejections shown without losing input |
| API integration | Bearer token on every call, silent renewal of an expired token, retry after a server error, member filter sent to every dashboard request, multipart document upload |
| Dashboard | Totals, XIRR, day change, top performers, recent transactions, concentration note, empty family, missing prices shown as "—" never ₹0 |
| Roles | Read-only users see no write actions; admin pages and links hidden from non-administrators |
| Components | Indian money format, gain/loss with arrow and sign (not colour alone), price source and freshness chips |
| Notifications | Unread badge, opening a notification marks it read and navigates, type filter, mark all read |
| Responsive | Navigation open on desktop, folded behind a menu on a phone and closed after choosing a page; main actions reachable on a phone |

Browser features jsdom lacks are shimmed in `src/test/browser.ts`; `setViewport(width)` drives MUI breakpoints. Tests pass in any
time zone (checked in Asia/Kolkata and UTC).

### Security tests

`SecurityIntegrationTest` covers: first-user-only registration, password policy and bcrypt (cost 12) hashes; rejection of missing,
tampered, expired, wrong-key and unsigned tokens; admin-only endpoints; family-member authorization; read-only users cannot
write; account lockout after 5 failed logins and identical answers for unknown and wrong accounts; refresh-token rotation with
theft detection (reuse revokes the session); HttpOnly/SameSite=Strict cookie; security headers; CORS allow-list; SQL-injection
and malformed input; login rate limits that a fake `X-Forwarded-For` cannot dodge; the API-wide rate limit; readiness for admins.
`DocumentSecurityTest` covers upload validation by content and encryption tampering. `ArchitectureRulesTest` enforces the
mandatory architecture in the source itself.

### Acceptance tests (spec section 35)

| Spec test | Covered by |
|---|---|
| 1 Multiple purchases: quantity, average cost, cost basis | `PositionLedgerEngineTest.multiplePurchases`, `LedgerApiIntegrationTest.buysSellAndIdempotency` |
| 2 Partial sale reduces quantity, realized P&L by FIFO | `PositionLedgerEngineTest.partialSaleFifo`, `completeSale` |
| 3 SIP instalments increase units and cost basis | `PositionLedgerEngineTest.sipInstallments`, `SipIntegrationTest` |
| 4 Partial redemption reduces units, realized P&L | `PositionLedgerEngineTest.partialRedemption`, `fullRedemption` |
| 5 Importing the same statement twice does not duplicate | `ImportApiIntegrationTest.reuploadingTheSameFileFindsExactDuplicates` |
| 6 Changing the price provider needs no calculation changes | `ArchitectureRulesTest.calculationsDoNotDependOnMarketDataProviders`, `ProvidersTest` |
| 7 A missing price never makes a valuation zero | `MarketDataIntegrationTest.refreshStoresNavAndExplainsUnpricedStock`, `AnalyticsIntegrationTest.unpricedHoldingMakesXirrUnavailableNotZero`, `NetWorthIntegrationTest` |
| 8 A failed price call corrupts nothing | `MarketDataIntegrationTest.providerOutageKeepsLastKnownPrice` |
| 9 Correcting an old transaction recalculates | `LedgerApiIntegrationTest.correctingAnOldTransactionRecalculates`, `SnapshotIntegrationTest.backDatedTradeInvalidatesAndRebuildMovesHistoryEarlier` |
| 10 Family total = sum of members, transfers not double-counted | `LedgerApiIntegrationTest.transferConservesFamilyTotals`, `AnalyticsIntegrationTest.giftToSpouseIsNotAFlowForTheFamilyButIsForEachMember` |
| 11 XIRR from dated cash flows | `XirrCalculatorTest`, `AnalyticsIntegrationTest.xirrAndPerHoldingReturns` |
| 12 Imports and manual entries share one engine | `ArchitectureRulesTest.onlyTheProcessingServiceWritesTheLedger`, `ImportApiIntegrationTest.commitPostsValidRowsThroughTheLedger` |
| 13 No access to other members' restricted records | `LedgerApiIntegrationTest.unauthorizedMemberAccessIsBlocked`, `SecurityIntegrationTest`, `NotificationIntegrationTest`, `DocumentIntegrationTest`, `WatchlistIntegrationTest` |
| 14 Source and freshness of every valuation | `ArchitectureRulesTest.valuationsCarrySourceAndFreshness`, `MarketDataIntegrationTest` |

## Key API endpoints (all under `/api/v1`)

- Auth: `POST auth/register|login|refresh|logout|forgot-password|reset-password|change-password`, `GET/PUT auth/me`
- Family: `family-members`, `family-groups`; admin: `admin/users`, `admin/users/{id}/permissions`
- Accounts & instruments: `accounts`, `instruments`
- Ledger: `transactions` (GET filters/paging, POST with `Idempotency-Key`, PUT = correction, DELETE = reversal), `transactions/{id}/history`, `transactions/export`, `transactions/transfers`, `transactions/corporate-actions/merger|demerger`
- Portfolio: `portfolio/summary`, `portfolio/holdings`, `portfolio/holdings/{id}/lots`, `portfolio/realized`; admin: `admin/holdings/rebuild`, `admin/holdings/reconciliation`
- Market data (manual): `market-data/manual-prices`, `market-data/manual-fx-rates`, `market-data/prices/{instrumentId}`
- Demerger review: `GET corporate-actions/demerger-review`, `POST corporate-actions/demerger-review/preview`, `POST corporate-actions/demerger-review`
- Reports: `GET reports/capital-gains?fy=FY 2025-26` (+ `.csv`), `GET reports/dividends?fy=` (+ `.csv`)
- Watchlists: `GET/POST watchlists`, `PUT/DELETE watchlists/{id}`, `POST watchlists/{id}/refresh`, `POST watchlists/{id}/items`, `PUT/DELETE watchlists/items/{itemId}`, `GET watchlists/items/{itemId}/history`, `POST watchlists/items/{itemId}/alerts`, `PUT/DELETE watchlists/alerts/{alertId}`
- Notifications: `GET notifications?type=`, `POST notifications/{id}/read`, `POST notifications/read-all`, `GET/PUT notifications/settings`, `POST notifications/run-checks` (admin)
- Documents: `GET documents?q=&category=&memberId=&accountId=&instrumentId=&from=&to=`, `GET documents/status`, `POST documents` (multipart `file` + `meta`), `GET/PUT/DELETE documents/{id}`, `GET documents/{id}/download`
- Net worth: `GET net-worth`, `POST net-worth/items`, `PUT/DELETE net-worth/items/{id}`, `POST net-worth/items/{id}/close|reopen`, `GET/POST net-worth/items/{id}/values`, `DELETE net-worth/items/{id}/values/{valueId}`
- SIPs: `GET sips`, `GET/PUT/DELETE sips/{id}`, `POST sips`, `GET sips/{id}/instalments`, `POST sips/{id}/pause|resume|stop|record`
- Analytics: `GET analytics/returns?detail=true` (scope with `memberIds` / `groupId`)
- History: `GET portfolio/history?from=&to=`, `GET portfolio/day-change`; admin: `POST admin/snapshots/rebuild`
- Market data: `GET market-data/providers`; admin: `POST market-data/refresh`, `POST market-data/backfill`, `POST market-data/backfill-all`, `GET market-data/runs`, `GET market-data/coverage`
- Imports: `POST imports` (multipart `file` + JSON `settings`), `GET imports`, `GET imports/{id}`, `GET imports/{id}/records?status=`, `PUT imports/{id}/settings`, `POST imports/{id}/revalidate|decisions|commit|cancel|reverse`, `POST imports/{id}/mappings`, `GET imports/{id}/reconciliation`, `GET/DELETE imports/mappings`, `GET imports/templates/{transactions|holdings}`
- Audit: `audit-logs`

Scope any portfolio endpoint with `memberIds=1&memberIds=2` (custom set), `groupId=` (saved group), or nothing (whole visible family).
