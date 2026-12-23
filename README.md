# TreinWear

**Je treinreis op je pols.** TreinWear is een zelfstandige Wear OS-app waarmee je snel Belgische treinverbindingen opzoekt, zonder je telefoon boven te halen.

> TreinWear is een persoonlijk, onafhankelijk project. De app is niet verbonden met, goedgekeurd door of ondersteund door NMBS/SNCB.

## Functies

**Reizen plannen**
- Verbindingen op vertrek- of aankomsttijd
- Vertragingen, afgeschafte treinen en spoorwijzigingen
- Overstappen en overstaptijd
- Aantal tussenstops, volledig traject en treinsamenstelling
- Hogesnelheidstreinen (ICE, TGV, Thalys, Eurostar) worden niet getoond

**Snel bedienen**
- Favoriete stations: sleep het ene naar het andere om meteen te zoeken
- Recente en drukke stations bij de hand
- Vegen naar rechts om terug te gaan

**Onderweg**
- De resultaten vernieuwen elke minuut
- Bij een slechte verbinding toont de app eerder bewaarde informatie, met het tijdstip erbij

## Vereisten

- Een smartwatch met Wear OS (Android 7.1 of nieuwer)
- Een internetverbinding

## Installatie

1. Start op GitHub onder **Actions** de workflow **Build APK** (die start ook bij elke push).
2. Download het artefact **TreinWear** en pak `app-debug.apk` uit.
3. Zet op je horloge de ontwikkelaarsopties en (draadloze) foutopsporing aan.
4. Verbind met `adb` en installeer:

```
adb install -r app-debug.apk
```

## Privacy

- Geen account, advertenties of analytics.
- Favorieten en recente stations worden op het horloge bewaard.
- Voor een zoekopdracht gaan de gekozen stations, het tijdstip en de appnaam naar iRail.
- De lijst met stationsgegevens wordt van GitHub opgehaald.
- Zoals bij elke internetverbinding zien die diensten je IP-adres.

## Gegevensbron

Dienstregeling en realtime informatie komen van [iRail](https://api.irail.be), een onafhankelijk open project. De informatie kan onvolledig of verouderd zijn. Controleer bij twijfel de officiële borden of de NMBS-app.

## Licentie

## Licentie

TreinWear is open-sourcesoftware en wordt uitgebracht onder de **GNU General Public License v3.0 (GPL-3.0)**.

Je mag de software vrij gebruiken, bestuderen, aanpassen en verspreiden, zolang je de voorwaarden van de GPL-3.0 respecteert.

Zie [LICENSE](LICENSE) voor de volledige licentievoorwaarden.

NMBS, SNCB en andere merknamen zijn eigendom van hun respectieve eigenaars.
