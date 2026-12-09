# Avto Dnevnik (Android)

Dnevnik vzdrževanja avtomobila. Vozilo dodate ročno, z VIN številko ali s fotografijo prometnega
dovoljenja. Nato skenirate servisne naloge in račune, aplikacija pa iz njih sestavi zgodovino
(kdaj je bilo kaj zamenjano) in vas opomni na naslednji servis, menjavo pnevmatik, registracijo in zavarovanje.

## Prenos APK

Na telefonu odprite:

**https://github.com/muri26-prog/muri/releases/download/latest/AvtoDnevnik.apk**

Odprite preneseno datoteko in dovolite "Namestitev neznanih aplikacij" za brskalnik.
APK je podpisan s stalnim ključem (`signing/`), zato se nova različica namesti čez staro in podatki ostanejo.
Geslo ključa je v GitHub skrivnosti `SIGNING_PASSWORD`; brez nje CI podpiše z naključnim ključem.

## Kaj zna

| Funkcija | Kako | Potreben ključ |
|---|---|---|
| Vnos vozila | Ročno | Ne |
| Preverjanje VIN (proizvajalec, država, verjetni letnik, kontrolna številka) | Brez povezave | Ne |
| Model in generacija iz VIN za VW, Audi, Škoda, Seat in Mercedes-Benz (npr. "Golf VII (5G)", "C-razred (204)") | Brez povezave, tabela kod proizvajalca | Ne |
| Model, motor, menjalnik iz VIN za vozila z ameriškega trga | Spletna baza NHTSA vPIC | Ne |
| Odpoklici in tovarniške akcije za model | Spletna baza NHTSA (ZDA), samodejno ob shranjevanju vozila | Ne |
| Znane težave po kilometrih (pritožbe lastnikov, združene po okvari, z razponom km) | Spletna baza NHTSA (ZDA) | Ne |
| Znane težave iz evropskih forumov, TÜV, ADAC, KBA in Safety Gate | Povezave za brskalnik (brezplačno) ali povzetek s Claude/ChatGPT | Ne / API ključ |
| Opomnik, ko vozilo doseže km, pri katerih se znana težava pogosto pojavi; obvestilo ob novem odpoklicu | Lokalno | Ne |
| Model, motor, menjalnik iz VIN | Claude s spletnim iskanjem | Anthropic API |
| Branje prometnega dovoljenja / VIN tablice / števca km s fotografije, brezplačno | Prepoznava besedila na telefonu (ML Kit) + pravila, nato spletna baza NHTSA | Ne |
| Branje prometnega dovoljenja / VIN tablice / števca km s fotografije, natančneje | Claude ali ChatGPT | API ključ |
| Branje servisnega naloga (foto ali PDF), brezplačno: datum, km, znesek, dela po ključnih besedah | Na telefonu (ML Kit) | Ne |
| Branje servisnega naloga, računa, vulkanizerja, tehničnega pregleda, natančno (dela, cene, priporočila) | Claude ali ChatGPT | API ključ |
| Zgodovina po vozilu, filter po vrsti dela, stroški | Lokalno | Ne |
| Servisni intervali proizvajalca za točen model in motor (jermen/veriga, LongLife ...) | Claude s spletnim iskanjem | Anthropic API |
| Opomniki: intervali po km in času, naslednji servis z naloga, registracija, zavarovanje, sezonska menjava pnevmatik, priporočila servisa | Lokalno, dnevno obvestilo | Ne |
| Dodaj opomnik v koledar | Koledar telefona | Ne |
| Varnostna kopija (JSON izvoz/uvoz) | Lokalno | Ne |

## Uporaba

1. **Dodaj vozilo**: slikajte prometno dovoljenje (ali VIN tablico) in tapnite *Preberi podatke s Claude*,
   ali vpišite VIN in tapnite *Dekodiraj*. Preverite polja in shranite.
2. **Nov vnos → Skeniraj servisni nalog / račun**: slikajte vse strani ali izberite PDF, tapnite
   *Preberi s Claude*. Preverite prebrane podatke (datum, km, dela, priporočila) in shranite.
