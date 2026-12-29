# Entdecken 500m – Android APK (`gps-sightseeing-app`)

Eine native Android-App (Kotlin, Material 3), die deinen aktuellen GPS-Standort verwendet und im Umkreis von **500 m** (umschaltbar auf **250 m** / **500 m** / **1 km**) folgende Kategorien auf der Karte und in einer sortierten Liste anzeigt:

- **Sehenswürdigkeiten** (Attraktionen, Aussichtspunkte, Kunstwerke, Denkmäler, Brunnen)
- **Museen** (Museen & Galerien)
- **Cafés**
- **Restaurants**
- **Historische Gebäude** (Burgen, Schlösser, Rathäuser, Kirchen, Denkmalschutz-/Baudenkmäler)
- **Historische Brücken** (Brücken mit Historic-/Heritage-/Wikipedia-Tag oder Baujahr ≤ 1975)

## Funktionen

- **GPS-Standortzugriff**: Laufzeitberechtigungen (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`), automatische Aktualisierung bei Bewegung (> 75 m) sowie hilfreiche Hinweise und Direktlinks zu den Android-Einstellungen bei verweigertem Zugriff oder deaktiviertem GPS.
- **Beispielort zum Testen**: Falls kein GPS-Signal vorhanden ist, kann direkt über die Hinweiskarte ein Beispielort (*Bamberg Altstadt*) geladen werden.
- **Karte & Umkreis**: Interaktive OpenStreetMap-Karte (`osmdroid`) mit eingezeichnetem 500-m-Radiuskreis, GPS-Positionsmarker und farbkodierten Kategorie-Pins.
- **Google-Maps-Integration**:
  - An jedem Ort: **„Route in Google Maps“** (Fußgänger-Navigation via `google.com/maps/dir/?api=1&travelmode=walking&destination=...`) und **„Auf Google Maps“**.
  - Im Header und per Button auf der Karte: aktuelle Umgebung direkt in der Google-Maps-App öffnen.
- **Datenquellen & Qualität**:
  - Parallele Abfrage mehrerer **Overpass-API-Mirrors** (OpenStreetMap) inkl. Timeout und automatischem Retry.
  - **Wikipedia-DE Geosearch** zur Anreicherung von Wikipedia-Links und als Fallback.
  - **OSRM-Fußweg-Routing** (`routing.openstreetmap.de`) für reale Gehstrecken und Gehzeiten (mit sauberem Luftlinien-Fallback bei `< 40 m` oder Timeout).
  - Rauschfilter (entfernt z. B. `Liste ...`, `GmbH`, `Haltestellen`, kryptische Codes wie `KR12`) und automatische Deduplizierung.
- **Filter & Ansichten**: Scrollbare Filter-Chips mit Live-Zählern für *Alle* sowie jede der 6 Kategorien (Mehrfachauswahl möglich) und Umschalter zwischen **Karte** und **sortierter Liste** inkl. Detail-Bottom-Sheet.

## Warum OpenStreetMap + Google-Maps-Links statt festem Google-Maps-SDK?

Das native **Google Maps SDK for Android** erfordert einen persönlichen Google-Cloud-API-Key (inkl. hinterlegter Zahlungsmethode), sonst bleiben die Kartenkacheln grau. Durch `osmdroid` (OpenStreetMap) funktioniert diese APK **sofort nach der Installation ohne API-Key** – und öffnet für die Navigation und Ortsansicht direkt Google Maps.

> Falls du später zusätzlich native Google-Maps-Kacheln einbinden möchtest, benötigst du `com.google.android.gms:play-services-maps`, einen eigenen `MAPS_API_KEY` in `local.properties` sowie die Aktivierung des „Maps SDK for Android“ in der Google Cloud Console.

## APK bauen & testen

Voraussetzungen: Java 17+, Android SDK (`compileSdk 35`, `build-tools 35.0.0`), Gradle 8.8+.

```bash
# Unit-Tests ausführen und Debug-APK bauen
gradle testDebugUnitTest assembleDebug
```

Die fertige APK liegt danach unter:

```text
app/build/outputs/apk/debug/app-debug.apk
```

(Eine direkt installierbare Kopie wird zusätzlich unter `release/entdecken-500m-debug.apk` abgelegt, sofern gewünscht.)

## APK auf dem Android-Smartphone installieren

1. `app-debug.apk` auf dein Android-Gerät übertragen oder herunterladen.
2. Im Dateimanager antippen.
3. Falls Android fragt: **„Installation aus unbekannten Quellen zulassen“** für die gewählte App (z. B. Browser/Dateien) aktivieren.
4. App öffnen und die Standortberechtigung erlauben.
