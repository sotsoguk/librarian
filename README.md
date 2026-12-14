# The Librarian

Schlanke, selbst gehostete Medien- und Bücherverwaltung (vorbereitet für spätere Vinyl-Erweiterung) mit einem einzelnen Docker-Container (Go + SQLite + Web-UI) und einer nativen Android Companion App.

## Projektstruktur

- **[`librarian-docker/`](librarian-docker/)** – Self-Hosted Server & Web-UI in einem einzigen ~20 MB Docker-Image (ideal für Unraid / Homelab):
  - Go-Backend + SQLite (FTS5-Volltextsuche) + Argon2id-Auth + lokales Cover-Caching
  - ISBN-Lookup-Kaskade: **DNB SRU → Google Books → Open Library** inkl. automatischem Cover-Download
  - 2-User-Haushaltsmodell (gemeinsames Regal, optionaler Eigentümer, persönlicher Lesestatus & Bewertung)
  - Material-Glass-Web-UI mit Seitenleiste, Top-Suche, Kachel-/Kompakt-/Listenansicht, Multi-Bearbeitung, Autoren-/Standort-/Tag-Verwaltung und wählbarer Akzentfarbe
- **[`librarian-android/`](librarian-android/)** – Android Companion App (`uk.sotsog.aglibrarian`, Kotlin + Jetpack Compose + Material 3):
  - Offline-First-Cache + Delta-Sync für unterwegs
  - CameraX + ML Kit Barcode-Scanner (Einzel-Scan mit Duplikat-Check & Batch-Scan-Modus mit festem Ziel-Regal)
  - Responsive Phone- (Collapsing Header + Floating Icon Bar) & Tablet-Ansicht (Master-Detail Split-Layout)

## Schnellstart (Docker / Unraid)

```bash
cd librarian-docker
docker compose up -d --build
```

Danach im Browser `http://<server-ip>:8088` öffnen und den ersten Admin-Benutzer anlegen.

## Android-App bauen

```bash
cd librarian-android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```
