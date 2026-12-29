# GW15K-ET – Android aplikace pro střídač GoodWe 15 kW

Nativní Android aplikace (Kotlin + Jetpack Compose) pro lokální sledování a ovládání hybridního střídače **GoodWe GW15K-ET (15 kW)** přímo přes domácí síť (Wi-Fi / Wi-Fi+LAN dongle, UDP port `8899`) bez závislosti na cloudu SEMS.

## Stažení aplikace (APK)

- **Nejnovější verze (přímé stažení APK):**
  [Stáhnout gw15k-et-latest.apk](https://github.com/martinxsin/gw15k-et/releases/latest/download/gw15k-et-latest.apk)
- **Přehled všech verzí a novinek:**
  [GitHub Releases](https://github.com/martinxsin/gw15k-et/releases)

Po instalaci umí aplikace **sama kontrolovat, stahovat a instalovat nové verze** přímo z GitHub Releases (v záložce **Nastavení → Aktualizace aplikace** i automatickým upozorněním na **Přehledu**).

## Hlavní funkce

- **Automatické noční dobíjení (Eco Mode v paměti střídače)**
  - Nastavení až **4 nezávislých časových oken** (čas začátku a konce, dny v týdnu, nabíjení/vybíjení, výkon v % i kW, cílové % nabití baterie SoC).
  - Plná podpora **platformy 745 (GW15K-ET)** včetně globálního Eco spínače (registr `47612`), 10× škálování výkonu, měsíců (`0x0FFF`) a kontroly/synchronizace hodin střídače (registr `45200`).
  - Nabíjení se v noci samo spustí i ukončí **i když je telefon vypnutý nebo mimo domácí Wi-Fi**.
  - Rychlé zastavení právě běžícího plánu jedním klepnutím přímo z Přehledu.
- **Aktuální stav střídače v reálném čase**
  - Baterie: `% SoC`, nabíjecí/vybíjecí výkon (W/kW), **odhad doby nabití do cílové úrovně i výdrže při vybíjení**, napětí článků BMS (`min/max`, `Δ mV`), napětí, proud, teplota, SOH %.
  - FVE panely (celkový výkon i rozpis stringů PV1–PV3), síť (odběr/dodávka + napětí fází), spotřeba domu a záloha (EPS), denní statistiky (kWh).
- **Předpověď výroby FVE (Open-Meteo)**
  - Odhad dnešní a zítřejší výroby (kWh) podle vaší obce/města, výkonu panelů (`kWp`) a sklonu střechy + chytré doporučení nočního nabití.
- **Grafy a denní historie**
  - Průběh nabití baterie (`SoC %`), výkonů během dne (`FVE`, `Dům`, `Baterie`, `Síť`) a hodinová předpověď FVE, včetně lehkého ukládání na pozadí na domácí Wi-Fi.
- **Ruční zapnutí a vypnutí nabíjení + Ochrana baterie (Min. SoC)**
  - Okamžité nabíjení přes registry Fast Charging (`47545/47546/47603`) bez přepsání uložených nočních plánů.
- **Automatické vyhledání střídače v síti, Demo režim, Tmavý/Světlý vzhled a Aktualizace přímo v aplikaci**

## Instalace na Android

1. Klepněte na odkaz **[Stáhnout gw15k-et-latest.apk](https://github.com/martinxsin/gw15k-et/releases/latest/download/gw15k-et-latest.apk)** (nebo vyberte konkrétní verzi v [Releases](https://github.com/martinxsin/gw15k-et/releases)).
2. Otevřete stažený soubor `.apk` v telefonu (v případě výzvy povolte *Instalaci neznámých aplikací*).
3. Po spuštění je zapnutý **Demo režim**. Pro připojení ke střídači přejděte do **Nastavení** a klepněte na **Vyhledat střídač v Wi-Fi síti**.

## Sestavení ze zdrojového kódu

```bash
./gradlew testDebugUnitTest
./gradlew assembleRelease
```

Výsledné podepsané APK najdete v `app/build/outputs/apk/release/app-release.apk`. Při každém pushnutí na `main` nebo tagu `v*` GitHub Actions automaticky spustí testy, sestaví podepsané APK a zveřejní ho v [GitHub Releases](https://github.com/martinxsin/gw15k-et/releases).
