"""
Dynamic Rent Adjustment System (DRAS) - Spitogatos Web Scraping Pipeline
-----------------------------------------------------------------------
This module serves as the primary data acquisition engine for the DRAS
platform, automating the collection of residential rental listings from
Spitogatos (spitogatos.gr) for the Athens city center.

To maintain high data fidelity and improve resilience against anti-bot
systems such as Datadome and Cloudflare, the scraper employs a strict
Two-Phase Architecture:

    * Phase 1 (Discovery): Systematically navigates paginated search results,
      extracts preview-level data, and compiles a deduplicated registry of
      unique listing URLs.
    * Phase 2 (Extraction): Iterates through the discovered URLs, visiting
      each individual detail page to extract deep characteristics, full
      descriptions, inferred rental durations, and high-resolution CDN links.

Data Hygiene & Validation:
Prior to export, the dataset passes through a Centralized Validation Layer.
Listings with missing critical values or those falling outside strictly
defined economic bounds (e.g. €/m2, total size) are flagged and filtered
to prevent market outliers from corrupting downstream ARIMA forecasting models.

Image Pipeline & Lifecycle Management:
While metadata and listing survival ("first_seen", "last_seen") are tracked
unconditionally, executing the script in '--full' mode activates the Image
Pipeline. This downloads up to a defined limit of images per listing locally,
employing retry logic, size thresholding, and an automated 30-day Garbage
Collection (GC) policy for stale properties.

Key Features:
- Stealth browser automation (Playwright)
- Robust numeric parsing for Greek/European formats
- Data validation with rule-based filtering and reporting
- Incremental dataset updates with deduplication
- Image downloading with retry logic and garbage collection
- Backend integration via chunked API requests
- Image download toggle (--full) and history mode (normal vs weekly)
- Xvfb virtual display for headful runs on display-less machines
- Save state and resume capability for long-running scraping sessions

Outputs:
- data/spitogatos_athens_listings.csv
    Latest deduplicated snapshot of listings
- data/spitogatos_history.csv / spitogatos_history_weekly.csv
    Aggregated historical price metrics (€/m2)
- data/images/<listing_id>/
    Optional per-listing image storage with metadata tracking
- data/scraper_state.json
    Interim state file enabling resumption of long-running scrapes
- failed_payloads/
    Failed backend payloads

Usage:
    python spitogatos_scraper.py
        -> Runs headless, scrapes search and detail pages, skips image downloads
           and backend push, and scrapes one search page.

    python spitogatos_scraper.py --full
        -> Enables full mode with image downloading and local storage.

    python spitogatos_scraper.py --mode weekly
        -> Stores aggregated results in the weekly historical dataset.

    python spitogatos_scraper.py --headful --max-pages 3 --display-mode virtual
        -> Runs headful on an Xvfb display and scrapes up to 3 pages.

    python spitogatos_scraper.py --push-backend
        -> Pushes validated listings to the backend using SCRAPER_API_KEY from
           --api-key, the environment, or the repo-root .env.

    python spitogatos_scraper.py --image-only
        -> Downloads missing images for saved CSV rows without scraping.

    python spitogatos_scraper.py --replay-failed
        -> Resends chunks stored in failed_payloads/ without re-scraping.

Dependencies:
    playwright
    beautifulsoup4
    pandas
    requests

Author: Athos Exarchou
Date: 04.04.2026

Disclaimer:
This pipeline is intended for research and educational purposes only. Users are
responsible for complying with Spitogatos's Terms of Service and applicable laws.
"""

# Imported Libraries
from playwright.sync_api import sync_playwright, Page, Browser
from playwright_stealth import Stealth
from bs4 import BeautifulSoup
from pathlib import Path
from urllib.parse import urlparse, unquote, urljoin
from typing import List, Dict, Any, Optional
try:
    from .image_paths import to_app_image_paths
except ImportError:
    from image_paths import to_app_image_paths
from dataclasses import dataclass
from logging.handlers import RotatingFileHandler
import textwrap
import logging
import pandas as pd
import requests
import time
import random
import re
import os
import shutil
import json
import hashlib
import argparse
import datetime as dt
import ast
import platform

# Sleep Tracker
_original_sleep = time.sleep
_total_sleep_time = 0.0

def _tracked_sleep(secs):
    global _total_sleep_time
    if secs > 0:
        try:
            _total_sleep_time += float(secs)
        except (TypeError, ValueError):
            pass
    _original_sleep(secs)

time.sleep = _tracked_sleep

logger = logging.getLogger("dras.scraper")

__version__ = "2.0.0"

# CONFIGURATION
PPM2_MIN = 2
PPM2_MAX = 80
BASE_DIR = Path(__file__).resolve().parent.parent
REPO_ROOT = BASE_DIR.parent
ENV_FILE = REPO_ROOT / ".env"
DATA_DIR = BASE_DIR / "data"
DATA_DIR.mkdir(exist_ok=True)
LATEST_CSV = DATA_DIR / "spitogatos_athens_listings.csv"
HISTORY_AGG_CSV = DATA_DIR / "spitogatos_history.csv"
IMAGES_DIR = DATA_DIR / "images"  # Images stored per-listing in subfolders
FAILED_DIR = BASE_DIR / "failed_payloads"
FAILED_DIR.mkdir(exist_ok=True)
DEBUG_DIR = DATA_DIR / "debug"

VALID_EXTS = {".jpg", ".jpeg", ".webp", ".png"}

SPITOGATOS_IMAGE_SIZE = "1600x1200"

# Logic Params
WAIT_SECONDS = 15
MAX_IMAGES = 5  # max number of images downloaded per listing
GRACE_DAYS = 30  # Garbage Collection
IMAGE_ONLY_USER_AGENT = (
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)

# Backend Integration
CHUNK_SIZE = 100
MAX_RETRIES = 3
RETRY_DELAY = 2

# Centralized Validation Rules
VALIDATION_RULES = {
    "price": {"min": 100, "max": 20000},
    "size": {"min": 20, "max": 500},
    "price_per_m2": {"min": PPM2_MIN, "max": PPM2_MAX},
    "floor": {"min": -3, "max": 100},
    "yearBuilt": {"min": 1800, "max": dt.datetime.now().year + 5},
    "bedrooms": {"min": 0, "max": 10},
    "bathrooms": {"min": 0, "max": 5},
}


# Config Object
@dataclass
class ScraperConfig:
    full: bool
    mode: str
    max_pages: int
    display_mode: str

    push_backend: bool
    backend_url: str
    api_key: str
    replay_failed: bool
    push_only: bool
    image_only: bool
    cleanup_failed: bool

    headless: bool
    debug: bool


# Logging Setup

def setup_logging(debug: bool = False):
    level = logging.DEBUG if debug else logging.INFO
    formatter = logging.Formatter(
        "%(asctime)s.%(msecs)03d | %(levelname)-8s | %(name)s | %(message)s",
        datefmt="%Y-%m-%d %H:%M:%S"
    )

    console_handler = logging.StreamHandler()
    console_handler.setFormatter(formatter)

    file_handler = RotatingFileHandler(
        BASE_DIR / "scraper.log",
        maxBytes=5_000_000,
        backupCount=3,
        encoding="utf-8"
    )
    file_handler.setFormatter(formatter)

    logging.basicConfig(
        level=level,
        handlers=[console_handler, file_handler]
    )

    logging.getLogger("urllib3").setLevel(logging.WARNING)
    logging.getLogger("playwright").setLevel(logging.WARNING)


# Utilities

def load_env_file(path: Path = ENV_FILE) -> None:
    """Load KEY=VALUE lines from the repo-root .env without overriding exports.

    Values already present in os.environ win. Explicit --api-key still wins over
    both the environment and this file.
    """
    if not path.is_file():
        return

    try:
        lines = path.read_text(encoding="utf-8").splitlines()
    except OSError:
        return

    for raw_line in lines:
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue

        if line.startswith("export "):
            line = line[len("export "):].strip()

        if "=" not in line:
            continue

        key, value = line.split("=", 1)
        key = key.strip()
        value = value.strip()

        if not key or key in os.environ:
            continue

        if len(value) >= 2 and value[0] == value[-1] and value[0] in {"'", '"'}:
            value = value[1:-1]
        else:
            value = value.split(" #", 1)[0].rstrip()

        os.environ[key] = value


def safe_int(x, default=None):
    try:
        return int(float(x))
    except (TypeError, ValueError):
        return default


def safe_float(x, default=None):
    try:
        return float(x)
    except (TypeError, ValueError):
        return default


def round_int(x, default=None):
    """Rounds a value to the nearest integer for backend DTO fields."""
    value = safe_float(x, default=None)
    if value is None or pd.isna(value):
        return default
    return int(round(value))


def recompute_price_per_m2(records) -> None:
    """Recalculates price_per_m2 when a detail page changed the size."""
    for data in records:
        price = safe_float(data.get("price"))
        size = safe_float(data.get("Μέγεθος"))
        if price is not None and size is not None and size > 0:
            data["price_per_m2"] = round(price / size, 2)


def ensure_list(x):
    if isinstance(x, list):
        return x
    if isinstance(x, str):
        try:
            parsed = ast.literal_eval(x)
            return parsed if isinstance(parsed, list) else []
        except Exception:
            return []
    return []


# Helper functions

def parse_money_to_float(text: str) -> float | None:
    """
    Parses Greek/European money strings.
    Examples:
    - "1.200,50" -> 1200.5
    - "1.200"    -> 1200.0
    - "850"      -> 850.0
    - "10,5"     -> 10.5
    """
    if not text:
        return None

    # Removes everything except digits, dots, commas, and minus
    s = re.sub(r"[^\d.,\-]", "", str(text))

    if not s:
        return None

    # Case 1: Both separators exist (e.g. 1.200,50) -> dot is thousand
    if "." in s and "," in s:
        s = s.replace(".", "").replace(",", ".")

    # Case 2: Only comma exists (e.g. 850,50) -> comma is decimal
    elif "," in s:
        s = s.replace(",", ".")

    # Case 3: Only dot exists (e.g. 1.200)
    # In Greek listings, 1.200 is 1200 (thousands), not 1.2 (decimal).
    elif "." in s:
        if re.match(r"^\d{1,3}(\.\d{3})+$", s):
            s = s.replace(".", "")  # strips the dot

    try:
        return float(s)
    except ValueError:
        return None


