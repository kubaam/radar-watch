# Radar Watch

Android aplikace, která běží pořád na pozadí a za jízdy česky hlásí radary, úsekové měření a měřené úseky. Funguje bez Google služeb i bez internetu.

## Jak radary pozná

| Zdroj | Co najde | Spolehlivost |
|---|---|---|
| GPS + databáze | Pevné radary, semafory s kamerou, úseková měření, úseky vyhrazené pro mobilní radary | Hlavní zdroj, přesný tak, jak jsou přesná data |
| Vlastní hlášení | Místa uložená tlačítkem „Radar tady“ | Jen v tomto telefonu |
| Kamera | Cedule „Měření rychlosti“, „Úsekové měření“, „Radar“ (čtení textu přímo v telefonu) | Doplněk, telefon musí být v držáku |
| Wi‑Fi a Bluetooth | Vysílače výrobců Jenoptik, Gatsometer, Redflex, Tattile a dalších podle MAC adresy | Zachytí málokterý. Čeští výrobci CAMEA a RAMET vlastní prefix v registru IEEE nemají |

**Co telefon neumí:** zachytit samotný radarový paprsek (24 a 34 GHz) ani laser. Žádný telefon na to nemá přijímač. Mobilní hlídku mimo známé místo proto aplikace nepozná.

## Úsekové měření

Od začátku úseku ukazuje průměrnou rychlost a varuje, když překročí limit. Úseky z OpenStreetMap mají přesný začátek i konec. MapAtlas zná jen jednotlivé brány, tam úsek ukončí další projetá brána.

## Běh na pozadí

- Při stání je GPS vypnuté a čeká se na hardwarový pohybový senzor. Po rozjezdu se GPS zapne na 1 měření za sekundu, po 5 minutách stání zase usne.
- Po restartu telefonu se hlídání spustí samo, i když telefon ještě nikdo neodemkl.
- Kamera se vypne, když se telefon přehřívá.

### S rootem (Magisk)

Přepínač „Využít root“:

- nainstaluje hlídací skript `/data/adb/service.d/radar-watch.sh`, který aplikaci do 30 s oživí i po vynuceném ukončení,
- udělí oprávnění a výjimku z úspory baterie,
- hledá Wi‑Fi každých 10 s (bez rootu Android dovolí 4 hledání za 2 minuty),
- umožní kameře běžet i po startu z pozadí,
- zapne polohu jedním klepnutím.

Pokud se Magisk nezeptá, povolte aplikaci ručně v záložce Superuser. Vypnutí přepínače skript i výjimku odstraní.

## Data

| Zdroj | Licence | Obnova |
|---|---|---|
| [OpenStreetMap](https://www.openstreetmap.org/copyright), výtah z [Geofabrik](https://download.geofabrik.de/) | ODbL | Týdně workflow [data.yml](.github/workflows/data.yml), v zahraničí a při výpadku Overpass API |
| [MapAtlas Camera Index](https://mapatlas.eu/camera-index) | CC BY 4.0 | Týdně, při cestě do ciziny i soubor dané země. Snímek je z května 2024 |

Aplikace si výtah stahuje z tohoto repozitáře, což funguje jen u veřejného repozitáře. U soukromého dostane 404 a použije Overpass API.

Směr měření v datech není spolehlivý: `facingDeg` z MapAtlas souhlasí se směrem jízdy asi v polovině případů a `direction` v OSM je zhruba u pětiny kamer obrácený (ověřeno proti relacím `enforcement`). Aplikace ho proto bere jen jako osu silnice a varuje v obou směrech. Přesný směr používá jen u relací.

## Právo

V Česku jsou upozornění podle databáze povolená, zakázané jsou rušičky (antiradary). V Německu, Švýcarsku a Francii platí omezení nebo zákaz, aplikace na ně po přihlášení do tamní sítě upozorní, ale nevypne se.

## Sestavení

Potřebuje JDK 17 a Android SDK 34.

```bash
./gradlew testDebugUnitTest assembleDebug
```

Na Windows ve WSL: `bash tools/build-wsl.sh testDebugUnitTest assembleDebug`, APK skončí v `out/`.

Testy na telefonu: `./gradlew connectedDebugAndroidTest`. Simulovaná jízda kolem skutečného místa (číslo je ID relace v OpenStreetMap):

```bash
python tools/simulate_drive.py 3367241 95
```

Hlasové nahrávky vyrábí `tools/make_voice.py` hlasem [Piper cs_CZ jirka](https://huggingface.co/rhasspy/piper-voices/tree/main/cs/cs_CZ/jirka/medium) (dataset CC0).
