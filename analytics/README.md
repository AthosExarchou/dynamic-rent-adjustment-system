# Dynamic Rent Adjustment System (DRAS) - Analytics & Scraper

This directory contains the Python-based data analytics and web scraping module for the **Dynamic Rent Adjustment System (DRAS)**.

This component is responsible for retrieving real estate market data from external sources and processing it into structured formats that can be imported by the Spring Boot backend.

## Contents
- [Overview](#overview)
- [Requirements](#requirements)
- [Installation & Setup](#installation--setup)
- [Usage Guide](#usage-guide)
- [Project Structure](#project-structure)
- [Data Availability](#data-availability)
- [Integration with Backend](#integration-with-backend)

## Overview

The Analytics module uses Python to run automated web scraping tasks. It collects property listings from configured sources, processes the data, and saves the extracted information. This data is subsequently utilized by the backend API for dynamic rent adjustments and market trend analysis.

## Requirements
To run this module, ensure you have the following installed:
- **Python**: 3.12+
- **pip**: Python package manager
- **venv**: Standard library virtual environment module

## Installation & Setup

1. Navigate to the analytics directory:
   ```bash
   cd analytics
   ```

2. Create a virtual environment:
   ```bash
   python3 -m venv venv
   ```

3. Activate the virtual environment:
   - On Linux/macOS:
     ```bash
     source venv/bin/activate
     ```
   - On Windows:
     ```bash
     venv\Scripts\activate
     ```

4. Install the required dependencies and Playwright browser:
   ```bash
   pip install -r requirements.txt
   playwright install chromium
   ```

## Usage Guide

> **Note for IDE Users:** If your editor terminal opens at the project root (`dynamic-rent-adjustment-system`), use the root-relative commands below so that editor run actions execute correctly. Ensure the virtual environment is activated (`source analytics/venv/bin/activate` or `source venv/bin/activate`).

### 1. Web Scrapers
The scrapers are located in `analytics/scrapers/`. Run the Spitogatos scraping pipeline:

**Fast mode (from project root):**
```bash
python3 analytics/scrapers/spitogatos_scraper.py
```

**Push scraped listings to backend (from project root):**

The backend requires the shared secret configured as `SCRAPER_API_KEY` (see `.env.example`). The scraper reads it from the repo-root `.env` automatically. An exported value takes precedence, and `--api-key` overrides both:
```bash
python3 analytics/scrapers/spitogatos_scraper.py --push-backend
```

To override the key for a single run:
```bash
python3 analytics/scrapers/spitogatos_scraper.py --push-backend \
  --api-key "<shared-secret>"
```

The endpoint defaults to `http://localhost/api/external-import/listings`. Override it when the
backend runs behind the Docker/Nginx stack (port 80) or is reached through the Docker host mapping (8081):
```bash
python3 analytics/scrapers/spitogatos_scraper.py --push-backend \
  --backend-url http://localhost/api/external-import/listings
```

A normal scrape saves the CSV and the price-per-m2 history first, then downloads images for fresh
listings when `--full` is set, then pushes those updated rows. `scraper_state.json` is cleared only
after both scrape phases and that sequence complete without image or push failures. A saved completed
scrape resumes at the finalization stage without opening Playwright.

To feed a remote environment (production or a Vagrant VM), keep running the scraper on your local
workstation - Spitogatos blocks datacenter IPs - and point it at that environment's Nginx entry point:
```bash
# Production
python3 analytics/scrapers/spitogatos_scraper.py --push-backend \
  --backend-url http://dras.abrdns.com/api/external-import/listings

# Vagrant (guest port 80 forwarded to host 8082)
python3 analytics/scrapers/spitogatos_scraper.py --push-backend \
  --backend-url http://localhost:8082/api/external-import/listings
```

Image references follow the backend setting `dras.external-images.enabled`:

- Local and Vagrant backends set it to `true`. A scrape with `--full` stores downloaded files under
  `analytics/data/images/<listing_id>/` and pushes normalized paths such as `data/images/<id>/<file>`
  in the same run. The UI serves those files from the local image handler. A scrape without `--full`
  pushes no image paths and keeps the local placeholder until `--image-only` and a push run.
- For Vagrant, the scraper still runs on the host. `infrastructure/vagrant/Vagrantfile` syncs the host
  `analytics/data/images` directory to `/opt/dras/scraped-images` in the VM. `bootstrap.sh` sets
  `DRAS_SCRAPED_IMAGES_HOST_DIR` for Jenkins, and `docker-compose.yml` mounts that path into the backend
  and nginx containers. Run `vagrant reload --provision` after changing the Vagrantfile or bootstrap script.
- Production sets it to `false`. Every imported or updated listing is stored with an empty image list,
  so scraped URLs and downloaded scraped files are never displayed in production. The original
  `sourceUrl` is kept only as provenance for deduplication.

**Replay chunks saved in `failed_payloads/` without re-scraping:**
```bash
python3 analytics/scrapers/spitogatos_scraper.py --replay-failed \
  --backend-url http://dras.abrdns.com/api/external-import/listings
```

A replay file is deleted when the backend acknowledges the request with a 2xx response. Rows the
backend skipped are final and are not retried. A rejected request or a chunk that never received a 2xx
response keeps the file. Files are never removed by age as a side effect of a push; prune them
explicitly when you no longer want them:

```bash
python3 analytics/scrapers/spitogatos_scraper.py --cleanup-failed
```

**Push the existing CSV without scraping:**
```bash
python3 analytics/scrapers/spitogatos_scraper.py --push-only \
  --backend-url http://localhost:8082/api/external-import/listings
```

`--push-only` reads `analytics/data/spitogatos_athens_listings.csv` and sends it as-is. It does not
scrape and does not write to `analytics/data/`.

Every push sends the day each listing was scraped, and the backend counts its cleanup grace period
(30 days by default) from that day. The CSV keeps listings from earlier scrapes, so a push can import
listings that are already past the grace period. The next nightly cleanup deletes them. Payload files
saved before the scrape date was sent use the date in their file name when replayed.

**Download missing images for saved listings without scraping:**
```bash
python3 analytics/scrapers/spitogatos_scraper.py --image-only
```

`--image-only` reads `analytics/data/spitogatos_athens_listings.csv`, downloads images for rows with
saved image URLs and fewer than five local image files, then writes `image_paths_local` back to the CSV.
It does not scrape or update history. Add `--push-backend` to import the updated image paths in the same
run, or run `--push-only` afterwards:
```bash
python3 analytics/scrapers/spitogatos_scraper.py --image-only --push-backend \
  --backend-url http://localhost:8082/api/external-import/listings
```

*(Or from inside `analytics/`: `python scrapers/spitogatos_scraper.py`)*

### 2. ARIMA Price Forecasting & Owner Price Suggestion Microservice
The forecasting engine (`analytics/models/arima_micro.py`) performs Auto-ARIMA time series modeling on scraped Spitogatos rental data and computes market benchmarks from scraped datasets:

**Run Auto-ARIMA forecasting and export model predictions JSON (from project root):**
```bash
python3 analytics/models/arima_micro.py
```

**Generate a price suggestion for a property via CLI (from project root):**
```bash
python3 analytics/models/arima_micro.py --suggest --size 75 --type APARTMENT --address "Kypseli, Athens" --floor 3 --year 2010
```

**Run rolling-origin out-of-sample ARIMA backtesting (from project root):**
```bash
python3 analytics/models/arima_micro.py --backtest
```

*(Or from inside `analytics/`: `python models/arima_micro.py`)*

The script outputs:
- `outputs/price_predictions.json`: Model metrics consumed by the Spring Boot backend (`/api/listings/price-suggestion`)
- `outputs/micro_forecast_athens.png`: Forecast plot with 95% confidence intervals

### 3. Macroeconomic SARIMA Forecasting & Bank of Greece Open Data Engine
The macroeconomic forecasting engine (`analytics/models/arima_macro.py`) models the long-term quarterly residential property price index published by the **Bank of Greece** ([Dataset 5: Index of Apartment Prices by Geographical Area](https://opendata.bankofgreece.gr/en/dataset/5)).

It features automated, time-based TTL checking against the Bank of Greece API to keep quarterly price index data dynamically synchronized without redundant downloads:

**Run macroeconomic quarterly SARIMA forecasting (with 14-day TTL auto-check):**
```bash
python3 analytics/models/arima_macro.py
```

**Force re-sync and download the latest release from the Bank of Greece API:**
```bash
python3 analytics/models/arima_macro.py --force-update
```

**Run offline / bypass API check using local cached dataset:**
```bash
python3 analytics/models/arima_macro.py --no-update
```

**Run standalone Bank of Greece updater module:**
```bash
python3 analytics/analysis/bog_updater.py
```

The script outputs:
- `outputs/macro_predictions.json`: Macroeconomic metrics and 8-quarter index projections consumed by the Spring Boot backend (`/api/analytics/macro-forecast`) and displayed on the DRAS Market Intelligence dashboard (`/market-trends`)
- `outputs/macro_forecast_plot.png`: Athens apartment price index forecast plot with 95% prediction intervals
- `outputs/SARIMA_Model_Summary.txt`: Detailed statsmodels SARIMAX mathematical summary
- `data/bog_dataset_metadata.json`: Synchronization metadata tracking last checked date, active quarter, and TTL settings
- `data/bank_of_greece_apartment_index.csv`: Normalized CSV time series ready for analytics

### 4. Running Unit Tests
Execute the analytics and scraper unit test suite:
```bash
python3 -m unittest analytics/tests/test_arima_macro.py analytics/tests/test_image_paths.py
```

## Project Structure

```text
analytics/
├── analysis/           # Data analysis scripts
├── data/               # Raw and processed datasets (Bank of Greece CSV/Excel, Spitogatos CSVs)
├── scrapers/           # Web scraping scripts (Spitogatos active scraper, Rentola legacy)
├── models/             # Time-series forecasting models (arima_micro.py, arima_macro.py)
├── outputs/            # Generated forecasts, plots, and prediction JSON payloads
├── tests/              # Python test suite
├── requirements.txt    # Python dependencies (openpyxl, pmdarima, statsmodels, etc.)
└── scraper.log         # Logs from scraper execution
```

## Data Availability

The datasets collected from listing sites are not included in this repository, because the source
sites may restrict redistribution:

- **Spitogatos:** listings and weekly average prices for central Athens, from May 2026. A full
  snapshot from April 2026 was used for the sample size analysis.
- **Rentola:** pilot data for Athens, October 2025 to March 2026.

The Bank of Greece index is also not included. `arima_macro.py` downloads it when it runs.

The rent forecast (`arima_micro.py`) reads `analytics/data/spitogatos_history_weekly.csv`. Each
weekly scrape (`--mode weekly`) adds one row:

| Column | Content |
| --- | --- |
| `date` | Scrape date (`YYYY-MM-DD`) |
| `city` | `Athens` |
| `price_per_m2` | Average monthly rent in EUR/m2, weighted by listing size |
| `sample_size` | Number of listings used for the average |

The average uses listings of 30-250 m2 with a rent of 2-80 EUR/m2.

ARIMA needs at least 12 weeks of data. With fewer weeks, the script exports the average of the most
recent weeks (up to 8) instead of a forecast. Averages by area and property type also need
`analytics/data/spitogatos_athens_listings.csv`. Without that file, the script estimates the property
types and leaves out the areas.

## Integration with Backend

The collected listings can be imported into the main DRAS system. The backend provides an import API endpoint for ingesting external listings.

> **Note:** The backend enforces a maximum batch size limit of 500 for external listings per import request to maintain system stability and performance. Ensure your payload respects this limitation.

## License
This module is part of the DRAS project and is licensed under the **MIT License**.