def parse_floor(floor_str) -> int | None:
    """
    Converts Greek floor strings into normalized ordinal integers.

    Mapping:
    - Υπόγειο / Ημιυπόγειο -> -1
    - Ισόγειο -> 0
    - Ημιώροφος -> 1
    - Numeric floors remain numeric
    """
    if pd.isna(floor_str):
        return None

    s = str(floor_str).strip().lower()

    if not s:
        return None

    # Normalize separators/spaces
    s = re.sub(r"\s+", "", s)

    # Semi-basement / basement
    basement_patterns = [
        "ημ/υπ",
        "ημιυπ",
        "ημιυπογ",
        "υπογ",
        "υπόγ"
    ]

    if any(p in s for p in basement_patterns):
        return -1

    # Ground floor
    ground_patterns = [
        "ισ.",
        "ισογ",
        "ισόγ",
        "ισόγειο"
    ]

    if s in ground_patterns or any(p in s for p in ground_patterns):
        return 0

    # Mezzanine / half-floor
    mezzanine_patterns = [
        "ημ",
        "ημ.",
        "ημι",
        "ημιόρ",
        "ημιορ"
    ]

    if s in mezzanine_patterns or any(p in s for p in mezzanine_patterns):
        return 1

    # Numeric floors
    match = re.search(r"-?\d+", s)

    if match:
        return int(match.group())

    return None


def parse_year_built(year_str) -> int | None:
    """
    Extracts a 4-digit construction year from a string.
    Dynamically allows up to 5 years in the future for off-plan properties.
    """
    if pd.isna(year_str) or not str(year_str).strip():
        return None

    # Search for exactly 4 consecutive digits
    match = re.search(r"(\d{4})", str(year_str))
    if match:
        year = int(match.group(1))

        current_year = dt.datetime.now().year
        if 1800 <= year <= (current_year + 5):
            return year

    return None


def name_for_path(s: str) -> str:
    """String to use as filename/folder."""
    if not isinstance(s, str):
        s = str(s)
    return re.sub(r"[^\w\-. ]", "_", s)[:50].strip()


def is_spitogatos_image_host(url: str) -> bool:
    """Checks if an image URL belongs to spitogatos.gr or a subdomain."""
    try:
        host = (urlparse(url).hostname or "").lower().rstrip(".")
    except Exception:
        return False
    return host == "spitogatos.gr" or host.endswith(".spitogatos.gr")


def listing_id_from_url(url) -> str:
    """Gets a safe listing folder name from a URL."""
    path = urlparse(str(url)).path.rstrip("/")
    if not path:
        return ""
    return name_for_path(path.rsplit("/", 1)[-1])


def filename_from_url(url: str) -> str | None:
    """
    Creates a hashed filename for any URL, using an extension from VALID_EXTS
    (jpg, jpeg, webp, png). Returns a short safe filename.
    """
    if not url:
        return None

    # Does not unquote beyond path
    url_clean = url.split("?")[0]
    parsed = urlparse(url_clean)

    # Decodes path for extension detection
    path = unquote(parsed.path or "")
    ext = os.path.splitext(path)[1].lower()

    if ext not in VALID_EXTS:
        ext = ".jpg"

    digest = hashlib.sha1(url.encode("utf-8")).hexdigest()[:20]
    return f"{digest}{ext}"


def is_valid_image_url(url: str) -> bool:
    """
    Accept only real listing images based on decoded URL path.
    Rejects svg/gif/etc.
    """
    if not url or not isinstance(url, str):
        return False

    try:
        parsed = urlparse(url.split("?")[0])
        decoded_path = unquote(parsed.path).lower()
        # Ensures it's a spitogatos image and has a valid extension
        return is_spitogatos_image_host(url) and decoded_path.endswith(tuple(VALID_EXTS))
    except Exception:
        return False


def download_image(img_url: str, folder: Path, user_agent: str, referer_url: str) -> str | None:
    """
    Downloads image to `folder` with retry logic.
    Returns local path or None.
    """
    try:
        if not is_valid_image_url(img_url):
            return None

        folder.mkdir(parents=True, exist_ok=True)
        fname = filename_from_url(img_url)
        if not fname:
            return None

        local_path = folder / fname
        # Writes to a temporary file first so a failed download leaves no partial image
        tmp_path = folder / f"{fname}.part"

        if local_path.exists():
            return str(local_path)

        headers = {
            "User-Agent": user_agent,
            "Accept": "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
            "Referer": referer_url  # bypasses hotlink protection on images
        }

        try:
            for attempt in range(3):
                tmp_path.unlink(missing_ok=True)
                try:
                    # Uses requests with headers to look like a browser
                    with requests.get(
                        img_url, headers=headers, timeout=15, stream=True
                    ) as resp:
                        if resp.status_code == 200:
                            with open(tmp_path, "wb") as fh:
                                for chunk in resp.iter_content(chunk_size=8192):
                                    if chunk:
                                        fh.write(chunk)

                            # File must be > small threshold (skips tiny placeholders)
                            if tmp_path.stat().st_size < 2048:
                                tmp_path.unlink(missing_ok=True)
                                logger.debug(
                                    "Image skipped (below size threshold) | url=%s", img_url
                                )
                                return None

                            tmp_path.replace(local_path)
                            return str(local_path)

                        # If image isn't found (404) or no permission (403), doesn't retry
                        if resp.status_code in [403, 404]:
                            return None

                        logger.warning(
                            "Image non-200 response | status=%s | url=%s | attempt=%d",
                            resp.status_code, img_url, attempt + 1
                        )

                except requests.RequestException as e:
                    if attempt == 2:
                        logger.warning("Image download failed | url=%s | error=%s", img_url, e)
                        return None

                if attempt < 2:
                    time.sleep(random.uniform(2, 6))

            return None
        finally:
            tmp_path.unlink(missing_ok=True)

    except Exception as e:
        logger.exception("Image download critical error | url=%s", img_url)
        return None


def parse_property_page(html_content: str) -> Dict[str, Any]:
    """
    Parses the HTML of a Spitogatos property detail page.
    Extracts the full description, infers the RentalDuration Enum for the Java backend,
    and extracts upscaled high-resolution images.
    """
    soup = BeautifulSoup(html_content, "html.parser")
    detail_data: Dict[str, Any] = {}

    try:
        # Extracts Full Description
        desc_container = soup.select_one(
            ".property__description, .property-description, .description-text, "
            "section.description, .property__description-text, p.description")

        if desc_container:
            more_span = desc_container.select_one(".property__description__more, .read-more")
            if more_span:
                more_span.decompose()

            detail_data["description"] = desc_container.get_text("\n", strip=True)
        else:
            detail_data["description"] = ""

        # Infers Rental Duration
        desc_lower = detail_data["description"].lower()

        short_term_keywords = ["βραχυχρόνια", "short term", "short-term",
                               "airbnb", "ημερήσια", "με τη μέρα"]
        fixed_term_keywords = ["σεζόν", "season", "ακαδημαϊκό", "φοιτητική σεζόν",
                               "ορισμένου χρόνου", "μήνες μόνο"]

        if any(keyword in desc_lower for keyword in short_term_keywords):
            detail_data["rental_duration"] = "SHORT_TERM"
        elif any(keyword in desc_lower for keyword in fixed_term_keywords):
            detail_data["rental_duration"] = "FIXED_TERM"
        else:
            detail_data["rental_duration"] = "LONG_TERM"

        # Extracts Deep Characteristics
        characteristics = {}
        for dl in soup.select("dl.property__details, dl.details, .property__features"):

            dts = dl.find_all("dt")
            dds = dl.find_all("dd")
            if dts and dds and len(dts) == len(dds):
                for dt_el, dd_el in zip(dts, dds):
                    key = dt_el.get_text(strip=True).lower()
                    val = dd_el.get_text(strip=True)
                    characteristics[key] = val
            elif dts or dds:
                logger.warning("Mismatch in <dl> row counts: %d dts vs %d dds", len(dts), len(dds))
                for row in dl.select("div, li"):
                    text = row.get_text(separator=":", strip=True)
                    if ":" in text:
                        parts = text.split(":", 1)
                        key = parts[0].strip().lower()
                        characteristics[key] = parts[1].strip()

        # Extracts quick-info metrics from property info icons
        info_items = soup.select("ul.property__info li")

        for item in info_items:
            item_id = item.get("id", "").lower()
            text = item.get_text(" ", strip=True).lower()

            if "floor" in item_id:
                floor = parse_floor(text)
                if floor is not None:
                    detail_data.setdefault("floor", floor)
                continue

            number_match = re.search(r"\d+", text)
            if not number_match:
                continue

            value = int(number_match.group())

            if "rooms" in item_id or "bedroom" in item_id:
                detail_data.setdefault("bedrooms", value)

            elif "bath" in item_id:
                detail_data.setdefault("bathrooms", value)

        bedroom_keywords = ("υπνοδωμάτ", "υ/δ", "υδ", "δωμάτ", "bedroom", "bedrooms")
        bathroom_keywords = ("μπάν", "λουτρ", "wc", "bathroom", "bathrooms")

        for key, val in characteristics.items():
            key_norm = str(key).lower().strip()
            val_norm = str(val).lower().strip()

            if "κατασκευ" in key_norm:
                year_built = parse_year_built(val_norm)
                if year_built is not None:
                    detail_data.setdefault("yearBuilt", year_built)

            elif "όροφ" in key_norm or "οροφ" in key_norm:
                floor = parse_floor(val_norm)
                if floor is not None:
                    detail_data.setdefault("floor", floor)

            elif "εμβαδ" in key_norm:
                size_match = re.search(r"(\d+(?:[.,]\d+)?)", val_norm)
                if size_match:
                    detail_data.setdefault("Μέγεθος", float(size_match.group(1).replace(",", ".")))

            elif any(k in key_norm for k in bedroom_keywords):
                room_match = re.search(r"\d+", val_norm)
                if room_match:
                    detail_data.setdefault("bedrooms", int(room_match.group()))

            elif any(k in key_norm for k in bathroom_keywords):
                bath_match = re.search(r"\d+", val_norm)
                if bath_match:
                    detail_data.setdefault("bathrooms", int(bath_match.group()))

        # Extracts Full-Size Images & Upscales them
        imgs: List[str] = []

        for img in soup.find_all("img"):
            # Lazy-loaded galleries put the real URL in data-original/data-src
            # and a static thumbnail placeholder in src.
            src = (img.get("data-original")
                   or img.get("data-src")
                   or img.get("src"))
            if not src:
                continue

            src = src.strip()
            if src.startswith("//"):
                src = "https:" + src

            if not is_spitogatos_image_host(src) or "/main/phpthumb/static/" in src:
                continue

            # Cleans URL of query parameters to check extension
            src_clean = src.split("?")[0].lower()
            if src_clean.endswith(tuple(VALID_EXTS)):
                # Forces Spitogatos CDN to deliver a supported high-res size
                high_res = re.sub(
                    r'_\d+x\d+\.',
                    f'_{SPITOGATOS_IMAGE_SIZE}.',
                    src
                )
                imgs.append(high_res)

        # Deduplicates while preserving order
        detail_data["images"] = list(dict.fromkeys(imgs))

    except Exception as e:
        logger.exception("Failed to parse Spitogatos detail page")

    return detail_data


