#!/usr/bin/env python3
"""Builds shared-data/macro/macro.json: Indian macroeconomic indicators the app can download
(opt-in, Data screen) and line up against index performance.

Separate from the price dataset: it has its own monthly workflow (update-macro.yml), its own file
and version, and the app never downloads it unless the user turns it on.

Indicators, each at the frequency it is published:
  repo_rate   RBI policy repo rate. Changes only at MPC decisions (6 a year). The decision history
              lives in tools/macro/repo_rate.csv; every run reads the current rate off RBI's home
              page and appends a row when it changed (dated the run day, flagged for review).
  gsec_10y    10-year government bond yield, monthly average (OECD via FRED).
  gdp_growth  Real GDP growth, % on the same quarter a year earlier (OECD via FRED), quarterly.
  usd_inr     Rupees per US dollar, month-end (Yahoo Finance INR=X).
  brent       Brent crude oil, US$ per barrel, month-end (Yahoo Finance BZ=F).

A source that fails keeps its previous series. The version goes up only when the data changes.
Standard library only.

Usage:  python tools/build_macro.py [--out shared-data/macro/macro.json]
"""
from __future__ import annotations

import argparse
import csv
import io
import json
import re
import sys
from datetime import date, datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_dataset import chart, http_get, local_date  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "shared-data" / "macro" / "macro.json"
REPO_CSV = ROOT / "tools" / "macro" / "repo_rate.csv"
SCHEMA_VERSION = 1
START = "2006-01-01"
FRED_CSV = "https://fred.stlouisfed.org/graph/fredgraph.csv?id={}"
RBI_HOME = "https://www.rbi.org.in/"

# frequency: M monthly / Q quarterly. transform: how a period's move is measured when it is lined
# up against index returns ("change" in percentage points, "pctChange" in %, "level" as is).
# up/down/flatLabel name a period in which the indicator rose / fell / did not move.
INDICATORS = {
    "repo_rate": {
        "upLabel": "Hike", "downLabel": "Cut", "flatLabel": "No change",
        "name": "RBI repo rate", "short": "Repo", "unit": "%", "frequency": "Q", "transform": "change",
        "source": "Reserve Bank of India", "sourceUrl": RBI_HOME,
        "description": "The rate at which RBI lends to banks; set by the Monetary Policy Committee about every two months. "
                       "Values are the rate in force at each month end.",
    },
    "gsec_10y": {
        "upLabel": "Yield rose", "downLabel": "Yield fell", "flatLabel": "Unchanged",
        "name": "10-year G-sec yield", "short": "10Y yield", "unit": "%", "frequency": "M", "transform": "change",
        "source": "OECD via FRED (INDIRLTLT01STM)", "sourceUrl": "https://fred.stlouisfed.org/series/INDIRLTLT01STM",
        "description": "Yield on 10-year Government of India bonds, monthly average. Reflects rate expectations and inflation.",
        "fred": "INDIRLTLT01STM",
    },
    "gdp_growth": {
        "upLabel": "Growth picked up", "downLabel": "Growth slowed", "flatLabel": "Unchanged",
        "name": "Real GDP growth", "short": "GDP", "unit": "%", "frequency": "Q", "transform": "level",
        "source": "OECD via FRED (INDGDPRQPSMEI)", "sourceUrl": "https://fred.stlouisfed.org/series/INDGDPRQPSMEI",
        "description": "Real GDP growth on the same quarter a year earlier, dated by the quarter it measures. "
                       "Published about two months after the quarter ends.",
        "fred": "INDGDPRQPSMEI",
    },
    "usd_inr": {
        "upLabel": "Rupee weakened", "downLabel": "Rupee strengthened", "flatLabel": "Unchanged",
        "name": "USD/INR", "short": "USD/INR", "unit": "₹", "frequency": "M", "transform": "pctChange",
        "source": "Yahoo Finance (INR=X)", "sourceUrl": "https://finance.yahoo.com/quote/INR=X",
        "description": "Rupees per US dollar at month end. Up means a weaker rupee.",
        "yahoo": "INR=X",
    },
    "brent": {
        "upLabel": "Oil rose", "downLabel": "Oil fell", "flatLabel": "Unchanged",
        "name": "Brent crude", "short": "Brent", "unit": "$", "frequency": "M", "transform": "pctChange",
        "source": "Yahoo Finance (BZ=F)", "sourceUrl": "https://finance.yahoo.com/quote/BZ=F",
        "description": "Brent crude oil futures, US$ per barrel at month end. India imports most of its oil.",
        "yahoo": "BZ=F",
    },
}


def month_end_series(points: list[tuple[str, float]]) -> list[tuple[str, float]]:
    """Last value per calendar month, dated the first of the month (the app's monthly convention)."""
    by_month: dict[str, float] = {}
    for d, v in sorted(points):
        by_month[d[:7] + "-01"] = v
    return sorted(by_month.items())


# --- RBI repo rate -----------------------------------------------------------------------------

def read_decisions() -> list[dict]:
    with REPO_CSV.open(encoding="utf-8") as fh:
        return [{"date": r["date"], "rate": float(r["rate"]), "note": r.get("note") or ""} for r in csv.DictReader(fh)]


