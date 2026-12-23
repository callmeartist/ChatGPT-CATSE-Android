# ChatGPT CATSE Android

**Cross-Asset Temporal Signature Engine — Android research application**

A free, on-device research tool for exploring whether cross-asset temporal ordering and normalized price-path signatures add information beyond ordinary return correlation.

## Current scope

- Import ES, NQ and YM 1-minute OHLCV CSV files using Android's document picker.
- Parse common timestamp headers: `time (UTC)`, `time_utc`, `timestamp`, `datetime`, or `time`.
- Align instruments by timestamp intersection.
- Calculate same-minute log-return correlation.
- Calculate a normalized antisymmetric cumulative-path area diagnostic.
- Estimate simple lead/lag return correlations over ±3 minutes.
- Keep the analysis on-device; no account, server, paid API, or network permission is required.

## Input CSV format

Each file needs a timestamp column and these numeric columns:

`open, high, low, close, volume`

The timestamp should ideally be UTC and consistently formatted across all three instruments. One-minute data is recommended. The first release accepts common ISO and date-time formats.

## Build the APK

This repository uses GitHub Actions. Every push to `main` that changes Android project files triggers **Build ChatGPT CATSE Android APK**.

1. Open the **Actions** tab.
2. Select **Build ChatGPT CATSE Android APK**.
3. Open the latest successful run.
4. Download the `ChatGPT-CATSE-Android-debug-apk` artifact.
5. Extract and install `app-debug.apk` on your Android device. You may need to allow installation from the browser or file manager.

You can also run the workflow manually using **Run workflow**.

## Research caution

This is an exploratory research application, not a trading signal service. Correlation, path area, and lead/lag statistics do not establish predictive power or profitability. Any proposed edge must be tested with timestamp-safe, walk-forward validation, realistic costs, multiple-testing controls, and independent data.

## Technology

- Kotlin
- Jetpack Compose
- Android SDK 35
- GitHub Actions APK build

## Project status

Initial Android foundation. The on-device diagnostics are a compact first implementation and are not yet a full port of the desktop CATSE research engine.