def handle_cookies(page: Page, timeout: int = 3) -> bool:
    """
    Returns:
        True  -> cookies accepted or banner absent
        False -> page unstable, blocked, or state uncertain
    """
    logger.debug("Cookies: checking for banner")

    try:
        body_text = page.inner_text("body")
        child_count = page.evaluate("document.body.querySelectorAll('*').length")
        if not body_text.strip() and child_count < 5:
            logger.warning("Cookies: body appears empty or incomplete")
            return False
    except Exception:
        logger.exception("Cookies: page sanity check failed")
        return False

    # Try known cookie buttons
    cookie_selector = "button:has-text('ΣΥΜΦΩΝΩ'), button:has-text('Συμφωνώ')"
    try:
        cookie_btn = page.wait_for_selector(cookie_selector, state="visible", timeout=timeout * 1000)
        if cookie_btn:
            cookie_btn.evaluate("el => el.click()")
            logger.debug("Cookies: banner accepted via text selector")
            time.sleep(1)
            return True
    except Exception:
        pass

    # Try common CMP IDs
    known_ids = [
        "didomi-notice-agree-button",
        "onetrust-accept-btn-handler",
        "qc-cmp2-agree-button",
    ]

    for btn_id in known_ids:
        try:
            btn = page.query_selector(f"#{btn_id}")
            if btn:
                btn.evaluate("el => el.click()")
                logger.debug("Cookies: banner accepted | button_id=%s", btn_id)
                time.sleep(1)
                return True
        except Exception:
            pass

    # No banner found - verify page readiness
    try:
        ready_state = page.evaluate("document.readyState")
        if ready_state != "complete":
            logger.warning("Cookies: DOM not fully loaded | readyState=%s", ready_state)
            return False

        time.sleep(1.5)

        # Check once more after delay (use locator, not query_selector,
        # because cookie_selector contains :has-text() which is Playwright-only)
        delayed_loc = page.locator(cookie_selector)
        if delayed_loc.count():
            logger.debug("Cookies: banner appeared after delay")
            delayed_loc.first.evaluate("el => el.click()")
            time.sleep(1)
        else:
            logger.debug("Cookies: no banner detected, proceeding")

        return True

    except Exception:
        logger.exception("Cookies: could not verify page state")
        return False


def load_meta(meta_path: Path) -> dict:
    if meta_path.exists():
        try:
            with open(meta_path, "r", encoding="utf-8") as f:
                return json.load(f)
        except Exception:
            return {}
    return {}


def save_meta(meta_path: Path, data: dict):
    try:
        with open(meta_path, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False, indent=2)
    except Exception as e:
        logger.exception("Meta save error | path=%s", meta_path)


# Validation Gateway
def validate_df_with_report(df: pd.DataFrame) -> pd.DataFrame:
    """
    Applies centralized validation rules and prints a hygiene report.
    Ensures data quality before backend push.
    """
    df = df.copy()

    # Numeric normalization. Missing required columns become NaN so validation
    # rejects them instead of raising.
    for column in ("price", "Μέγεθος", "price_per_m2"):
        if column not in df.columns:
            df[column] = pd.Series(float("nan"), index=df.index, dtype="float64")
        df[column] = pd.to_numeric(df[column], errors="coerce")

    # Keeps non-integer values out of the Int64 cast and flags them below
    non_integer_invalid = pd.Series(False, index=df.index)
    for column in ("floor", "yearBuilt", "bedrooms", "bathrooms"):
        if column not in df.columns:
            df[column] = pd.Series(pd.NA, index=df.index, dtype="Int64")
            continue

        numeric = pd.to_numeric(df[column], errors="coerce")
        non_integer = numeric.notna() & (numeric % 1 != 0)
        non_integer_invalid |= non_integer
        df[column] = numeric.mask(non_integer).astype("Int64")

    # Image normalization
    if "images" in df.columns:
        df["images"] = df["images"].apply(ensure_list)
    else:
        df["images"] = pd.Series([[] for _ in range(len(df))], index=df.index)

    year_invalid = (
            df["yearBuilt"].notna() &
            ((df["yearBuilt"] < VALIDATION_RULES["yearBuilt"]["min"]) |
             (df["yearBuilt"] > VALIDATION_RULES["yearBuilt"]["max"]))
    )

    # Validation rules
    reasons = {
        "price_invalid": df["price"].isna() |
                         (df["price"] < VALIDATION_RULES["price"]["min"]) |
                         (df["price"] > VALIDATION_RULES["price"]["max"]),

        "size_invalid": df["Μέγεθος"].isna() |
                        (df["Μέγεθος"] < VALIDATION_RULES["size"]["min"]) |
                        (df["Μέγεθος"] > VALIDATION_RULES["size"]["max"]),

        "ppm2_invalid": df["price_per_m2"].notna() &
                        ((df["price_per_m2"] < VALIDATION_RULES["price_per_m2"]["min"]) |
                         (df["price_per_m2"] > VALIDATION_RULES["price_per_m2"]["max"])),

        "floor_invalid": df["floor"].notna() &
                         ((df["floor"] < VALIDATION_RULES["floor"]["min"]) |
                          (df["floor"] > VALIDATION_RULES["floor"]["max"])),

        "year_invalid": year_invalid,

        "non_integer_invalid": non_integer_invalid,

        "bedrooms_invalid": df["bedrooms"].notna() &
                            ((df["bedrooms"] < VALIDATION_RULES["bedrooms"]["min"]) |
                             (df["bedrooms"] > VALIDATION_RULES["bedrooms"]["max"])),

        "bathrooms_invalid": df["bathrooms"].notna() &
                             ((df["bathrooms"] < VALIDATION_RULES["bathrooms"]["min"]) |
                              (df["bathrooms"] > VALIDATION_RULES["bathrooms"]["max"]))

    }

    # Logging
    logger.info("Validation report:")
    for k, v in reasons.items():
        logger.info("  %-20s %d listings flagged", k, int(v.sum()))

    valid_mask = ~pd.concat(reasons.values(), axis=1).any(axis=1)
    clean_df = df[valid_mask].copy()

    logger.info("Validation complete | valid=%d / total=%d", len(clean_df), len(df))
    return clean_df


# Stealth & Network

def is_blocked(page: Page) -> bool:
    """
    Checks if the current page is an anti-bot challenge or block page.
    """
    try:
        title = page.title().lower()
        if any(x in title for x in [
            "access denied", "security", "just a moment", "pardon our interruption"
        ]):
            return True

        # Checks raw page source for Datadome specific text
        page_source = page.content().lower()
        source_block_phrases = [
            "pardon our interruption",
            "super-human speed",
            "request blocked",
            "generated by cloudfront"
        ]

        if any(phrase in page_source for phrase in source_block_phrases):
            return True

    except Exception as e:
        logger.warning("Error checking block status | error=%s", e)
        # If the page can't be read safely, assume it's blocked to trigger a rotation
        return True

    return False


def safe_get(page: Page, url: str, retries: int = 3) -> bool:
    for attempt in range(retries):
        try:
            page.goto(url, wait_until="domcontentloaded", timeout=30000)
        except Exception as e:
            logger.warning("Navigation error | attempt=%d/%d | url=%s | error=%s",
                           attempt + 1, retries, url, e)
            if attempt < retries - 1:
                time.sleep(random.uniform(2, 5))
            continue

        time.sleep(random.uniform(2, 5))

        if not is_blocked(page):
            return True

        logger.warning("Block detected | attempt=%d/%d | url=%s",
                       attempt + 1, retries, url)

        time.sleep(random.uniform(10, 20))

    return False


def get_stealth_ua(browser: Browser) -> str:
    """Reads navigator.userAgent and replaces 'HeadlessChrome' with 'Chrome'.

    The replacement has no effect in headful mode, where the token is absent.
    """
    temp_context = browser.new_context()
    try:
        temp_page = temp_context.new_page()
        ua = temp_page.evaluate("navigator.userAgent")
        return ua.replace("HeadlessChrome", "Chrome")
    finally:
        temp_context.close()


def rotate_session(pw, launch_args: list, headless: bool = True) -> tuple:
    """Launches a completely fresh browser process for session rotation.

    The caller is responsible for closing the old browser *before* calling
    this function. Returns a tuple of (browser, context, page, user_agent).
    """
    logger.info("Rotating session (full browser restart)...")

    time.sleep(random.uniform(5, 10))

    new_browser = pw.chromium.launch(headless=headless, args=launch_args)
    new_context = None
    try:
        stealth_ua = get_stealth_ua(new_browser)
        new_context = new_browser.new_context(
            viewport={"width": 1920, "height": 1080},
            user_agent=stealth_ua
        )
        stealth = Stealth()
        stealth.apply_stealth_sync(new_context)
        new_page = new_context.new_page()
        new_agent = new_page.evaluate("navigator.userAgent")
        return new_browser, new_context, new_page, new_agent
    except Exception:
        logger.exception("Failed to set up rotated session, cleaning up")
        if new_context:
            new_context.close()
        new_browser.close()
        raise


