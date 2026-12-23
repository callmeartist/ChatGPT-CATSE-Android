# ChatGPT CATSE Android

**Cross-Asset Temporal Signature Engine — Android research application**

A free, on-device CATSE v2 research implementation for NQ, ES and YM one-minute OHLCV data. No server, paid API, account, or network permission is required for analysis.

## CATSE v2 modules currently implemented

- Import ES, NQ and YM CSV files with timestamp, OHLCV fields.
- Exact timestamp-intersection alignment; no forward filling.
- Close-to-close log returns and pairwise cross-market correlations.
- Three-dimensional normalized path signatures with first-, second- and selected third-order iterated-integral terms.
- Antisymmetric pairwise path areas and a three-market path-area diagnostic.
- Pairwise lead/lag return-correlation scan over offsets -5 to +5.
- Empirical Wasserstein-1 distance between recent return distributions.
- Extreme-return event clustering and decaying event-intensity features.
- Rolling relative-extreme SMT-proxy features.
- NQ direction targets at 5, 15 and 30 minutes.
- Baseline price-action/cross-market logistic model versus enhanced CATSE feature model.
- Chronological 70/30 holdout with horizon-sized purge at the boundary.
- AUC, Brier score, accuracy and simplified cost-adjusted directional-return metrics.
- Circular block-bootstrap AUC confidence intervals, block-permutation label test, and Benjamini-Hochberg q-values across the three tested horizons.
- Rolling realized-volatility regime counts.

## CSV requirements

Each instrument file must contain a timestamp column and numeric columns:

`open, high, low, close, volume`

Accepted timestamp headers include `time (UTC)`, `time_utc`, `timestamp`, `datetime`, `time`, and `date`. ISO 8601 UTC timestamps are strongly recommended and all three files must use a consistent timestamp representation. One-minute bars are expected. At least 500 valid rows and 500 common timestamps are required.

## Build and install

Every push to `main` triggers the **Build ChatGPT CATSE Android APK** GitHub Actions workflow.

1. Open the [Actions page](https://github.com/callmeartist/ChatGPT-CATSE-Android/actions).
2. Open the latest successful **Build ChatGPT CATSE Android APK** run.
3. Download the `ChatGPT-CATSE-Android-debug-apk` artifact.
4. Extract the ZIP and install `app-debug.apk` on Android. Allow installation from the browser or file manager if prompted.

## Research limitations

This is a research implementation, not a validated trading system. The enhanced model is a regularized logistic-regression baseline, not a deep or state-of-the-art sequence learner. The SMT features are mechanical rolling-extreme proxies, not a full discretionary ICT implementation. The reported walk-forward holdout is a single chronological split, not a multi-fold nested walk-forward study. Block bootstrap and permutation checks are finite Monte Carlo diagnostics. The cost-adjusted forecast return is simplified and overlapping forecast horizons are not a portfolio execution simulation. Slippage, commissions, spread, market impact, partial fills, exchange fees and contract-specific tick-value sizing must be modeled more fully before any profitability claim.

AUC above 0.5, a low p-value, or a positive average return does not by itself establish a durable edge. Use independent data and additional rolling out-of-sample tests before drawing conclusions.

## Technology

- Kotlin
- Jetpack Compose / Material 3
- Android SDK 35
- GitHub Actions APK build