3. Zavihek **Opomniki** pokaže, kaj je zapadlo ali kmalu na vrsti. Kilometre posodabljajte ročno,
   iz zapisov pa aplikacija oceni vašo letno kilometrino in napove datum, ko bo dosežen km-interval.
4. **Podatki → Raziskaj s Claude**: poišče intervale proizvajalca za vaš model. Ročno nastavljeni
   intervali imajo vedno prednost.

## Kako se izračunajo opomniki

- Za vsako vrsto dela (olje, filtri, zobati jermen, zavorna tekočina ...) se vzame zadnji zapis in
  interval (km ali meseci, kar nastopi prej). Status: *Zapadlo*, *Kmalu* (privzeto 30 dni / 1.500 km),
  *Preveri*, *V redu*, *Ni podatka*.
- Če dela ni v zgodovini, vozilo pa je že čez interval (po km ali starosti), je status *Preveri*.
- Pnevmatike (Slovenija): zimska oprema je obvezna od 15. 11. do 15. 3. (v zimskih razmerah).
  Opomnik za zimske od 15. 10., za letne od 15. 3. Za celoletne pnevmatike ga izklopite pri vozilu.
- Registracija in zavarovanje: opomnik pred datumom, ki ga vpišete (ali ga Claude prebere s prometnega).

## Zasebnost in stroški

- Vsi podatki in skenirane strani so samo na telefonu (zasebni prostor aplikacije, brez varnostne kopije Android).
- Slike dokumentov se pošljejo Anthropicu samo, ko tapnete *Preberi s Claude*.
- Stroški Claude gredo na vaš Anthropic račun. Nastavite omejitev porabe v Anthropic Console in uporabite ločen ključ.

## Omejitve

- Claude lahko napačno prebere slabo sliko: vedno preverite podatke pred shranjevanjem.
- Splošni privzeti intervali niso podatki proizvajalca. Za pravilne opomnike zaženite raziskavo ali jih vpišite ročno.
- Izvoz JSON ne vsebuje skeniranih slik.
- Kilometrina je ocena; za točne opomnike po km občasno vpišite stanje števca.
- Brezplačni viri odpoklicev in pritožb (NHTSA) pokrivajo ameriški trg. Modeli, ki tam niso bili prodajani
  (Škoda, Renault, Peugeot, Opel, Dacia ...), nimajo podatkov; evropske različice imajo lahko druge motorje in akcije.
  Odpoklic za konkretno vozilo vedno potrdi pooblaščeni servis po VIN.
- Km iz pritožb so prebrani iz besedila lastnikov (milje pretvorjene v km), zato so razponi okvirni.
- Evropski forumi, KBA in EU Safety Gate nimajo odprtega API-ja: aplikacija odpre iskanje v brskalniku, samodejni povzetek pa zahteva API ključ.
- Oznaka motorja pri evropskih vozilih ni zapisana v VIN.

## Struktura

```
carcore/   Čisti Kotlin/JVM (testi brez Androida)
  Model.kt      Vozilo, zapis, dela, kategorije in privzeti intervali
  Vin.kt        Dekodiranje VIN brez povezave (tudi kode modelov VW/Audi/Škoda/Seat/Mercedes)
  Vpic.kt       Brezplačna spletna baza VIN (NHTSA vPIC)
  Nhtsa.kt      Odpoklici in pritožbe lastnikov (NHTSA), združevanje v znane težave po km
  SafetyLinks.kt Iskanja po forumih, KBA, Safety Gate, TÜV, ADAC
  Reminders.kt  Izračun opomnikov in ocena kilometrov
  CarAi.kt      Claude: branje dokumentov, VIN, raziskava intervalov
carlog/    Android aplikacija (Jetpack Compose)
  storage/      JSON datoteka, skenirane strani, nastavitve
  notify/       Dnevni WorkManager pregled in obvestila
  ui/           Zasloni in ViewModel
```

Lokalni zagon testov jedra: `./gradlew :carcore:test`