def close_and_rotate(browser, context, pw, launch_args, headless):
    """Closes the current browser and launches a fresh session.

    Returns a tuple of (browser, context, page, user_agent).
    """
    try:
        context.close()
        browser.close()
    except Exception:
        logger.warning("Error closing browser during rotation, continuing")
    return rotate_session(pw, launch_args, headless)


# Display & Stealth Configurations
def setup_display(config: ScraperConfig):
    """
    Attempts to set up a virtual X display via pyvirtualdisplay.
    Returns the display object if successful, otherwise None.

    When running headless (config.headless=True), no display environment is
    needed - Playwright renders entirely off-screen - so this function returns
    None immediately regardless of display_mode.

    When running headful (config.headless=False), the virtual display is
    provisioned according to display_mode so the browser window has a valid
    X server to render into (required on display-less CI / server environments).
    """
    if config.headless:
        logger.info("Headless mode - skipping display setup")
        return None

    needs_virtual = False

    if config.display_mode == "virtual":
        needs_virtual = True
    elif config.display_mode == "auto":
        if platform.system() == "Linux" and "DISPLAY" not in os.environ:
            needs_virtual = True

    if needs_virtual:
        try:
            from pyvirtualdisplay import Display

            display = Display(visible=False, size=(1920, 1080))
            display.start()

            if not display.is_alive():
                raise RuntimeError("Xvfb started but is not alive.")

            logger.info("Virtual display started | mode=%s", config.display_mode)
            return display

        except ImportError:
            raise RuntimeError(
                "pyvirtualdisplay not installed. Install with: pip install pyvirtualdisplay"
            )
        except Exception as e:
            raise RuntimeError(f"Failed to start virtual display: {e}")

    logger.info("Running with native display | mode=%s", config.display_mode)
    return None


def cleanup_failed_payloads(directory: Path, max_age_days: int = 7, max_files: int = 50):
    """
    Cleans up the FAILED_DIR by removing files older than max_age_days,
    and then keeping only the most recent 'max_files' to prevent directory bloat.
    """
    if not directory.exists():
        return

    now = time.time()
    cutoff = now - (max_age_days * 86400)

    # Deletes files older than max_age_days
    for file in directory.glob("failed_chunk_*.json"):
        try:
            if file.stat().st_mtime < cutoff:
                file.unlink()
        except Exception as e:
            logger.exception("Failed to delete old payload | file=%s", file.name)

    # Keeps only the newest 'max_files'
    files = sorted(
        directory.glob("failed_chunk_*.json"),
        key=lambda f: f.stat().st_mtime,
        reverse=True
    )

    if len(files) > max_files:
        for file in files[max_files:]:
            try:
                file.unlink()
            except Exception as e:
                logger.exception("Failed to delete excess payload | file=%s", file.name)


# Backend data export

DEFAULT_BACKEND_URL = "http://localhost/api/external-import/listings"


def resolve_backend_url(api_url: Optional[str] = None) -> str:
    """Resolve the backend URL from an explicit flag, env, or built-in default."""
    return api_url or os.getenv("BACKEND_IMPORT_URL", DEFAULT_BACKEND_URL)


def clean_str(value: Any, max_len: int, default: Optional[str] = "") -> Optional[str]:
    """
    Converts pandas values into trimmed strings without leaking pandas artifacts.

    NaN/NaT/None become ``default`` instead of the strings "nan" or "None".
    """
    if value is None or pd.isna(value):
        return default

    text = str(value).strip()
    if not text or text.lower() in {"nan", "none", "null", "<na>"}:
        return default

    return text[:max_len]


def iso_date(value: Any) -> Optional[str]:
    """Returns a YYYY-MM-DD value unchanged, or None for anything else.
    """
    parsed = pd.to_datetime(value, format="%Y-%m-%d", errors="coerce")
    return None if pd.isna(parsed) else parsed.strftime("%Y-%m-%d")


def failed_chunk_date(path: Path) -> Optional[str]:
    """Reads the save date from a failed_chunk_<YYYYMMDD>_... file name."""
    match = re.match(r"failed_chunk_(\d{4})(\d{2})(\d{2})_", path.name)
    return iso_date("-".join(match.groups())) if match else None


def save_failed_chunk(chunk: List[Dict[str, Any]], offset: int) -> Path:
    """Persists a rejected chunk so it can be replayed later."""
    timestamp = dt.datetime.now().strftime("%Y%m%d_%H%M%S")
    fname = FAILED_DIR / f"failed_chunk_{timestamp}_offset{offset}.json"

    with open(fname, "w", encoding="utf-8") as f:
        json.dump(chunk, f, ensure_ascii=False, indent=2)

    return fname


def send_chunks_to_backend(
        payload: List[Dict[str, Any]],
        api_url: str,
        api_key: str,
        save_failed: bool = True
) -> tuple[int, int]:
    """
    Sends DTO dictionaries to the backend in chunks.

    Returns
    -------
    tuple[int, int]
        ``(imported_count, failed_count)`` where ``imported_count`` is based on
        the backend's JSON summary when available. A 2xx response counts as
        acknowledged, even when the backend skipped some rows.

    Client errors (4xx) and redirects (3xx) are not retried because they will
    never succeed unchanged; server errors (5xx) and network failures are retried.
    Redirects are surfaced instead of being followed so an auth redirect cannot
    masquerade as a successful import.
    """
    headers = {
        "Content-Type": "application/json",
        "Accept": "application/json",
    }
    if api_key:
        headers["X-Scraper-Key"] = api_key
    else:
        logger.warning(
            "Backend upload: SCRAPER_API_KEY is not set; the backend will reject the request"
        )

    imported_count = 0
    failed_count = 0
    connection_hint_shown = False

    for offset in range(0, len(payload), CHUNK_SIZE):
        chunk = payload[offset:offset + CHUNK_SIZE]

        for attempt in range(1, MAX_RETRIES + 1):
            try:
                response = requests.post(
                    api_url,
                    json=chunk,
                    headers=headers,
                    timeout=15,
                    allow_redirects=False
                )
            except requests.ConnectionError as exc:
                logger.error(
                    "Chunk connection error | url=%s | offset=%d | attempt=%d | %s",
                    api_url, offset, attempt, exc
                )
                if not connection_hint_shown:
                    connection_hint_shown = True
                    logger.error(
                        "Hint: no backend is listening at that URL. Check that the backend is running "
                        "and that the port matches your deployment. This Docker stack exposes the API "
                        "through nginx on port 80 (http://localhost/api/external-import/listings) and "
                        "maps the backend container to port 8081; port 8080 is only valid when the "
                        "backend runs directly on the host."
                    )
            except requests.RequestException:
                logger.exception("Chunk request error | offset=%d | attempt=%d", offset, attempt)
            else:
                if 200 <= response.status_code < 300:
                    chunk_imported = len(chunk)

                    try:
                        body = response.json()
                        chunk_imported = int(body.get("imported", len(chunk)))
                        chunk_imported = max(0, min(chunk_imported, len(chunk)))
                        skipped = max(0, len(chunk) - chunk_imported)
                    except (ValueError, TypeError, AttributeError):
                        skipped = 0

                    imported_count += chunk_imported

                    # A 2xx response acknowledges the chunk. Skipped rows are
                    # not retried.
                    if chunk_imported < len(chunk):
                        logger.warning(
                            "Chunk acknowledged with skipped rows | offset=%d | imported=%d | skipped=%d",
                            offset, chunk_imported, skipped
                        )
                    else:
                        logger.info(
                            "Chunk sent | offset=%d | imported=%d", offset, chunk_imported
                        )
                    break

                if 300 <= response.status_code < 500:
                    logger.error(
                        "Chunk rejected (not retried) | status=%d | offset=%d | body=%s",
                        response.status_code, offset, response.text[:500]
                    )
                    failed_count += len(chunk)

                    if save_failed:
                        fname = save_failed_chunk(chunk, offset)
                        logger.error("Chunk saved for replay | path=%s", fname)
                    break

                logger.warning(
                    "Chunk failed | status=%d | offset=%d | body=%s",
                    response.status_code, offset, response.text[:300]
                )

            if attempt < MAX_RETRIES:
                sleep_time = RETRY_DELAY * attempt
                logger.info(
                    "Retrying chunk | delay=%ds | attempt=%d/%d",
                    sleep_time, attempt, MAX_RETRIES
                )
                time.sleep(sleep_time)
            else:
                failed_count += len(chunk)

                if save_failed:
                    fname = save_failed_chunk(chunk, offset)
                    logger.error(
                        "Chunk permanently failed | offset=%d | size=%d | saved_to=%s",
                        offset, len(chunk), fname
                    )

    return imported_count, failed_count


def push_to_backend(df: pd.DataFrame, api_url: Optional[str] = None, api_key: Optional[str] = None):
    """
    Transforms the scraped DataFrame and pushes it to the Spring Boot REST API.
    """
    resolved_url = resolve_backend_url(api_url)
    resolved_key = api_key if api_key is not None else os.getenv("SCRAPER_API_KEY", "")

    logger.info("Backend upload: preparing payload | url=%s", resolved_url)

    payload = []
    skipped_rows = 0

    for _, row in df.iterrows():
        price = round_int(row.get("price"))
        size_m2 = round_int(row.get("Μέγεθος"))

        # Enforces the same bounds used by validation and the backend DTO
        if price is None or size_m2 is None:
            skipped_rows += 1
            continue

        if not (VALIDATION_RULES["price"]["min"] <= price <= VALIDATION_RULES["price"]["max"]):
            skipped_rows += 1
            continue

        if not (VALIDATION_RULES["size"]["min"] <= size_m2 <= VALIDATION_RULES["size"]["max"]):
            skipped_rows += 1
            continue

        source_url = clean_str(row.get("url"), 500, default=None)
        if not source_url:
            skipped_rows += 1
            continue

        price_per_m2 = round_int(row.get("price_per_m2"))

        images = to_app_image_paths(row.get("image_paths_local"), BASE_DIR)

        dto = {
            "sourceUrl": source_url,
            "dateScraped": iso_date(row.get("date_scraped")),
            "title": clean_str(row.get("title"), 150, default="Ακίνητο"),
            "subtitle": clean_str(row.get("subtitle"), 250, default=None),
            "description": clean_str(row.get("description"), 5000, default=""),

            "price": price,
            "pricePerM2": price_per_m2,
            "sizeM2": size_m2,

            "floor": round_int(row.get("floor")),
            "yearBuilt": round_int(row.get("yearBuilt")),
            "bedrooms": round_int(row.get("bedrooms")),
            "bathrooms": round_int(row.get("bathrooms")),

            "address": clean_str(row.get("address"), 255, default="Αθήνα"),
            "propertyType": clean_str(row.get("Τύπος_ακινήτου"), 100, default="Ακίνητο"),
            "rentalDuration": clean_str(row.get("rental_duration"), 50, default="LONG_TERM"),

            "images": images,
        }

        payload.append(dto)

    if skipped_rows:
        logger.info("Backend upload: skipped %d rows outside export bounds", skipped_rows)

    if not payload:
        logger.warning("Backend upload: no valid listings to send")
        return

    logger.info(
        "Backend upload: sending %d listings in chunks of %d",
        len(payload), CHUNK_SIZE
    )

    imported, failed = send_chunks_to_backend(payload, resolved_url, resolved_key)

    logger.info("Backend upload complete | imported=%d | failed=%d", imported, failed)

    return imported, failed


