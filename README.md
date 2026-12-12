# GW15K-ET – Android aplikace pro střídač GoodWe 15 kW

Nativní Android aplikace (Kotlin + Jetpack Compose) pro lokální sledování a ovládání hybridního střídače **GoodWe GW15K-ET (15 kW)** přímo přes domácí síť (Wi-Fi / Wi-Fi+LAN dongle, UDP port `8899`) bez závislosti na cloudu SEMS.

## Hlavní funkce

- **Automatické noční dobíjení (Eco Mode v paměti střídače)**
  - Nastavení až **4 nezávislých časových oken** (čas začátku a konce, dny v týdnu, nabíjení/vybíjení, výkon v % i kW, cílové % nabití baterie SoC).
  - Rozvrh se zapisuje přímo do Modbus registrů střídače (**Eco Mode V2** s automatickou detekcí **platformy 745 / GW15K-ET**, případně fallback na Eco Mode V1).
  - Nabíjení se v noci samo spustí i ukončí **i když je telefon vypnutý nebo mimo domácí Wi-Fi**.
  - Chytrá pomoc při nastavení času přes půlnoc (např. `22:00–06:00`) – jedním klepnutím rozdělí plán do 2 slotů (`22:00–23:59` + `00:00–06:00`).
- **Aktuální stav střídače v reálném čase**
  - Baterie: `% SoC`, nabíjecí/vybíjecí výkon (W/kW), napětí (V), proud (A), teplota (°C), SOH %, stav BMS.
  - FVE panely (celkový výkon i rozpis stringů PV1–PV3), síť (odběr/dodávka + napětí fází), spotřeba domu a záloha (EPS), denní statistiky (kWh).
- **Ruční zapnutí a vypnutí nabíjení**
  - Okamžité spuštění nabíjení ze sítě s volbou výkonu (`% / kW`) a cílového nabití (`% SoC`).
  - Na moderním firmware (ARM FW 19+) využívá registry **Fast Charging (`47545/47546/47603`)**, takže **nepřepíše uložené noční plány**. Na starším firmware bezpečně použije fallback přes Eco Charge se zálohou a obnovou slotů.
- **Ochrana baterie proti vybití (DoD / Min. SoC)**
  - Nastavení minimálního nabití baterie pro On-Grid (registr `45356`) i Off-Grid (registr `45358`).
- **Automatické vyhledání střídače v síti**
  - UDP broadcast vyhledání (`WIFIKIT-214028-READ`, port `48899`) pro snadné nalezení IP adresy.
- **Demo režim a Tmavý / Světlý vzhled**
  - Vestavěný živý simulátor GW15K-ET pro vyzkoušení aplikace bez připojení ke střídači.

## Instalace na Android

1. Stáhněte si soubor `app-release.apk` (z GitHub Actions → záložka **Actions** → nejnovější build → **Artifacts**, nebo ze sekce Releases).
2. Otevřete `.apk` v telefonu (v případě výzvy povolte *Instalaci z neznámých zdrojů* pro prohlížeč / správce souborů).
3. Po spuštění je zapnutý **Demo režim**, abyste si mohli aplikaci ihned prohlédnout.
4. Pro připojení k vašemu střídači přejděte do záložky **Nastavení**, připojte telefon k domácí Wi-Fi a klepněte na **Vyhledat střídač v Wi-Fi síti** (nebo zadejte lokální IP adresu střídače, port `8899`).

## Sestavení ze zdrojového kódu

```bash
./gradlew testDebugUnitTest
./gradlew assembleRelease
```

Výsledné APK najdete v `app/build/outputs/apk/release/app-release.apk`.
