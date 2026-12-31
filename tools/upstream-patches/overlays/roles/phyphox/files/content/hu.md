# A telefonod egy fizikai labor

A phyphox a telefon érzékelőivel méri a körülötted lévő világot: gyorsulást, forgást, mágneses teret, fényt, légnyomást, hangot és helyet. Élő grafikonokat mutat, az adatokat pedig exportálhatod. Tanárok, diákok és barkácsolók kísérletekhez használják, a Code on the Go fejlesztői pedig megnézhetik vele, mit jeleznek egy telefon érzékelői.

A phyphoxot az RWTH Aachen Egyetem készíti. Szabad, nyílt forráskódú szoftver (GPL-3.0). Internet nélkül is működik.

## Amire szükséged van

- Androidos telefon vagy táblagép. A phyphox csak azokat a kísérleteket mutatja, amelyekre a telefonod érzékelői képesek.
- Körülbelül {{apk_size}} szabad hely a telepítőnek.

## A phyphox telepítése

1. Koppints lent a **phyphox letöltése** gombra. A phyphox-{{version}}.apk fájl a Letöltések mappába kerül.
2. Nyisd meg a fájlt. Ha a telefon kéri, engedélyezd az ebből a forrásból származó alkalmazásokat, majd koppints a **Telepítés** gombra.

> Ha már van a telefonodon phyphox a Google Playről, előbb távolítsd el: ennek a példánynak más az aláírása, ezért nem cserélheti le azt. Eltávolítás előtt exportáld a mentett kísérleteidet.

## A phyphox használata

1. Nyisd meg a phyphoxot, és válassz egy kísérletet, például a gravitáció nélküli gyorsulást vagy a hang-oszcilloszkópot.
2. A mérés indításához koppints a lejátszás gombra. A leállításhoz koppints rá újra.
3. Lapozz a fülek között a grafikonok, értékek és egyszerű nézetek megtekintéséhez.
4. Az adatok mentéséhez nyisd meg a menüt, és válaszd az adatok exportálását (CSV vagy Excel).
5. Ha számítógépen szeretnéd látni a kísérletet, a menüben kapcsold be a távoli hozzáférést. Ezután írd be a phyphox által mutatott címet egy ugyanazon a hálózaton lévő eszköz böngészőjébe.

## Letöltés

<div class="download-button-wrapper">
  <a href="{{apk}}" class="download-button" download>phyphox {{version}} letöltése ({{apk_size}})</a>
</div>

Ez a példány az F-Droidtól származik, amely a forráskódból készíti el és aláírja a phyphoxot.

- [A verzió forráskódja]({{source}}) ({{source_size}})

## Gyakran ismételt kérdések

<details>
<summary>Mi a phyphox?</summary>

A phyphox az RWTH Aachen Egyetem alkalmazása, amely fizikai laborrá alakítja a telefont. Kiolvassa a telefon érzékelőit, és élő grafikonokon és értékekként mutatja az adatokat. Szabad, nyílt forráskódú szoftver (GPL-3.0).

</details>

<details>
<summary>Mely eszközök használhatják az ebben a dobozban lévő phyphoxot?</summary>

Androidos telefonok és táblagépek. Ez a doboz csak az androidos alkalmazást kínálja. iPhone vagy iPad készülékre a phyphoxot az App Store-ból töltsd le (internet kell hozzá).

</details>

<details>
<summary>A telefon nem telepíti a fájlt. Mit tehetek?</summary>

- Amikor a telefon kéri, engedélyezd az alkalmazásokat abból a böngészőből vagy Fájlok alkalmazásból, amely megnyitotta a fájlt (Beállítások, "Ismeretlen alkalmazások telepítése").
- Ha már van a telefonon phyphox a Google Playről, előbb távolítsd el. Ennek a példánynak más az aláírása, ezért nem cserélheti le azt. Eltávolítás előtt exportáld a mentett kísérleteidet.
- Ellenőrizd, hogy a letöltés befejeződött-e, majd nyisd meg újra a fájlt.

</details>

<details>
<summary>Kell internet a phyphox használatához?</summary>

Nem. A kísérletek internet nélkül futnak a telefonon. A távoli hozzáféréshez csak egy közös hálózat kell a telefon és a másik eszköz között, internet nem.

</details>

<details>
<summary>Miért nem tudok használni egy kísérletet a telefonomon?</summary>

Minden kísérlethez kell egy érzékelő, és a telefonokban különböző érzékelők vannak. Sok telefonban például nincs légnyomás-érzékelő. Ha a telefonodban nincs érzékelő egy kísérlethez, azt a kísérletet ezen a telefonon nem használhatod. Egy másik telefonban lehet ilyen érzékelő.

</details>

<details>
<summary>Menthetem és exportálhatom a méréseimet?</summary>

Igen. Nyisd meg a kísérlet menüjét, és válaszd az **adatok exportálását**. Kiválaszthatod a fájlformátumot (például CSV vagy Excel), majd mentheted vagy megoszthatod a fájlt.

</details>

<details>
<summary>Láthatom a mérést egy másik eszközön?</summary>

Igen. Nyisd meg a kísérlet menüjét, és kapcsold be a **távoli hozzáférést**. A phyphox megmutat egy címet. Írd be ezt a címet egy ugyanazon a hálózaton lévő számítógép, táblagép vagy telefon böngészőjébe. Ez az eszköz ezután mutatja a grafikonokat, és el tudja indítani és le tudja állítani a mérést.

</details>

<details>
<summary>Ingyenes a phyphox, és hol a forráskódja?</summary>

Igen, a phyphox ingyenes. Nyílt forráskódú szoftver GPL-3.0 licenc alatt. Ennek a verziónak a forráskódja ezen az oldalon van: [A verzió forráskódja]({{source}}).

</details>

További kérdések és válaszok (internet kell hozzá): [phyphox.org/faq](https://phyphox.org/faq/)

## További információ

- [Mellékelt dokumentáció](docs/)
- Dokumentáció fejlesztőknek (internet kell hozzá): [phyphox.org/docs](https://phyphox.org/docs/)
- A phyphox weboldala (internet kell hozzá): [phyphox.org](https://phyphox.org/)