def push_saved_listings(api_url: Optional[str] = None, api_key: Optional[str] = None):
    """
    Pushes the existing latest CSV snapshot to the backend without scraping.

    Useful when the scrape already happened but the push failed, or when a new
    environment has to be filled from data that is already on disk. Nothing in
    ``data/`` is written or modified.
    """
    resolved_url = resolve_backend_url(api_url)

    if not LATEST_CSV.exists():
        logger.error("Push-only: %s does not exist", LATEST_CSV)
        return

    try:
        df = pd.read_csv(LATEST_CSV)
    except Exception:
        logger.exception("Push-only: could not read %s", LATEST_CSV)
        return

    logger.info(
        "Push-only: pushing %d row(s) from %s to %s",
        len(df), LATEST_CSV, resolved_url
    )

    push_to_backend(df, api_url=resolved_url, api_key=api_key)


def run_image_pipeline(
    df: pd.DataFrame,
    today_str: str,
    user_agent: str,
    download_df: Optional[pd.DataFrame] = None,
    active_urls: Optional[set] = None,
    manage_metadata: bool = True,
) -> pd.DataFrame:
    """Syncs metadata, downloads images, runs GC, and saves the CSV."""
    if "image_paths_local" not in df.columns:
        df["image_paths_local"] = pd.Series([None] * len(df), index=df.index, dtype=object)
    else:
        df["image_paths_local"] = df["image_paths_local"].astype(object)

    IMAGES_DIR.mkdir(parents=True, exist_ok=True)
    current_ids = set()

    if manage_metadata:
        logger.info("Initializing metadata synchronization for image records")
        # active_urls limits last_seen and GC to the current scrape. Image-only
        # runs skip this block so saved folders keep their old timestamps.
        if active_urls is not None:
            metadata_urls = active_urls
        elif "url" in df.columns:
            metadata_urls = df["url"]
        else:
            metadata_urls = []

        for url in metadata_urls:
            if pd.isna(url):
                continue

            lid = listing_id_from_url(url)
            if not lid:
                continue
            current_ids.add(lid)
            meta_path = IMAGES_DIR / lid / "meta.json"
            meta_path.parent.mkdir(parents=True, exist_ok=True)
            meta = load_meta(meta_path)

            if not meta:
                meta = {
                    "url": url,
                    "first_seen": today_str
                }

            meta["last_seen"] = today_str
            save_meta(meta_path, meta)
    else:
        logger.info("Image metadata sync and garbage collection skipped")

    if download_df is not None:
        logger.info(
            "Image download pipeline starting | candidate_listings=%d | total_listings=%d | max_per_listing=%d",
            len(download_df), len(df), MAX_IMAGES
        )

        for idx, row in download_df.iterrows():
            url = row.get("url")
            if pd.isna(url):
                continue

            listing_id = listing_id_from_url(url)
            if not listing_id:
                continue
            listing_folder = IMAGES_DIR / listing_id

            existing_files = [
                p for p in listing_folder.glob("*")
                if p.is_file() and p.name != "meta.json" and not p.name.endswith(".part")
            ]
            downloaded_paths = [str(p) for p in existing_files]
            current_count = len(existing_files)

            if current_count < MAX_IMAGES:
                logger.debug("Checking images | listing_id=%s | existing=%d/%d",
                             listing_id, current_count, MAX_IMAGES)

                for img_url in ensure_list(row.get("images", [])):
                    if current_count >= MAX_IMAGES:
                        break
                    fname = filename_from_url(img_url)
                    if not fname or (listing_folder / fname).exists():
                        continue

                    # Small delay between individual images
                    time.sleep(random.uniform(0.5, 1.5))

                    local = download_image(
                        img_url,
                        listing_folder,
                        user_agent,
                        str(url)
                    )
                    if local:
                        downloaded_paths.append(local)  # path string
                        current_count += 1

                # Delay between listings that may have done image work.
                # Listings already at MAX_IMAGES make no requests.
                time.sleep(random.uniform(1, 2))

            # Joins all local paths into a pipe-separated string
            df.at[idx, "image_paths_local"] = "|".join(downloaded_paths) if downloaded_paths else None
    else:
        logger.info("Image download pipeline skipped")

    # Garbage Collection Pipeline
    if manage_metadata:
        today = dt.datetime.today()
        logger.info("Running image garbage collection")

        for folder in IMAGES_DIR.iterdir():
            if folder.is_dir() and folder.name not in current_ids:
                meta_path = folder / "meta.json"
                meta = load_meta(meta_path)

                if "last_seen" in meta:
                    try:
                        last_seen_date = dt.datetime.strptime(meta["last_seen"], "%Y-%m-%d")
                        days_missing = (today - last_seen_date).days

                        if days_missing >= GRACE_DAYS:
                            shutil.rmtree(folder)
                            logger.info(
                                "Garbage collection: deleted stale listing | folder=%s | days_missing=%d",
                                folder.name, days_missing
                            )

                    except Exception:
                        logger.exception("Garbage collection error | folder=%s", folder.name)

    # Persists image paths written during the image pipeline.
    # Uses utf-8-sig for Excel to correctly read Greek characters.
    df.to_csv(LATEST_CSV, index=False, encoding='utf-8-sig')
    logger.info("Saved listings after image pipeline | count=%d | path=%s", len(df), LATEST_CSV)
    return df


def run_image_only(config: ScraperConfig) -> None:
    """Downloads missing images for the saved CSV without scraping."""
    if not LATEST_CSV.exists():
        logger.error("Image-only: %s does not exist", LATEST_CSV)
        return

    try:
        df = pd.read_csv(LATEST_CSV)
    except Exception:
        logger.exception("Image-only: could not read %s", LATEST_CSV)
        return

    if "images" not in df.columns:
        logger.warning("Image-only: CSV has no images column; no image URLs to download")
        image_df = df.iloc[0:0]
    elif "url" in df.columns:
        has_image_urls = df["images"].apply(lambda value: bool(ensure_list(value)))
        image_df = df[has_image_urls & df["url"].notna()]
    else:
        image_df = df.iloc[0:0]

    logger.info("Image-only: scanning %d row(s) from %s", len(image_df), LATEST_CSV)

    run_image_pipeline(
        df,
        dt.datetime.today().strftime("%Y-%m-%d"),
        IMAGE_ONLY_USER_AGENT,
        download_df=image_df,
        manage_metadata=False,
    )

    if config.push_backend:
        push_to_backend(df, api_url=config.backend_url, api_key=config.api_key)
    else:
        logger.info(
            "Image-only: image paths saved to CSV. "
            "Run --push-only or add --push-backend to import them."
        )


def replay_failed_payloads(api_url: Optional[str] = None, api_key: Optional[str] = None):
    """
    Replays JSON chunks previously saved in ``failed_payloads/``.

    Files are deleted only after the backend acknowledges the chunk with no
    failed chunk. Rows skipped in an acknowledged response are not retried.
    """
    resolved_url = resolve_backend_url(api_url)
    resolved_key = api_key if api_key is not None else os.getenv("SCRAPER_API_KEY", "")

    files = sorted(FAILED_DIR.glob("failed_chunk_*.json"))
    if not files:
        logger.info("Replay: no failed payloads found in %s", FAILED_DIR)
        return

    logger.info("Replay: sending %d failed payload file(s) to %s", len(files), resolved_url)

    removed = 0

    for fpath in files:
        try:
            with open(fpath, "r", encoding="utf-8") as f:
                chunk = json.load(f)
        except (OSError, json.JSONDecodeError):
            logger.exception("Replay: could not read %s", fpath.name)
            continue

        if not isinstance(chunk, list) or not chunk:
            logger.warning("Replay: skipping malformed payload %s", fpath.name)
            continue

        # Files saved before dateScraped was sent use the date in their name
        saved_on = failed_chunk_date(fpath)
        if saved_on:
            for dto in chunk:
                if isinstance(dto, dict) and not dto.get("dateScraped"):
                    dto["dateScraped"] = saved_on

        imported, failed = send_chunks_to_backend(
            chunk, resolved_url, resolved_key, save_failed=False
        )

        if failed == 0:
            skipped = max(0, len(chunk) - imported)
            fpath.unlink(missing_ok=True)
            removed += 1
            logger.info(
                "Replay: %s acknowledged | imported=%d | skipped=%d | removed",
                fpath.name, imported, skipped
            )
        else:
            logger.error(
                "Replay: %s kept for another attempt | imported=%d | failed=%d | total=%d",
                fpath.name, imported, failed, len(chunk)
            )

    logger.info(
        "Replay complete | files_removed=%d | files_kept=%d",
        removed, len(files) - removed
    )


# Scraper state and finalization helpers

