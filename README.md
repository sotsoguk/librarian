# agLibrarian

Schlanke, selbst gehostete Medienverwaltung (Bücher, vorbereitet für Vinyl) für **Unraid** (1 Docker-Container mit Go + SQLite + eingebetteter Web-UI) inklusive **Android Companion App** mit Offline-Cache und Kamera-Barcode-Scanner.

## Features
- **Einzelner Docker-Container**: Go-Backend + SQLite (FTS5-Volltextsuche) + eingebettete React-Web-UI.
- **2-User-Haushaltsmodell**: Gemeinsame Bibliothek & Regale, optionaler Eigentümer (*User A*, *User B* oder *Gemeinsam*) sowie persönlicher Lesestatus & Bewertung pro User.
- **ISBN-Lookup-Kaskade**: Deutsche Nationalbibliothek (DNB SRU) → Google Books → Open Library inkl. lokalem Cover-Caching unter `/data/covers/`.
- **Android Companion App** (`uk.sotsog.aglibrarian`):
  - Offline-Cache (JSON-Snapshot + Delta-Sync) für die Suche im Buchladen ohne VPN/Netz.
  - CameraX + ML Kit Barcode-Scanner mit Einzel-Scan (sofortiger Duplikat-Check) und Batch-Scan-Modus.

## Deployment auf Unraid
1. Repository auf den Unraid-Server kopieren (oder Image bauen) und z. B. via Compose Manager starten:
   - **Port:** `8080:8080`
   - **Volume:** `/mnt/user/appdata/aglibrarian:/data`
   - **Env:**
     - `LISTEN_ADDR=:8080`
     - `DATA_DIR=/data`
     - `COOKIE_SECURE=false` *(auf `true` setzen, sobald ein HTTPS Reverse Proxy davor hängt)*
     - `TZ=Europe/Berlin`
2. Im Browser `http://<unraid-ip>:8080` öffnen → Admin-Benutzer anlegen → unter **Verwaltung** den 2. Benutzer und eure Regale anlegen.
3. In der Android-App die Server-URL (LAN oder Tailscale) eingeben und anmelden.

## Lokale Entwicklung & Tests
- **Web-UI:** `cd web && npm install && npm run build`
- **Go-Backend:** `cd server && go mod tidy && go test ./...`
- **Android-App:** `cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug`
