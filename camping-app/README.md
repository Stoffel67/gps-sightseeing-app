# Camping-Finder – Android APK (`camping-app`)

Eine eigenständige native Android-App (Kotlin, Material 3, Paket `de.campingfinder.app`), die parallel zu *Entdecken 500m* auf demselben Smartphone installiert werden kann.

## Suchkriterien & Funktionen

- **Suchradius:** **`60 km`** (Standard), **`120 km`**, **`180 km`** mit eingezeichnetem Radiuskreis und automatischer Karten-Skalierung (`zoomToBoundingBox`).
- **Kategorien (OpenStreetMap Overpass API):**
  - **Campingplätze** (`tourism=camp_site`)
  - **Wohnmobil-Stellplätze** (`tourism=caravan_site`)
  - **Zelt- & Naturplätze** (Zelt-/Naturcamping, Backcountry, `caravans=no`)
- **Ausstattungs-Filterchips** (mit Live-Zählern): `Strom`, `Hunde`, `WLAN`, `Entsorgung`.
- **Standortwahl (GPS + Manuell):**
  - Automatische GPS-Standortermittlung (`ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`).
  - **Manuelle Standorteingabe** über die Suchleiste im Header (Stadt, PLZ, Adresse über **Nominatim** mit **Photon**-Fallback).
  - **Direkte Koordinateneingabe** (z. B. `48.1351, 11.5820` oder `49,8917; 10,8865`).
  - **Langes Tippen auf die Karte** setzt den Suchmittelpunkt direkt an dieser Stelle.
  - Der zuletzt gewählte manuelle Standort wird gespeichert.
- **Google-Maps-Navigation (Auto):**
  - An jedem Campingplatz: **„Route in Google Maps“** (`travelmode=driving`) sowie **„Auf Google Maps“**, Website, Wikipedia, Telefon & E-Mail.
- **Karten-Performance bei 180 km:** Die Karte zeigt flüssig bis zu **400** der nächstgelegenen Plätze; die sortierte Listenansicht zeigt immer **alle** Treffer.

## Build & Tests

```bash
cd camping-app
gradle testDebugUnitTest assembleDebug --no-daemon
```

Die fertige APK liegt unter `release/camping-finder-debug.apk` im Hauptrepository.