def load_scraper_state(state_file: Path) -> dict:
    """Loads scraper state. A corrupt file is treated as an empty state."""
    if not state_file.exists():
        return {}

    try:
        with open(state_file, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception as e:
        logger.warning("Failed to load state file: %s", e)
        return {}


def save_scraper_state(state_file: Path, state: dict) -> None:
    """Saves scraper state to a temporary file and replaces the old one."""
    try:
        temp_file = state_file.with_suffix(".tmp")
        with open(temp_file, "w", encoding="utf-8") as f:
            json.dump(state, f, ensure_ascii=False)
        temp_file.replace(state_file)
    except Exception as e:
        logger.warning("Failed to save state: %s", e)


def clear_scraper_state(state_file: Path) -> None:
    """Clears scraper state after a clean completion."""
    if not state_file.exists():
        return

    try:
        state_file.unlink()
        logger.info("Cleared state file after successful run.")
    except Exception as e:
        logger.warning("Could not clear state file: %s", e)


def scrape_state_is_complete(state: dict) -> bool:
    """Checks if saved state contains a finished scrape."""
    data = state.get("all_property_data") or []
    if not state.get("phase_1_complete") or not data:
        return False

    # New state files always carry phase_2_complete. An explicit False means
    # detail scraping did not finish.
    if "phase_2_complete" in state:
        return bool(state.get("phase_2_complete"))

    # Older state files fall back to last_detail_index
    return state.get("last_detail_index", -1) >= len(data) - 1


def _is_missing_image_value(value) -> bool:
    """Checks if a saved image_paths_local value has a real path."""
    if value is None:
        return True
    try:
        if pd.isna(value):
            return True
    except (TypeError, ValueError):
        pass
    return str(value).strip().lower() in {"", "nan", "none"}


def prepare_listing_frames(df_new: pd.DataFrame):
    """Validates, orders, and merges scraped rows with the saved CSV."""
    df_validated = validate_df_with_report(df_new)

    if df_validated.empty:
        return None, None

    ideal_cols_order = [
        'date_scraped', 'url', 'title', 'price', 'address', 'Μέγεθος', 'price_per_m2',
        'floor', 'yearBuilt', 'bedrooms', 'bathrooms',
        'Τύπος_ακινήτου', 'Διάρκεια_ενοικίασης',
        'subtitle', 'description', 'images', 'rental_duration'
    ]

    ordered_cols = [col for col in ideal_cols_order if col in df_validated.columns]
    other_cols = [col for col in df_validated.columns if col not in ordered_cols]
    df_validated = df_validated[ordered_cols + other_cols]

    df_old = pd.read_csv(LATEST_CSV) if LATEST_CSV.exists() else pd.DataFrame()

    old_paths = {}
    if not df_old.empty and {"url", "image_paths_local"}.issubset(df_old.columns):
        old_rows = df_old.dropna(subset=["url"]).drop_duplicates(subset=["url"], keep="last")
        for url, value in zip(old_rows["url"], old_rows["image_paths_local"]):
            if not _is_missing_image_value(value):
                old_paths[str(url)] = value

    if not df_old.empty:
        df = (pd.concat([df_old, df_validated])
              .drop_duplicates(subset=["url"], keep="last").reset_index(drop=True))
    else:
        df = df_validated.reset_index(drop=True)

    # A re-scraped row does not carry image_paths_local. Keep the saved paths
    # until the image pipeline has a chance to replace them.
    if old_paths and "url" in df.columns:
        if "image_paths_local" not in df.columns:
            df["image_paths_local"] = pd.Series([None] * len(df), index=df.index, dtype=object)

        def keep_saved_paths(value, url):
            if _is_missing_image_value(value):
                return old_paths.get(str(url), value)
            return value

        df["image_paths_local"] = [
            keep_saved_paths(value, url)
            for value, url in zip(df["image_paths_local"], df["url"])
        ]
        df["image_paths_local"] = df["image_paths_local"].astype(object)

    return df_validated, df


def finalize_outputs(
    config: ScraperConfig,
    df: pd.DataFrame,
    df_validated: pd.DataFrame,
    user_agent: str,
    state_file: Path,
) -> None:
    """Writes CSV/history, downloads images, pushes fresh rows, and clears state."""
    today_str = dt.datetime.today().strftime("%Y-%m-%d")

    # Writes the snapshot before the image pipeline so CSV and history are
    # available even if image work is interrupted.
    df.to_csv(LATEST_CSV, index=False, encoding='utf-8-sig')
    logger.info("Saved listings before image pipeline | count=%d | path=%s", len(df), LATEST_CSV)

    if config.mode == "weekly":
        hist_path = DATA_DIR / "spitogatos_history_weekly.csv"
    else:
        hist_path = HISTORY_AGG_CSV

    hist_path.parent.mkdir(exist_ok=True)

    avg_price = None
    clean_sample_size = 0
    if "price_per_m2" in df.columns and "Μέγεθος" in df.columns:
        df_calc = df_validated.copy()
        df_calc["price_per_m2"] = pd.to_numeric(df_calc["price_per_m2"], errors="coerce")
        df_calc["area_numeric"] = pd.to_numeric(df_calc["Μέγεθος"], errors="coerce")

        df_calc = df_calc.dropna(subset=["price_per_m2", "area_numeric"])
        df_calc = df_calc[
            (df_calc["area_numeric"] >= 30) &
            (df_calc["area_numeric"] <= 250) &
            (df_calc["price_per_m2"] >= PPM2_MIN) &
            (df_calc["price_per_m2"] <= PPM2_MAX)
        ]

        clean_sample_size = len(df_calc)

        if clean_sample_size > 0:
            weighted_sum = (df_calc["price_per_m2"] * df_calc["area_numeric"]).sum()
            total_area = df_calc["area_numeric"].sum()

            if total_area > 0:
                avg_price = weighted_sum / total_area

    record = {
        "date": today_str,
        "city": "Athens",
        "price_per_m2": round(avg_price, 2) if avg_price is not None else None,
        "sample_size": clean_sample_size
    }

    if hist_path.exists():
        hist_df = pd.read_csv(hist_path)
        updated_hist = pd.concat([hist_df, pd.DataFrame([record])], ignore_index=True)
        updated_hist = updated_hist.drop_duplicates(subset=["date", "city"], keep="last")
        updated_hist.to_csv(hist_path, index=False)
    else:
        pd.DataFrame([record]).to_csv(hist_path, index=False)

    logger.info("Updated history | path=%s | date=%s | price_per_m2=%s | sample_size=%d",
                hist_path, record["date"],
                f"{record['price_per_m2']:.2f}" if record["price_per_m2"] is not None else "N/A",
                record["sample_size"])

    fresh_urls = set(df_validated["url"].dropna())
    download_df = df[df["url"].isin(fresh_urls)] if config.full else None

    image_error = None
    try:
        run_image_pipeline(
            df,
            today_str,
            user_agent,
            download_df=download_df,
            active_urls=fresh_urls,
        )
    except Exception as exc:
        image_error = exc
        logger.exception("Image pipeline failed; continuing with backend push")

    # Pushes the merged rows so image paths from the image pipeline are included
    fresh_df = df[df["url"].isin(fresh_urls)]
    push_failed = 0

    if config.push_backend:
        try:
            result = push_to_backend(
                fresh_df,
                api_url=config.backend_url,
                api_key=config.api_key
            )
            if result is None:
                # Nothing was accepted. Keep the state for another finalize attempt
                push_failed = len(fresh_df)
            else:
                push_failed = result[1]
        except Exception:
            push_failed = len(fresh_df)
            logger.exception("Backend push failed")
    else:
        logger.info("Backend upload skipped (--push-backend not set)")

    if image_error is None and push_failed == 0:
        clear_scraper_state(state_file)
    else:
        logger.warning(
            "State file kept | image_pipeline_failed=%s | push_failed=%d",
            bool(image_error), push_failed
        )


def finalize_scrape_from_state(config: ScraperConfig, state: dict, state_file: Path) -> None:
    """Finalizes a scrape whose browser work is already in state."""
    if not scrape_state_is_complete(state):
        logger.error("Refusing to finalize incomplete scrape state")
        return

    all_property_data = state.get("all_property_data") or []
    if not all_property_data:
        logger.error("Completed scrape state contains no listings")
        return

    df_validated, df = prepare_listing_frames(pd.DataFrame(all_property_data))
    if df_validated is None:
        logger.critical("No listings passed validation. Exiting...")
        return

    finalize_outputs(config, df, df_validated, IMAGE_ONLY_USER_AGENT, state_file)


# Main Scraper Pipeline

def run_scraper(config: ScraperConfig):
    """
    Executes the full web scraping pipeline for Spitogatos Athens listings.

    The function applies human-like delays and uses a Playwright browser
    for page navigation and content extraction. It navigates paginated
    search result pages, collects property URLs, retrieves detailed listing
    information (including attributes and images), and stores the results in
    structured CSV outputs (latest snapshot, historical records, and derived
    metrics).

    Parameters
    ----------
    config : ScraperConfig
        Configuration object controlling scraper behavior:

        max_pages : int
            Maximum number of result pages to scrape.

        full : bool
            If True, enables image downloading and local storage.
            If False, skips image downloading.

        mode : str
            Selects the history CSV that receives the daily aggregate:

            "normal" (default)
                Writes an aggregated price-per-m2 record to spitogatos_history.csv.

            "weekly"
                Writes an aggregated price-per-m2 record to spitogatos_history_weekly.csv.

        display_mode : str
            Controls display environment handling in headful mode only:

            "auto"
                Starts a virtual display when running headful on Linux without DISPLAY.

            "virtual"
                Forces use of a virtual display (Xvfb).

            "native"
                Uses the system's native display.

        headless : bool
            If True (default), renders off-screen and ignores display_mode.

    Returns
    -------
    None
        Writes processed listings and an aggregated metric to disk.
        Writes images only when full is True. Optionally pushes cleaned data
        to the backend service.
    """
    # Extracts params
    max_pages = config.max_pages

    # Loads state before the browser. A finished scrape only needs finalization
    state_file = DATA_DIR / "scraper_state.json"
    state = load_scraper_state(state_file)
    all_property_data = state.get("all_property_data", [])
    phase_1_complete = state.get("phase_1_complete", False)
    last_detail_index = state.get("last_detail_index", -1)

    if scrape_state_is_complete(state):
        logger.info("Scrape state already complete; skipping browser setup")
        finalize_scrape_from_state(config, state, state_file)
        return

    # Initializes Display
    display = None
    try:
        display = setup_display(config)
    except RuntimeError as e:
        logger.critical("Display setup failed, aborting | error=%s", e)
        return

    # Playwright browser launch args (stealth)
    launch_args = [
        "--no-sandbox",
        "--disable-dev-shm-usage",
        "--disable-background-timer-throttling",
        "--disable-backgrounding-occluded-windows",
        "--disable-blink-features=AutomationControlled",
        "--disable-notifications",
        "--window-size=1920,1080",
    ]

    pw = None
    browser = None
    context = None
    try:
        pw = sync_playwright().start()
        browser = pw.chromium.launch(headless=config.headless, args=launch_args)

        stealth_ua = get_stealth_ua(browser)
        context = browser.new_context(
            viewport={"width": 1920, "height": 1080},
            user_agent=stealth_ua
        )
        stealth = Stealth()
        stealth.apply_stealth_sync(context)
        page = context.new_page()
        dynamic_user_agent = page.evaluate("navigator.userAgent")
        logger.info("Playwright browser initialized")
    except Exception:
        logger.exception("Browser initialization failed")
        if context:
            context.close()
        if browser:
            browser.close()
        if pw:
            pw.stop()
        if display:
            display.stop()
        return

    finalization_started = False
    browser_broken = False

    # Rotates the browser and marks it broken if rotation fails
    def rotate_browser():
        nonlocal browser, context, page, dynamic_user_agent, browser_broken
        try:
            browser, context, page, dynamic_user_agent = close_and_rotate(
                browser, context, pw, launch_args, config.headless
            )
            return browser, context, page, dynamic_user_agent
        except Exception:
            logger.exception("Browser rotation failed; stopping browser work")
            browser_broken = True
            browser = context = page = None
            dynamic_user_agent = None
            raise

    try:
        # Loops through result pages for Spitogatos Athens
        base_search_url = "https://www.spitogatos.gr/enoikiaseis-katoikies/athina-kentro/selida_{}"

        if state_file.exists():
            logger.info(
                "Resuming from saved state. Phase 1 complete: %s",
                state.get("phase_1_complete", False)
            )

        start_page = state.get("last_page", 0) + 1
        all_property_urls = {d["url"] for d in all_property_data if "url" in d}

        cookies_accepted = False
        fresh_session = True
        phase_1_end_of_results = False
        phase_1_failed = False

        # STEP 1: Parse Search Pages
        if phase_1_complete:
            logger.info(
                "Phase 1 skipped (already complete in saved state) | unique_listings=%d",
                len(all_property_data)
            )
            start_page = max_pages + 1  # Skip loop
        else:
            logger.info("Phase 1: scraping search pages | max_pages=%d", max_pages)

        for page_num in range(start_page, max_pages + 1):
            url = base_search_url.format(page_num)
            logger.info("Scraping search page | page=%d/%d | url=%s", page_num, max_pages, url)

            try:
                if not safe_get(page, url):
                    logger.warning(
                        "Hard block on search page | page=%d | rotating session", page_num)
                    browser, context, page, dynamic_user_agent = rotate_browser()

                    cookies_accepted = False
                    fresh_session = True
                    if not safe_get(page, url, retries=1):
                        logger.error("Block persists after session rotation. Aborting Phase 1.")
                        phase_1_failed = True
                        break

                # Handles cookie pop-up
                if not cookies_accepted:
                    accepted = handle_cookies(
                        page,
                        timeout=8 if fresh_session else 3
                    )

                    cookies_accepted = accepted
                    fresh_session = False

                selector_timed_out = False
                page_html = ""
                try:
                    page.wait_for_selector("article.ordered-element", timeout=WAIT_SECONDS * 1000)
                except Exception:
                    selector_timed_out = True
                    logger.warning("Timeout waiting for listings | page=%d | url=%s", page_num, url)
                    try:
                        page_html = page.content() or ""
                    except Exception:
                        page_html = ""
                    if config.debug:
                        DEBUG_DIR.mkdir(exist_ok=True)
                        page.screenshot(
                            path=str(DEBUG_DIR / f"debug_page_{page_num}.png"),
                            full_page=True
                        )
                        with open(
                                DEBUG_DIR / f"debug_page_{page_num}.html",
                                "w",
                                encoding="utf-8"
                        ) as f:
                            f.write(page_html)

                    # Empty result pages also time out here. If earlier pages
                    # found listings, check the HTML instead of failing the run.
                    if all_property_data and page_html.strip() and not is_blocked(page):
                        logger.info(
                            "Selector timeout on loaded page; checking articles | page=%d",
                            page_num
                        )
                    else:
                        phase_1_failed = True
                        break

                if not selector_timed_out:
                    # Scrolls down slowly to trigger lazy loading
                    scroll_height = random.uniform(0.4, 0.8)
                    page.evaluate(
                        f"window.scrollTo(0, document.body.scrollHeight * {scroll_height})"
                    )
                    time.sleep(random.uniform(2, 6))
                    page.evaluate("window.scrollTo(0, document.body.scrollHeight)")
                    time.sleep(random.uniform(2, 6))

                soup = BeautifulSoup(page_html if selector_timed_out else page.content(), "html.parser")
                articles = soup.find_all("article", class_="ordered-element")

                if not articles:
                    if all_property_data:
                        logger.info(
                            "End of search results | page=%d | unique_listings=%d",
                            page_num, len(all_property_data)
                        )
                        phase_1_end_of_results = True
                    else:
                        logger.warning("No listings found on first page | page=%d | url=%s", page_num, url)
                        phase_1_failed = True
                    break

                low_article_count = len(articles) < 5
                if low_article_count:
                    logger.warning(
                        "Treating low article count (%d) on page %d as end of results",
                        len(articles), page_num
                    )
                    phase_1_end_of_results = True

                for article in articles:
                    try:
                        # Extracts URL
                        link_tag = article.select_one("a.tile__link")
                        listing_url = urljoin("https://www.spitogatos.gr",
                                              link_tag["href"]) if link_tag and "href" in link_tag.attrs else None
                        if not listing_url or listing_url in all_property_urls:
                            continue
                        all_property_urls.add(listing_url)

                        title_tag = article.select_one("h3.tile__title")
                        title = title_tag.get_text(strip=True) if title_tag else None

                        size_m2, prop_type = None, None
                        if title:
                            parts = title.split(",")
                            prop_type = parts[0].strip() if len(parts) > 0 else "Ακίνητο"
                            size_match = re.search(r"(\d+(?:[.,]\d+)?)\s*τ\.μ\.", title or "")
                            if size_match:
                                size_m2 = float(size_match.group(1).replace(",", "."))

                        # Location
                        loc_tag = article.select_one("h3.tile__location")
                        location = loc_tag.get_text(strip=True) if loc_tag else ""

                        # Description Preview
                        desc_tag = article.select_one("p.tile__description")
                        description_preview = desc_tag.get_text(strip=True) if desc_tag else None

                        # Price
                        price_tag = article.select_one(".price__text")
                        price_val = parse_money_to_float(price_tag.get_text()) if price_tag else None

                        # Calculate PPM2. Validation will reject out-of-range values
                        ppm2 = round(price_val / size_m2, 2) if price_val and size_m2 else None

                        # Attributes
                        attributes = {}
                        for li in article.select("ul.tile__info li"):
                            key = li.get("title")
                            val = li.get_text(strip=True)
                            if key and val:
                                attributes[key] = val

                        all_property_data.append({
                            "url": listing_url,
                            "title": title,
                            "subtitle": location,
                            "address": location,
                            "price": price_val,
                            "Μέγεθος": size_m2,
                            "price_per_m2": ppm2,
                            "Τύπος_ακινήτου": prop_type,
                            "floor": parse_floor(attributes.get("Όροφος")),
                            "yearBuilt": parse_year_built(
                                attributes.get("Έτος κατασκευής") or attributes.get("Έτος Κατασκευής")),
                            "bedrooms": safe_int(attributes.get("Υπνοδωμάτια")),
                            "bathrooms": safe_int(attributes.get("Μπάνια")),
                            "rental_duration": "LONG_TERM",
                            "date_scraped": dt.datetime.today().strftime("%Y-%m-%d"),
                            "description": description_preview,
                            "images": []
                        })
                    except Exception:
                        logger.warning("Failed to parse article on page %d", page_num, exc_info=True)

                if low_article_count:
                    break

                if page_num % 20 == 0:
                    logger.info("Deep sleep for IP cooldown | page=%d | duration=5-10 min", page_num)
                    time.sleep(random.uniform(300, 600))  # 5 to 10 minutes
                    browser, context, page, dynamic_user_agent = rotate_browser()
                    cookies_accepted = False
                    fresh_session = True
                elif page_num % 5 == 0:
                    logger.info("Long break between pages | page=%d | duration=30-50s", page_num)
                    time.sleep(random.uniform(30, 50))

                # Save state after each page
                state["last_page"] = page_num
                state["all_property_data"] = all_property_data
                if page_num % 10 == 0:
                    save_scraper_state(state_file, state)

            except Exception:
                logger.exception("Error scraping search page | page=%d | url=%s", page_num, url)
                phase_1_failed = True
                break
        else:
            # this block runs only if the loop completed without break
            if not phase_1_complete:
                state["phase_1_complete"] = True
                logger.info("Phase 1 complete | unique_listings=%d", len(all_property_data))
        if not phase_1_complete and phase_1_end_of_results and not phase_1_failed:
            state["phase_1_complete"] = True
            state["last_page"] = max_pages
            logger.info(
                "Phase 1 complete at end of results | page=%d | unique_listings=%d",
                page_num, len(all_property_data)
            )

        # Always persist state after Phase 1, whether it completed or broke
        state["all_property_data"] = all_property_data
        save_scraper_state(state_file, state)

        # STEP 2: Enrich with Detail Pages. Skips this step if the browser is broken
        if all_property_data and not browser_broken:
            logger.info("Phase 2: detail scraping | total=%d", len(all_property_data))

            resume_index = last_detail_index + 1
            details_processed = 0
            details_complete = True

            # Records an unfinished Phase 2 before detail work starts. An
            # interrupted run resumes with the browser instead of finalizing.
            state["phase_2_complete"] = False
            save_scraper_state(state_file, state)

            for i, data in enumerate(all_property_data):
                if i < resume_index:
                    continue

                if details_processed > 0 and details_processed % 100 == 0:
                    logger.info("Deep sleep for IP cooldown | listing=%d | duration=5-10 min", i)
                    time.sleep(random.uniform(300, 600))  # 5 to 10 minutes
                    browser, context, page, dynamic_user_agent = rotate_browser()

                    cookies_accepted = False
                    fresh_session = True

                url = data["url"]

                if not safe_get(page, url, retries=2):
                    logger.warning("Block on detail page | listing=%d/%d | url=%s | rotating session",
                                   i + 1, len(all_property_data), url)
                    browser, context, page, dynamic_user_agent = rotate_browser()

                    cookies_accepted = False
                    fresh_session = True

                    if not safe_get(page, url, retries=1):
                        logger.error("Persistent block after rotation | aborting Phase 2 | url=%s", url)
                        details_complete = False
                        break

                logger.info("Scraping detail page | listing=%d/%d | url=%s",
                            i + 1, len(all_property_data), url)

                # Handles cookie pop-up
                if not cookies_accepted:
                    accepted = handle_cookies(
                        page,
                        timeout=8 if fresh_session else 3
                    )

                    cookies_accepted = accepted
                    fresh_session = False

                try:
                    more_btn = page.query_selector(".property__description__more, .read-more")
                    if more_btn:
                        # Explicitly scroll into view
                        more_btn.scroll_into_view_if_needed()
                        page.wait_for_timeout(300)
                        more_btn.evaluate("el => el.click()")
                        page.wait_for_timeout(500)
                except Exception:
                    pass

                # Parses the page
                detail_html = page.content()
                details = parse_property_page(detail_html)

                # Only overwrite Phase 1 values when Phase 2 found something; preserve valid 0 values
                for key, value in details.items():
                    if value is not None and value != "" and value != []:
                        data[key] = value

                # Save state after each detail page
                state["last_detail_index"] = i
                state["all_property_data"] = all_property_data
                if details_processed % 10 == 0:
                    save_scraper_state(state_file, state)

                details_processed += 1

            recompute_price_per_m2(all_property_data)

            # Always persist state after Phase 2, whether it completed or broke
            state["all_property_data"] = all_property_data
            state["phase_2_complete"] = details_complete
            save_scraper_state(state_file, state)

        if not all_property_data:
            logger.critical("No data extracted. Exiting.")
            return

        if not (state.get("phase_1_complete") and state.get("phase_2_complete")):
            logger.warning(
                "Scrape incomplete; state kept | phase_1_complete=%s | phase_2_complete=%s",
                bool(state.get("phase_1_complete")),
                bool(state.get("phase_2_complete")),
            )
            return

        df_new = pd.DataFrame(all_property_data)
        df_validated, df = prepare_listing_frames(df_new)

        if df_validated is None:
            logger.critical("No listings passed validation. Exiting...")
            return

        finalization_started = True
        finalize_outputs(config, df, df_validated, dynamic_user_agent, state_file)

    finally:
        # Cleanup
        import sys
        exc_type, _, _ = sys.exc_info()

        # Finalization either leaves state for a retry or clears it after a clean
        # run. Do not recreate it here.
        if not finalization_started and exc_type is not None:
            logger.warning(
                "Saving scraper state after interruption | reason=%s",
                exc_type.__name__
            )
            state["all_property_data"] = all_property_data
            save_scraper_state(state_file, state)

        logger.info("Shutting down browser")
        if exc_type is KeyboardInterrupt:
            logger.warning("KeyboardInterrupt detected. Skipping graceful Playwright shutdown to prevent deadlocks.")
        else:
            if context:
                try:
                    context.close()
                except Exception:
                    logger.exception("Error while closing browser context")
            if browser:
                try:
                    browser.close()
                except Exception:
                    logger.exception("Error while closing browser")
            if pw:
                try:
                    pw.stop()
                except Exception:
                    logger.exception("Error while stopping playwright")

        if display:
            try:
                logger.info("Stopping virtual display")
                display.stop()
            except Exception:
                logger.exception("Error while stopping virtual display")


# CLI & ENTRY POINT

# CLI Builder
def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="dras-scraper",
        description="DRAS - Dynamic Rent Adjustment System "
                    "(Spitogatos Athens Data Collection Pipeline)",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog=textwrap.dedent(
            """
            Examples:
                1. python spitogatos_scraper.py --mode normal --max-pages 3 --push-backend
                2. python spitogatos_scraper.py --full --headful --display-mode virtual
                3. python spitogatos_scraper.py --max-pages 5 --push-backend --headful
                4. python spitogatos_scraper.py --replay-failed
                5. python spitogatos_scraper.py --image-only --push-backend

            Notes:
                - The scraper runs in headless mode by default
                - Use '--headful' to launch a visible browser for debugging
                - '--display-mode' requires '--headful' to be active
                - '--full' enables image downloading during a scrape
                - '--image-only' downloads missing images for the saved CSV
                - Backend URL defaults to $BACKEND_IMPORT_URL or
                  http://localhost/api/external-import/listings
                - Backend API key defaults to $SCRAPER_API_KEY or the repo-root .env
                - '--replay-failed' resends saved chunks without re-scraping
            """
        )
    )

    parser.add_argument(
        "--version",
        action="version",
        version=f"DRAS Scraper {__version__}"
    )

    # Execution Group
    exec_group = parser.add_argument_group("Execution")
    exec_group.add_argument(
        "--mode",
        choices=["normal", "weekly"],
        default="normal",
        help="Scraping mode"
    )
    exec_group.add_argument(
        "--max-pages",
        type=int,
        default=1,
        help="Maximum pages to scrape"
    )

    # Display Group
    display_group = parser.add_argument_group("Display")
    display_group.add_argument(
        "--display-mode",
        choices=["auto", "virtual", "native"],
        default="auto",
        help="Xvfb display strategy (only relevant in headful mode)"
    )
    display_group.add_argument(
        "--headful",
        action="store_true",
        default=False,
        help=(
            "Launch the browser in headful (visible) mode for local debugging. "
            "Xvfb is provisioned automatically when needed. "
            "Default: headless=True (no display required)."
        )
    )

    # Output Group
    output_group = parser.add_argument_group("Output")
    output_group.add_argument(
        "--full",
        action="store_true",
        help="Enable image downloading pipeline"
    )
    action_group = output_group.add_mutually_exclusive_group()
    action_group.add_argument(
        "--image-only",
        action="store_true",
        help="Download missing images for saved CSV rows without scraping or history updates"
    )
    output_group.add_argument(
        "--push-backend",
        action="store_true",
        help="Push scraped listings to backend API"
    )
    action_group.add_argument(
        "--replay-failed",
        action="store_true",
        help="Replay chunks saved in failed_payloads/ without running the scraper"
    )
    action_group.add_argument(
        "--push-only",
        action="store_true",
        help="Push the existing data/spitogatos_athens_listings.csv without scraping"
    )
    action_group.add_argument(
        "--cleanup-failed",
        action="store_true",
        help="Delete failed_payloads/ files older than 7 days or beyond the newest 50"
    )
    output_group.add_argument(
        "--backend-url",
        default=None,
        help="Backend endpoint URL (default: $BACKEND_IMPORT_URL or built-in local URL)"
    )
    output_group.add_argument(
        "--api-key",
        default=None,
        help="Shared secret sent as X-Scraper-Key (default: $SCRAPER_API_KEY or repo-root .env)"
    )
    output_group.add_argument(
        "--debug",
        action="store_true",
        help="Save debug screenshots and HTML files on scraping failures"
    )

    return parser


