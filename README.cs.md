<div align="center">

# Radar Watch

**Řekne vám o radaru dřív, než ho uvidíte.**<br>
Česká aplikace pro Android, která sama běží na pozadí a za jízdy hlásí radary, úsekové měření a živé hlídky.<br>
Bez účtu, bez reklam, bez Google služeb. Radary hlídá i bez internetu.

[![Stáhnout APK](https://img.shields.io/github/v/release/kubaam/radar-watch?label=St%C3%A1hnout%20APK&style=for-the-badge&color=1B4F9C)](https://github.com/kubaam/radar-watch/releases/latest)
[![Hvězdy](https://img.shields.io/github/stars/kubaam/radar-watch?style=for-the-badge&label=Hv%C4%9Bzdy&color=F2B632)](https://github.com/kubaam/radar-watch/stargazers)

[English](README.md)

<img src="docs/demo.cs.webp" width="300" alt="Simulovaná jízda Prahou: aplikace odpočítává metry k radaru a pak k hlídce, kterou právě nahlásil jiný řidič">

</div>

## Proč zrovna tahle

- **Zapnete jednou a zapomenete.** Vzbudí se s rozjezdem, usne po zaparkování a restart telefonu přežije.
- **V simulaci nezmeškala ani jeden známý radar.** 45 006 průjezdů po skutečných českých silnicích s funkční GPS, 0 bez varování. Platí pro radary v databázi, ta úplná není. [Jak se to měří](#kolik-radarů-mine)
- **Hlídá úsekové měření.** Ohlásí začátek i konec úseku a celou dobu ukazuje, jakou rychlostí v něm smíš jet.
- **Živé hlídky od vaší skupiny.** Jeden klepne, ostatní to mají za pár sekund na mapě. Šifrovaně a bez účtu.
- **Dashcam v ceně, tedy zdarma.** Drží poslední minuty a při nárazu nebo prudkém brzdění uloží tu poslední.
- **Nikdo nevidí, kudy jedete.** Radary, limity i mapa Česka jsou přímo v telefonu, nic z toho se za jízdy nestahuje, dokud si nezapnete podrobný podklad.

<img src="docs/screens.cs.webp" alt="Varování před radarem, živá hlídka a nastavení">

## Instalace za minutu

1. V telefonu s Androidem 8 nebo novějším otevřete [poslední vydání](https://github.com/kubaam/radar-watch/releases/latest) a stáhněte jeden soubor, root není potřeba:
   - `radar-watch-…-standard.apk` **je pro skoro každého**: všechna varování, hlídky skupiny, dashcam i mapa,
   - `radar-watch-…-full.apk` navíc čte hlídky z Waze a dalších navigací. Google Play Protect ho může zablokovat, protože blokuje každou staženou aplikaci, která umí číst oznámení nebo obrazovku.
2. Povolte polohu „Vždy“ a klepněte na „Zapnout hlídání“.
3. Jeďte. Další verze si aplikace stahuje sama.

Oba soubory sdílejí nastavení, jde tedy instalovat jeden přes druhý, a každý se aktualizuje na svou variantu.

**Samsung (Galaxy S25 a další) soubor odmítne?** Automatické blokování zastaví každou aplikaci mimo obchod. Vypněte ho v Nastavení → Zabezpečení a soukromí → Automatické blokování, aplikaci nainstalujte a zase ho zapněte.

Chybí v databázi radar, který znáte? Doplňte ho do [OpenStreetMap](https://www.openstreetmap.org/) jako `highway=speed_camera`, pomůžete tím všem. Chyby a nápady patří do [Issues](https://github.com/kubaam/radar-watch/issues).

## Jak radary pozná

| Zdroj | Co najde | Spolehlivost |
|---|---|---|
| GPS + databáze | Pevné radary, semafory s kamerou, úseková měření, úseky vyhrazené pro mobilní radary | Hlavní zdroj, přesný tak, jak jsou přesná data |
| Vlastní hlášení | Místa uložená tlačítkem „Radar tady“ | Jen v tomto telefonu |
| Kamera (volitelná, výchozí stav vypnuto) | Cedule „Měření rychlosti“, „Úsekové měření“, „Radar“ (čtení textu přímo v telefonu) | Doplněk, telefon musí být v držáku |
| Skupina řidičů (volitelné) | Hlídky a radary, které právě nahlásil někdo se stejným kódem. Dorazí do několika sekund a platí hodinu | Tak dobrá, jak hlásí členové |
| Waze a další navigace (volitelné) | Varování před hlídkou přečtené z obrazovky nebo z oznámení aplikací Waze, Mapy Google, Mapy.com, Radarbot, Sygic, TomTom AmiGO, Yanosik, Flitsmeister, Blitzer.de, Coyote, Yandex a dalších (seznam je v `AppReport.kt`), v patnácti jazycích, i z druhého telefonu | Neověřeno se skutečnou navigací: záleží, zda varování zpřístupní jako text |
| Wi‑Fi a Bluetooth | Vysílače výrobců Jenoptik, Camea, Vitronic, Gatsometer, Sensys, Axon a dalších podle MAC adresy. S rootem na čipech Qualcomm umí monitor mód, který slyší i zařízení bez vlastní sítě. Tělové kamery Axon pozná podle obsahu vysílání, i když mění adresu (signatury z projektů [RF Sentinel](https://github.com/CIS-C0/RFSentinel) a [all-cameras-are-beacons](https://github.com/soyboi1312/all-cameras-are-beacons)), a kde to telefon umí, poslouchá i Bluetooth s dlouhým dosahem. Počítejte s desítkami metrů. Policejní vysílačky (380–385 MHz) telefon přijmout neumí. Silný znamená techniku hned vedle, a co jede tři minuty s vámi, ztichne | Zachytí málokterý. Čeští výrobci CAMEA a RAMET vlastní prefix v registru IEEE nemají |

**Co telefon neumí:** zachytit samotný radarový paprsek (24 a 34 GHz) ani laser. Žádný telefon na to nemá přijímač. Mobilní hlídku mimo známé místo proto aplikace sama nepozná, může jen převzít hlášení od lidí, viz [Živé hlídky](#živé-hlídky).

## Živé hlídky

**Skupina řidičů.** V nastavení založte skupinu a pošlete kód ostatním. Kdo klepne na „Hlídka tady“, varuje za jízdy všechny ostatní: hlídka je na mapě a aplikace ji ohlásí i se vzdáleností, stejně jako radar. Po hodině zmizí, dřív ji zruší kdokoli tlačítkem „Není tu“. Zprávy předává veřejný server [ntfy.sh](https://ntfy.sh) bez účtu. Vidí IP adresu, čas a zašifrovaný text, ne polohu ani kód. Poloha odejde jen po klepnutí na „Hlídka tady“, „Radar tady“ nebo na „Není tu“ u hlídky. Kdo zná kód, čte i píše, posílejte ho proto jen lidem, kterým věříte.

**Doprava ve skupině.** Tlačítko s výstražnou značkou nabídne nehodu, překážku, kolonu, práce a uzavírku. Varuje jen ty, kdo jedou stejným směrem. Kolona platí 30 minut, nehoda a překážka hodinu, práce a uzavírka 4 hodiny, nebo dokud někdo neklepne na „Není tu“. Všichni potřebují verzi 1.6.0, starší verze tyhle zprávy ignorují.

**Z obrazovky navigace (jen verze full).** Waze ukazuje hlídky hlavně na obrazovce. Služba v Usnadnění přečte varování, vedle kterého je vzdálenost. Vidí jen vyjmenované navigace a nic v nich nemačká. Pevný radar nebo úsek, který navigace ohlásí a appka ho nezná, si telefon zapamatuje i pro další jízdy. Nikam ho neposílá, „Není tu“ ho smaže. Navigace musí být vidět, stačí i rozdělená obrazovka. S rootem a Androidem 11 a novějším spustí volba „Hlášení z Waze“ Waze při jízdě na skrytém displeji, takže ho řidič nevidí. Nabídky, které by tam zakryly mapu, appka zavře. Android 13 a novější může zapnutí u aplikací mimo obchod odmítnout: v informacích o aplikaci pak v nabídce se třemi tečkami povolte omezená nastavení. S rootem se služba zapne sama.

**Dva telefony.** Když Waze běží v hlavním telefonu, varování jde přes propojení do dash telefonu a ten ho ohlásí.

**Místo na mapě.** Podle vzdálenosti v hlášení se hlídka ukáže na silnici před vámi. Co hlásí víc zdrojů, je na mapě jednou a ozve se jednou.

**Proč ne přímo ze serverů Waze nebo Blitzer.de.** Web Waze stahování aplikacím odmítá (HTTP 403) a podmínky Blitzer.de zakazují jeho data bez svolení stahovat, předávat nebo zabudovat jinam. Otevřený zdroj živých hlídek pro ČR se najít nepodařilo.

## Kolik radarů mine

`MissRateTest` projede každé známé místo v ČR po skutečných silnicích z OpenStreetMap, ze všech směrů a s chybou GPS:

| Podmínky | Průjezdů | Zmeškaných |
|---|---|---|
| Funkční GPS (běžná jízda, jiný šum, rychlost ×1,4, dvojnásobná chyba polohy) | 45 006 | 0 |
| Náhodné 8s výpadky GPS | 11 237 | 7 (0,06 %) |

Čísla platí jen pro místa **v databázi**. Ta úplná není: z 21 měřených míst, která zveřejňuje město Most, jich OpenStreetMap a MapAtlas znaly tři. V nejistotě aplikace raději varuje, takže asi každé šesté hlášení patří radaru na vedlejší silnici.

## Který radar platí pro vás

Aplikace zná silniční síť ČR a jde po ní od auta dopředu. Hlásí jen radary, ke kterým silnice vede, takže po odbočení radary z původní silnice utichnou. Mapa má ale chyby, proto se radar do 70 m nebo přímo před autem ohlásí vždy.

Cedule ukazuje stranu silnice a směr měření. Data je neznají vždycky: v testu byla strana známá asi u třetiny průjezdů a směr asi u pětiny. Když směr jistý není, stojí tam „možná oba směry“.

## Limit silnice

Když před vámi není radar, ukazuje velká značka limit silnice, po které jedete. Volitelně se ozve „zpomalte“, když jste 5 sekund nad limitem o víc než 5, 10 nebo 20 km/h. Výchozí stav je bez zvuku.

Limity jsou v telefonu (`limits_cz.bin`, 11 MB), poloha se kvůli nim nikam neposílá. Platí jen pro ČR a obnovují se s novou verzí aplikace. V zemích, kde se jezdí v mílích, ukazuje aplikace mph, míle a yardy nebo stopy. Kde limit v OpenStreetMap chybí, značka se neukáže:

| Silnice | Délka se známým limitem |
|---|---|
| Dálnice | 99 % |
| Silnice pro motorová vozidla, I. třída | 98 %, 84 % |
| II. třída | 55 % |
| III. třída | 28 % |
| Ulice v obcích | 19 % |

`MissRateTest` porovnává ukázaný limit s mapou na stejných trasách jako u radarů, s chybou GPS: ze silnic se známým limitem je 0,13 % vteřin špatně a 0,4 % prázdných, bez posledních metrů kolem změny limitu. Test měří shodu s mapou, ne se značkami u silnice. Dočasné značky, proměnné tabule a limity podle počasí nebo hodiny aplikace nezná.

## Úsekové měření

Aplikace ohlásí začátek a konec úseku, průměrnou rychlost nepočítá. Úseky z OpenStreetMap mají přesný začátek i konec. MapAtlas zná jen jednotlivé brány, tam úsek ukončí další projetá brána. Úseky, které v OpenStreetMap ještě nejsou, ale úřady zveřejnily jejich zaměření, jsou i se zdrojem v `tools/sections.json`.

## Běh na pozadí

- Při stání je GPS vypnuté a čeká se na hardwarový pohybový senzor. Po rozjezdu se GPS zapne na 1 měření za sekundu, po 5 minutách stání zase usne.
- Probudí se i připojením nabíječky nebo autorádia přes Bluetooth.
- Když GPS vypadne (tunel), aplikace až 90 s odhaduje polohu z poslední rychlosti podél známé silnice, mimo ni až 30 s rovně.
- Po restartu telefonu se hlídání spustí samo, i když telefon ještě nikdo neodemkl.
- Kamera se vypne, když se telefon přehřívá.
- Každé varování má vlastní zvuk: radar pípne dvakrát, hlídka houká jako siréna, úsek stoupá, rychlá jízda pípá rychle a vysoko. U dopravy řekne hlas jen vzdálenost. V nastavení si u každého druhu zvolíte hlas, pípnutí, jen kartu, nebo vypnuto.
- Zvuk má tři režimy: hlas, jen pípání, ticho. Při hovoru jen pípá. Do autorádia přes Bluetooth pošle nejdřív půl sekundy ticha, aby nespolklo začátek. V tichu varuje obrazovka a oznámení. Hlasitost jde snížit.
- Radar se známým limitem může mlčet, dokud limit dodržujete. Kamery na semaforech a měřené úseky jdou vypnout.
- Když radar na místě není, klepněte na „Není tu“. Tlačítko se ukáže 300 m před ním a zůstane 20 sekund. Skrytá místa jde v nastavení vrátit.
- Po zaparkování zapíše do událostí délku a čas jízdy, bez míst a bez rychlosti.
- Hlídání jde zapnout i vypnout dlaždicí v rychlém nastavení telefonu.
- Vlastní radary a skrytá místa jde uložit do souboru a načíst v jiném telefonu. Soubor obsahuje jejich polohu.
- První varování přijde podle rychlosti, nebo vždy 300, 500, 700 či 1000 m předem.
- Obrazovka se umí sama rozsvítit a ukázat mapu, buď při varování, nebo na celou jízdu. Bez rootu k tomu potřebuje povolení zobrazovat se přes ostatní aplikace. Bez nabíječky zhasne, když auto minutu stojí, a po rozjezdu se zase rozsvítí.

## Mapa a internet

Silnice a obce Česka jsou přímo v telefonu, mapa proto funguje bez internetu a nikdo nevidí, kudy jedete. Mezi měřeními GPS se posouvá plynule (30 snímků za sekundu, při stání se nepřekresluje). Měřítko se mění podle rychlosti a dvěma prsty.

Panel s rychlostí roztáhnete tažením okraje, okno dashcamu přesunete prstem a zvětšíte dvěma prsty nebo za roh. V nastavení „Velikosti a rozložení“ je velikost panelu, ikon a silnic, dohled mapy, strana panelu, krytí okna, celá obrazovka a co všechno se na mapě ukáže.

V nastavení jde zvolit zobrazení na výšku nebo na šířku, světlá mapa nebo barvy podle slunce, sever nahoře a podrobný podklad s lesy a vodou. Podklad se stahuje z `tile.openstreetmap.org`, takže ten server vidí, kudy jedete. V cizině se použije vždy, protože tam aplikace vlastní silnice nemá.

Radary z databáze, dashcam i čtení cedulí fungují bez internetu. Pro podklad mapy a aktualizace stačí hotspot z jiného telefonu: připojte ho jednou, potom se telefon připojuje sám.

Monitor mód zabere celý Wi‑Fi čip, takže s Wi‑Fi hotspotem současně běžet nemůže. Hotspot má přednost: monitor mód se spustí, až když je telefon za jízdy minutu bez Wi‑Fi, a běží do zaparkování. S telefonem propojeným přes hotspot čeká 5 minut a po každých 2 minutách Wi‑Fi zase na 5 minut pustí, aby se dash telefon mohl k hotspotu vrátit.

S druhým Wi‑Fi čipem, tedy USB adaptérem přes OTG, běží monitor mód na něm a vestavěný čip zůstane na hotspotu. Aplikace ho najde sama, jádro telefonu ale musí mít jeho ovladač s monitor módem. Rozhraní `wlan1` bez adaptéru patří stejnému čipu jako `wlan0` a nic navíc neslyší. Do ladicího záznamu se vypíše, které rozhraní patří kterému čipu. S adaptérem to zatím není vyzkoušené.

Běžné hledání Wi‑Fi běží i na hotspotu. S rootem po malých skupinách kanálů, takže spojení nepřeruší: tři nejdůležitější kanály každé 2 s, všechny ostatní postupně do 22 s. Na rozdíl od monitor módu slyší jen zařízení, která vysílají vlastní síť. Kdo chce monitor mód a internet naráz, sdílí internet z hlavního telefonu přes Bluetooth.

### S rootem (Magisk)

Přepínač „Využít root“:

- nainstaluje hlídací skript `/data/adb/service.d/radar-watch.sh`, který aplikaci do 30 s oživí i po vynuceném ukončení,
- udělí oprávnění a výjimku z úspory baterie,
- hledá Wi‑Fi každé 2 s, i když je telefon připojený k hotspotu (bez rootu Android dovolí 4 hledání za 2 minuty),
- umožní kameře běžet i po startu z pozadí,
- zapne polohu jedním klepnutím,
- volitelně zachytává veškerý provoz Wi‑Fi v monitor módu. Jen za jízdy a telefon je při tom odpojený od Wi‑Fi. Vyzkoušeno na POCO F1.

Pokud se Magisk nezeptá, povolte aplikaci ručně v záložce Superuser. Vypnutí přepínače skript i výjimku odstraní.

### Zapnutí vybitého telefonu nabíječkou (POCO F1)

`tools/autoboot/install.sh` přidá do systému LineageOS (sestavení userdebug) malou službu. Vypnutý telefon na nabíječce počká na 2 % baterie a sám spustí Android. S volbou „Celou jízdu“ se otevře i aplikace a dashcam nahrává bez odemčení telefonu. Aktualizaci LineageOS služba přežije díky skriptu v `addon.d`, což není vyzkoušené.

Telefon se zapne při každém nabíjení, i když ho vypnete sami. Službu odstraní `tools/autoboot/install.sh remove`.

## Dva telefony

Stejnou aplikaci nainstalujte i do hlavního telefonu. Ten pak ukazuje mapu a radary z dash telefonu a může ho celý ovládat.

Telefony se spojí přes hotspot ovládacího telefonu, takže jeho Bluetooth zůstane volné pro rádio v autě:

1. V ovládacím telefonu zvolte Nastavení, Propojení telefonů, „Tímhle budu ovládat“. Ukáže se kód.
2. V dash telefonu zvolte „Tohle je dash telefon“ a kód opište.
3. Dash telefon jednou připojte k hotspotu ovládacího telefonu. Pak se připojuje sám a bere si z něj internet pro aktualizace i hlídky.
4. Ať se hotspot zapíná sám (Samsung): Režimy a rutiny, nová rutina. Když: přijaté oznámení z Radar Watch s textem „Dash telefon je v dosahu“. Pak: zapnout Mobilní hotspot. Jako podmínku jde použít i připojení k rádiu přes Bluetooth. Vypínání nastavíte u hotspotu volbou, že se má vypnout, když není nic připojené.

Všechny zvuky hraje dash telefon ze svého reproduktoru, i kdyby k němu bylo připojené rádio nebo sluchátka. Ovládací telefon zůstává potichu.

Hotspot aplikace sama zapnout nesmí, Android to dovoluje jen systému. Dash telefon proto za jízdy vysílá krátký signál Bluetooth LE a ovládací telefon podle něj ukáže oznámení. Nic se nepáruje ani nepřipojuje a vysílané bajty se každou hodinu mění, cizí telefon z nich nic nepozná.

Spojení je šifrované klíčem z kódu, funguje proto bezpečně i na hotspotu bez hesla. Heslo přesto nechte zapnuté, jinak vám cizí lidé budou brát data. Obě aplikace musí mít verzi 1.4.2 nebo novější. Propojení přes Bluetooth zůstává jako druhá možnost.

Oprávnění a root jdou nastavit jen přímo v dash telefonu.

## Aktualizace aplikace

Aplikace se dvakrát denně zeptá GitHubu na nové vydání, stáhne ho (asi 40 MB, mimo roaming) a ověří kontrolní součet. Instaluje až po zaparkování, nikdy za jízdy. Android přijme jen soubor se stejným podpisem, nastavení, vlastní radary i propojení telefonů proto zůstanou.

| Telefon | Instalace |
|---|---|
| S rootem | Sama |
| Bez rootu, Android 12 a novější | Sama, když aplikaci povolíte instalovat aktualizace. S dashcamem nebo čtením cedulí čeká na klepnutí, protože po instalaci na pozadí by Android nevrátil kameru |
| Starší Android bez rootu | Klepnutím |

Dash telefon a ovládací telefon se aktualizují každý zvlášť a s různými verzemi si rozumí. Automatika začíná verzí 1.3.0, tu je potřeba do obou telefonů nainstalovat ručně.

## Dashcam

Volitelná, výchozí stav vypnuto. Po zapnutí se o nic nestaráte:

- Nahrávání začne s jízdou a skončí po zaparkování. V telefonu zůstávají jen poslední 1, 3 nebo 5 minut.
- Náraz (akcelerometr) nebo prudké brzdění (GPS) uloží buffer i dalších 15 sekund. Když telefon mezitím spadne, uloží se video při další jízdě.
- Kdykoli jde video uložit: tlačítko v aplikaci nabídne poslední 1, 3 nebo 5 minut podle délky bufferu, tlačítko v oznámení uloží celý buffer.
- Obraz je 1080p, 30 snímků za sekundu, H.264 z hardwarového enkodéru. Zvuk je volitelný.
- Video leží v `Filmy/RadarWatch`. Od Androidu 11 je vedle něj soubor `.srt` s časem, rychlostí a polohou, přehrávač ho ukáže jako titulky.
- Obraz se otočí podle toho, jak telefon drží v držáku. Ostření je pevně na dálku, aby kamera neostřila na nečistoty na skle.
- Při přehřátí nebo když zbývá méně než 1,5 GB místa se nahrávání zastaví a aplikace to oznámí. Uložená videa sama nemaže.

Buffer tvoří 10sekundové soubory dělené na klíčovém snímku, takže mezi nimi nechybí obraz a při pádu telefonu se ztratí nejvýš posledních 10 sekund. Citlivost na náraz není vyzkoušená na skutečné nehodě. Čtení cedulí běží zároveň, ale bez dvojnásobného přiblížení, takže cedule přečte až zblízka.

Bez rootu Android po restartu telefonu nepustí ke kameře aplikaci, kterou nikdo neotevřel. Radar Watch na to upozorní.

S rootem nahrává hned po startu, i když telefon ještě nikdo neodemkl. Buffer proto leží v úložišti, které nechrání zámek obrazovky. Video uložené před prvním odemčením se v galerii objeví až po něm.

## Data

| Zdroj | Licence | Obnova |
|---|---|---|
| [OpenStreetMap](https://www.openstreetmap.org/copyright), výtah z [Geofabrik](https://download.geofabrik.de/) | ODbL | Kamery celého světa připraví denně workflow [world.yml](.github/workflows/world.yml) po čtvercích 5° do větve `data`, telefon stahuje jen čtverce kolem sebe |
| [MapAtlas Camera Index](https://mapatlas.eu/camera-index) | CC BY 4.0 | Týdně soubor země, ve které jste. Snímek je z května 2024. Limity v USA a Británii jsou v něm v mílích, aplikace je převádí |
| [Natural Earth](https://www.naturalearthdata.com/) | Volné dílo | Hranice zemí v `countries.txt`, zemi tak aplikace pozná i bez SIM karty |
| [Město Most](https://opendata.mesto-most.cz/) | CC0 | Týdně |

Silnice s limity vyrábí `tools/make_limits.py` a obce `tools/make_places.py` ze stejného výtahu z Geofabriku, platí pro ně ODbL.

Trasy pro test (`routes.txt.gz`) jsou odvozené z OpenStreetMap a platí pro ně ODbL.

Směr měření v datech není spolehlivý: `facingDeg` z MapAtlas souhlasí se směrem jízdy asi v polovině případů a `direction` v OSM je zhruba u pětiny kamer obrácený (ověřeno proti relacím `enforcement`). Aplikace ho proto bere jen jako osu silnice a varuje v obou směrech. Přesný směr používá jen u relací.

## Právo

V Česku jsou upozornění podle databáze povolená, zakázané jsou rušičky (antiradary). V Německu, Švýcarsku a Francii platí omezení nebo zákaz, aplikace na ně po přihlášení do tamní sítě upozorní, ale nevypne se.

## Licence

Kód je pod [GPL-3.0](LICENSE): používejte ho, upravujte a šiřte, svou verzi ale nechte otevřenou pod stejnou licencí. [Výjimka](LICENSE-EXCEPTION.md) dovoluje vydat ji společně s uzavřenou knihovnou Google ML Kit, která čte cedule. Přibalená data o radarech a mapa mají vlastní licence podle tabulky výše.

## Sestavení

Potřebuje JDK 17 a Android SDK 34.

```bash
./gradlew testFullDebugUnitTest assembleRelease
```

Na Windows ve WSL: `bash tools/build-wsl.sh testFullDebugUnitTest assembleRelease`, APK skončí v `out/`.

Testy na telefonu: `./gradlew connectedFullDebugAndroidTest`. Simulovaná jízda kolem skutečného místa (číslo je ID relace v OpenStreetMap):

```bash
python tools/simulate_drive.py 3367241 95
```

Nové vydání: zvyšte `versionCode` a `versionName`, commitněte, pushněte a v Git Bashi spusťte `bash tools/release.sh "Co je nového"`. Skript odmítne APK podepsané jiným klíčem.

Hlasové nahrávky vyrábí `tools/make_voice.py` hlasem [Piper cs_CZ jirka](https://huggingface.co/rhasspy/piper-voices/tree/main/cs/cs_CZ/jirka/medium) (dataset CC0).