def write_decisions(rows: list[dict]) -> None:
    with REPO_CSV.open("w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh, lineterminator="\n")
        w.writerow(["date", "rate", "note"])
        for r in rows:
            w.writerow([r["date"], f"{r['rate']:.2f}", r["note"]])


def parse_rbi_repo(html: str) -> float | None:
    """'Policy Repo Rate : 5.50%' from the rates table on RBI's home page."""
    m = re.search(r"Policy\s+Repo\s+Rate\s*</th>\s*<td>\s*:?\s*([0-9]+(?:\.[0-9]+)?)\s*%", html, re.I)
    return float(m.group(1)) if m else None


def check_rbi(decisions: list[dict], today: date) -> list[dict]:
    """Appends today's rate when RBI's home page shows a different one from the last decision."""
    try:
        current = parse_rbi_repo(http_get(RBI_HOME).decode("utf-8", "replace"))
    except Exception as e:  # noqa: BLE001 - keep the stored history
        print(f"  RBI home page unavailable ({e}); keeping the stored decisions", file=sys.stderr)
        return decisions
    if current is None:
        print("  repo rate not found on RBI's home page; keeping the stored decisions", file=sys.stderr)
        return decisions
    if abs(current - decisions[-1]["rate"]) < 1e-9:
        print(f"  repo rate unchanged at {current:.2f}%")
        return decisions
    print(f"::warning::Repo rate changed to {current:.2f}% (was {decisions[-1]['rate']:.2f}%); "
          f"dated {today}, check the decision date in tools/macro/repo_rate.csv")
    return decisions + [{"date": today.isoformat(), "rate": current, "note": f"detected on rbi.org.in {today}; date approximate"}]


def repo_series(decisions: list[dict], today: date) -> tuple[list[tuple[str, float]], list[dict]]:
    months: list[tuple[str, float]] = []
    y, m = int(START[:4]), 1
    while (y, m) <= (today.year, today.month):
        month_end = f"{y:04d}-{m:02d}-31"
        in_force = [d for d in decisions if d["date"] <= month_end]
        if in_force:
            months.append((f"{y:04d}-{m:02d}-01", in_force[-1]["rate"]))
        y, m = (y + 1, 1) if m == 12 else (y, m + 1)
    events = []
    for prev, cur in zip(decisions, decisions[1:]):
        events.append({"date": cur["date"], "value": cur["rate"], "change": round(cur["rate"] - prev["rate"], 2)})
    return months, events


# --- FRED and Yahoo ----------------------------------------------------------------------------

def fred(series_id: str) -> list[tuple[str, float]]:
    text = http_get(FRED_CSV.format(series_id)).decode("utf-8")
    out = []
    for r in csv.DictReader(io.StringIO(text)):
        v = r.get(series_id, "")
        if r["observation_date"] >= START and v not in ("", "."):
            out.append((r["observation_date"], round(float(v), 4)))
    if not out:
        raise ValueError(f"FRED {series_id}: no observations")
    return out


def yahoo_monthly(symbol: str) -> list[tuple[str, float]]:
    """Month-end closes taken from daily bars: Yahoo's own monthly bars can skip recent months."""
    r = chart(symbol, "1d", "all")
    meta = r.get("meta", {})
    closes = r["indicators"]["quote"][0].get("close") or []
    pts = [(local_date(ts, meta), round(c, 4)) for ts, c in zip(r.get("timestamp") or [], closes) if c is not None]
    pts = [p for p in pts if p[0] >= START]
    if not pts:
        raise ValueError(f"Yahoo {symbol}: no monthly closes")
    return month_end_series(pts)


# --- Build -------------------------------------------------------------------------------------

def build(out: Path, today: date | None = None) -> dict:
    today = today or datetime.now(timezone.utc).date()
    previous = json.loads(out.read_text(encoding="utf-8")) if out.exists() else {}
    prev_by_id = {i["id"]: i for i in previous.get("indicators", [])}
    failures: list[str] = []
    indicators = []

    decisions = read_decisions()
    updated = check_rbi(decisions, today)
    if updated is not decisions:
        write_decisions(updated)
    for key, spec in INDICATORS.items():
        meta = {k: v for k, v in spec.items() if k not in ("fred", "yahoo")}
        try:
            events = None
            if key == "repo_rate":
                points, events = repo_series(updated, today)
            elif "fred" in spec:
                points = fred(spec["fred"])
            else:
                points = yahoo_monthly(spec["yahoo"])
        except Exception as e:  # noqa: BLE001 - keep the previous copy of this indicator
            print(f"  {key} failed ({e}); keeping the previous series", file=sys.stderr)
            failures.append(key)
            if key in prev_by_id:
                indicators.append(prev_by_id[key])
            continue
        item = {"id": key, **meta, "asOf": points[-1][0],
                "dates": [d for d, _ in points], "values": [v for _, v in points]}
        if events is not None:
            item["events"] = events
        indicators.append(item)
        print(f"  {key}: {len(points)} points, {points[0][0]} to {points[-1][0]}, latest {points[-1][1]}")

    changed = indicators != previous.get("indicators")
    doc = {
        "schemaVersion": SCHEMA_VERSION,
        "version": previous.get("version", 0) + (1 if changed else 0),
        "generatedAt": datetime.now(timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")
        if changed else previous.get("generatedAt"),
        "asOf": max(i["asOf"] for i in indicators) if indicators else None,
        "failures": failures,
        "indicators": indicators,
    }
    if changed or doc["failures"] != previous.get("failures"):
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps(doc, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    print(f"macro v{doc['version']} ({'changed' if changed else 'unchanged'}), {len(indicators)} indicators"
          + (f", kept previous for {', '.join(failures)}" if failures else ""))
    return doc


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--out", type=Path, default=OUT)
    build(ap.parse_args().out)


if __name__ == "__main__":
    main()