# Parser -> Config
def parse_args() -> ScraperConfig:
    parser = build_parser()
    args = parser.parse_args()

    if not args.headful and args.display_mode != "auto":
        parser.error("--display-mode is only applicable when running in --headful mode.")

    if args.max_pages < 1:
        parser.error("--max-pages must be at least 1")

    if args.image_only and args.full:
        parser.error("--image-only already enables image downloads; do not combine with --full")

    return ScraperConfig(
        full=args.full,
        mode=args.mode,
        max_pages=args.max_pages,
        display_mode=args.display_mode,
        push_backend=args.push_backend,
        backend_url=resolve_backend_url(args.backend_url),
        api_key=args.api_key if args.api_key is not None else os.getenv("SCRAPER_API_KEY", ""),
        replay_failed=args.replay_failed,
        push_only=args.push_only,
        image_only=args.image_only,
        cleanup_failed=args.cleanup_failed,
        headless=not args.headful,
        debug=args.debug,
    )


# Main Entry Point
def main():
    load_env_file()
    start_time = dt.datetime.now()
    try:
        config = parse_args()
        setup_logging(debug=config.debug)

        if ENV_FILE.is_file():
            logger.info("Loaded environment file | path=%s", ENV_FILE)

        logger.info(
            "DRAS start | mode=%s | pages=%d | display=%s | images=%s | image_only=%s | push_backend=%s | api_key=%s | headless=%s | debug=%s",
            config.mode,
            config.max_pages,
            config.display_mode,
            "ON" if config.full else "OFF",
            "ON" if config.image_only else "OFF",
            "ON" if config.push_backend else "OFF",
            "SET" if config.api_key else "UNSET",
            "ON" if config.headless else "OFF",
            "ON" if config.debug else "OFF",
        )

        if config.cleanup_failed:
            cleanup_failed_payloads(FAILED_DIR, max_age_days=7, max_files=50)
            logger.info("Cleanup: failed_payloads directory pruned")
            return

        if config.replay_failed:
            replay_failed_payloads(api_url=config.backend_url, api_key=config.api_key)
            return

        if config.push_only:
            push_saved_listings(api_url=config.backend_url, api_key=config.api_key)
            return

        if config.image_only:
            run_image_only(config)
            return

        run_scraper(config)
    finally:
        end_time = dt.datetime.now()
        duration = end_time - start_time
        total_seconds = duration.total_seconds()

        # Calculate tracked sleep
        time_spent_sleeping = _total_sleep_time
        true_runtime = max(0.0, total_seconds - time_spent_sleeping)

        logger.info("DRAS end | finished_at=%s | runtime=%s | time_spent_sleeping=%s | true_runtime=%s",
                    end_time.strftime("%Y-%m-%d %H:%M:%S"),
                    str(dt.timedelta(seconds=int(total_seconds))),
                    str(dt.timedelta(seconds=int(time_spent_sleeping))),
                    str(dt.timedelta(seconds=int(true_runtime))))


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
