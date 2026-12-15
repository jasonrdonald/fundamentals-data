# Fundamentals

A personal Android app for private analysis of Indian market indices and stocks. It is under active development, not a supported product, and may change or break without notice.

The repository also hosts the dataset the app reads, rebuilt on a schedule from public market data. Nothing here is investment advice.

- [Architecture and reference](docs/ARCHITECTURE.md): data coverage, features, the data pipeline, loading and build
- [Design](docs/DESIGN.md): design decisions, sync engine and offline mode

## Build
```bash
./gradlew :app:assembleDebug
```
Requires JDK 17+ (Android Studio's bundled JBR works).
