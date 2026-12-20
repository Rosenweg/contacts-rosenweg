<p align="center"><img src="assets/logo/rosenweg-kontakte-512.png" width="96" alt="Logo"></p>
<h1 align="center">Rosenweg Kontakte</h1>
<p align="center">Adressbuch für die Rosenweg-Smartphones – mit dem Telefonbuch der Siedlung.</p>
<p align="center"><a href="https://www.rosenweg4303.ch/apps">Herunterladen</a> · <a href="docs/anleitung.md">Anleitung</a></p>

## Inhalt

- [Überblick](#überblick)
- [Plattformen](#plattformen)
- [Anmeldung](#anmeldung)
- [Rechte und Gruppen](#rechte-und-gruppen)
- [Bedienung](#bedienung)
- [Geteilte Rosenweg-Telefone](#geteilte-rosenweg-telefone)
- [Installation und Updates](#installation-und-updates)
- [Aufbau](#aufbau)
- [Bauen](#bauen)
- [CI und Release](#ci-und-release)
- [Konfiguration](#konfiguration)
- [Zweige](#zweige)
- [Herkunft und Lizenz](#herkunft-und-lizenz)

## Überblick

Adressbuch für die Smartphones der Siedlung Rosenweg in Kaiseraugst. Funktional ist es Kontakte von Fossify; angepasst sind Name, Paketname, das Rosenweg-Logo und das Verhalten auf den geteilten Rosenweg-Telefonen.

Was die App kann:

- **Kontakte:** anzeigen, suchen, anlegen, bearbeiten; Favoriten und Gruppen.
- **Telefonbuch der Siedlung:** auf geteilten Telefonen legt Rosenweg Gerät es als eigenes Konto im Android-Adressbuch an; die App zeigt es wie andere Kontakte.
- **Einstellungen pro Person:** auf geteilten Telefonen gehören sie der angemeldeten Person.
- **Rosenweg-Nextcloud:** die eigenen Adressbücher direkt per CardDAV, Änderungen gehen zurück (PR #7).
- **Rosenweg Updater:** hält auf dem eigenen Handy alle Rosenweg-Apps aktuell.

## Plattformen

| Plattform | Stand |
|---|---|
| Android | ja, APK auf [rosenweg4303.ch/apps](https://www.rosenweg4303.ch/apps) |
| Geteilte Rosenweg-Telefone | ja, über den App-Katalog auf /smartphones |
| iOS, Desktop | nein (Android-App aus dem Fossify-Projekt) |

Nicht im Play Store und nicht auf F-Droid.

## Anmeldung

Die App braucht eine Anmeldung; ohne Anmeldung ist sie nicht nutzbar.

| Wo | Wie |
|---|---|
| Eigenes Handy | Beim Öffnen kommt der gemeinsame Anmeldeschirm aus [commons-rosenweg](https://github.com/Rosenweg/commons-rosenweg) (sieht aus wie der Sperrbildschirm der geteilten Telefone): **Rosenweg-Karte** hinten ans Telefon halten (NFC) oder **„Mit Rosenweg-Konto anmelden“** im Browser. Kein PIN. |
| Geteilte Rosenweg-Telefone | Es gilt die Anmeldung von Rosenweg Gerät (Karte am Sperrbildschirm, dort mit PIN). Kein eigener Anmeldeschirm. |

| Regel | Was gilt |
|---|---|
| Sitzung je App | Jede App hat ihre eigene Sitzung; Abmelden betrifft nur diese App. |
| Höchstens 20 Sitzungen | aktive Sitzungen je Person; die Technik sieht und widerruft jede einzeln. |
| Karte entzogen | Die Sitzung endet beim nächsten Erneuern. |
| Was die Anmeldung bringt | Adressbücher der Rosenweg-Nextcloud direkt per CardDAV (Konto „Rosenweg-Nextcloud“); Aufruf über Einstellungen → „Rosenweg-Nextcloud“. Abgemeldet: die Daten verschwinden vom Gerät und bleiben auf dem Server. |

Stand: Anschluss an die Rosenweg-Nextcloud kommt mit PR #7 (Zweig `nextcloud-dav`); der Anmeldeschirm steckt im Modul `cloud` von commons-rosenweg (`RosenwegAnmeldeSchirm`, Server: Rosenweg/Website `api/routes/app-karte.js`).

## Rechte und Gruppen

Die App hat keine eigenen Rollen. Wer sie auf den geteilten Telefonen bekommt, legt der App-Katalog der Telefonanlage fest.

| Wer | darf |
|---|---|
| Technik | legt die App im Katalog auf /smartphones an, wählt die Gruppen, schaltet sie aktiv; kann Apps auf den geteilten Telefonen ausblenden |
| Angemeldete Person in einer der Gruppen des Katalog-Eintrags (leer = alle) | sieht die App auf dem geteilten Telefon; Einstellungen gehören ihr |
| Personen mit Rosenweg-Konto oder Rosenweg-Karte | auf dem eigenen Handy nach der Anmeldung (APK von /apps) |

## Bedienung

| Was | So geht’s |
|---|---|
| Kontakt suchen | Suchfeld oben, oder in der Liste blättern |
| Kontakt anlegen | Plus-Knopf unten rechts |
| Favoriten, Gruppen | Reiter unten |
| Welche Kontaktquellen sichtbar sind | Menü → Filter |

Ausführlich: [docs/anleitung.md](docs/anleitung.md).

## Geteilte Rosenweg-Telefone

Auf den geteilten Telefonen (mit Rosenweg Gerät, Anmeldung per Karte am Sperrbildschirm) arbeitet die App für die Person, die gerade angemeldet ist. Der Weg zur Anlage führt über Rosenweg Gerät; die App selbst braucht dafür kein Netz und sieht kein Token.

| Thema | Verhalten |
|---|---|
| Einstellungen pro Person | Nach dem Anmelden holt die App die Einstellungen der Person von der Telefonanlage; ist die Fassung dort neuer, gilt sie, sonst geht die hiesige hoch. Jede Änderung geht kurz danach hoch. Gerätebezogenes (Pfade, Zähler, Hinweise, PIN) bleibt auf dem Gerät. |
| Telefonbuch der Siedlung | Rosenweg Gerät legt es als eigenes Konto an; die Kontakte-App zeigt es nur an. Kontaktkonten bleiben gerätebezogen und werden nicht mit der Person abgeglichen. |
| Updates | Rosenweg Gerät installiert die App aus dem App-Katalog und hält sie aktuell. |
| Ohne Rosenweg Gerät | die Einstellungen bleiben auf dem Handy. |

Voraussetzung: die Rosenweg-Signatur. Rosenweg Gerät beantwortet Anfragen nur von Apps mit seiner Signatur (`ch.rosenweg4303.permission.ANLAGE`).

## Eigenes Handy: Kontakte nur in der App

Entscheid Stefan 12.12.2026: Auf dem eigenen Handy (ohne Rosenweg Gerät) verbindet sich Rosenweg Kontakte nicht mit dem Telefon.

| Thema | Geteiltes Telefon | Eigenes Handy |
|---|---|---|
| Wo die Nextcloud-Kontakte liegen | Android-Adressbuch, Konto „Rosenweg-Nextcloud“ | nur in der App (Fossifys eigene Datenbank, Quelle „Telefonspeicher, für andere Apps unsichtbar“); **nicht** im Android-Adressbuch |
| Wer sie sieht | alle Apps mit Kontaktrecht | nur Rosenweg-Apps über den Provider der App (Recht `ch.rosenweg4303.permission.KONTAKTE`, nur Rosenweg-Signatur): Rosenweg Telefon, später auch weitere |
| Rechte der App | Kontakte lesen/schreiben, Konten | keine. Rechte aus früheren Versionen gibt die App ab Android 13 selbst zurück |
| Abgleich | `KontakteAbgleich` (cloud) | `SpeicherKontakteAbgleich` (cloud ab 0.16.0) mit `rosenweg/LokalerSpeicher.kt`: Abgleich-Stand in eigenen Tabellen derselben Datenbank, Änderungen per Prüfsumme erkannt |
| Anrufen | Standard-Telefon-App (Rosenweg Telefon) | Wähltastatur von Rosenweg Telefon (sonst die Telefon-App des Handys per „Wählen“, ohne Recht) |
| Sicherung | – | keine Android-/Google-Sicherung (`allowBackup=false`) |

**Umzug beim Update:** Beim ersten Abgleich mit der neuen Fassung lädt die App noch nicht Hochgeladenes aus dem Android-Adressbuch in die Nextcloud (solange sie die Rechte hat), entfernt dann das Konto „Rosenweg-Nextcloud“ samt Kontakten aus Android und holt alles neu in die eigene Ablage. Auf dem Server ändert sich nichts. Kontakte, die früher im „Telefonspeicher“ der App lagen, gehen dabei in die Nextcloud (Standardbuch).

**Provider für Rosenweg Telefon** (`content://ch.rosenweg4303.commons.contactsprovider`, Recht `ch.rosenweg4303.permission.KONTAKTE`, ab 1.10.4):

| Aufruf | Ergebnis |
|---|---|
| `query(.../contacts)` | Spalten wie Fossify (`raw_id`, `contact_id`, `name`, `photo_uri`, `phone_numbers`, `birthdays`, `anniversaries`) und neu `uid` (vCard-UID aus dem Nextcloud-Abgleich, leer, solange der Kontakt noch nicht oben ist) und `favorit` (0/1) |
| `call("favorit_setzen", "<raw_id>", Bundle{"favorit": true/false})` | setzt den Stern wie die App selbst und stösst den Abgleich an (vCard `X-ROSENWEG-FAVORIT`); Antwort `{"ok": true}` oder `{"ok": false, "grund": "unbekannt" \| "keine_kontakte" \| "falsche_anfrage"}`; ohne Recht `SecurityException` (call() prüft das Manifest-Recht nicht selbst, der Provider tut es) |

Nicht abgeglichen werden Felder, die Fossify nicht führt (Abteilung, Messenger-Adressen u. a.): sie bleiben auf dem Server unverändert erhalten.

## Installation und Updates

| Wo | Wie |
|---|---|
| Geteilte Rosenweg-Telefone | Rosenweg Gerät installiert die App automatisch aus dem App-Katalog der Telefonanlage und hält sie aktuell. |
| Eigenes Handy | APK von [rosenweg4303.ch/apps](https://www.rosenweg4303.ch/apps) herunterladen und installieren. Danach hält der Rosenweg Updater die Rosenweg-Apps aktuell. |

**Rosenweg Updater:** Auf Handys ohne Rosenweg Gerät prüft die App den App-Katalog der Telefonanlage und bietet Aktualisierungen für alle installierten Rosenweg-Apps an. Jede APK wird vorher geprüft (Prüfsumme, Paketname, Version, Rosenweg-Signatur); Android lässt jede Installation bestätigen.

Die App ist mit dem Rosenweg-Schlüssel signiert; Fassungen anderer Herkunft lassen sich nicht darüber installieren.

## Aufbau

Fossify-Code mit wenigen, markierten Rosenweg-Stellen (Kommentar „Rosenweg“). Der Kotlin-Namensraum bleibt `org.fossify.…`, nur die applicationId ist eigen: `ch.rosenweg4303.contacts`. Kotlin-Dateien unten relativ zu `app/src/main/kotlin/org/fossify/contacts/`.

| Teil | Inhalt |
|---|---|
| `helpers/AnlageEinstellungen.kt` | Einstellungen pro Person über Rosenweg Gerät (`content://ch.rosenweg4303.telefon.anlage`, Server `/api/telefon/einstellungen`) |
| `activities/MainActivity.kt` | ruft beim Start den Abgleich auf |
| `app/src/main/AndroidManifest.xml` | Berechtigung `ch.rosenweg4303.permission.ANLAGE`, Empfänger für An-/Abmelden (nur Rosenweg-Signatur); eigener Content-Provider `ch.rosenweg4303.commons.contactsprovider` (damit er nicht mit dem Original kollidiert) |
| `ch.rosenweg4303:updater` | Rosenweg Updater (aus commons-rosenweg) |
| Commons `7.1.3-rosenweg.1` | Rosenweg-Fork der Fossify Commons, aus `mavenLocal()` (`gradle/libs.versions.toml`, `settings.gradle.kts`) |
| `assets/logo/` | Logo aus dem Baukasten von rosenweg-basis: Turm, Weg und Rose mit dem Zeichen der App; dazu monochromes Designsymbol (Android 13+). Neu erzeugen: `sh assets/logo/erzeugen.sh` |
| `app/src/main/res/`: `values/rosenweg_icon.xml`, `mipmap-anydpi-v26/ic_launcher.xml` | ein einziges Rosenweg-Symbol statt der wählbaren Fossify-Symbolfarben |
| `fastlane/` | Store-Texte und Bilder des Originals (nicht verwendet) |

## Bauen

Die App baut gegen den Rosenweg-Fork der Fossify Commons und die Rosenweg-Module `cloud`/`updater` (`ch.rosenweg4303:*`). Diese kommen aus dem lokalen Maven-Repository, also zuerst [commons-rosenweg](https://github.com/Rosenweg/commons-rosenweg) veröffentlichen:

```bash
# in commons-rosenweg (Zweig main)
./gradlew -PVERSION=7.1.3-rosenweg.1 publishToMavenLocal

# in diesem Repo (Zweig main)
./gradlew assembleFossRelease
```

Die APK liegt danach unter `app/build/outputs/apk/foss/release/`. Signiert wird mit `keystore.properties` (siehe [Konfiguration](#konfiguration)).

Logo neu erzeugen (rosenweg-basis als Nachbarordner): `sh assets/logo/erzeugen.sh`. Welches Zeichen die App trägt, steht in rosenweg-basis `werkzeug/logo/android-apps.txt`.

Mehr: [docs/entwickeln.md](docs/entwickeln.md).

## CI und Release

Gebaut und signiert wird lokal; die CI verteilt nur.

| Schritt | Was passiert |
|---|---|
| APK bauen und signieren | lokal, wie unter [Bauen](#bauen) |
| `gh release create v<versionName> <datei.apk> --notes "Was ist neu"` | Tag = versionName der APK, eine APK je Release; ohne `--target` landet der Tag auf `main` |
| Workflow `.github/workflows/apps.yml` | ruft `apps-release.yml` aus Rosenweg/Website auf und schickt die APK an **[rosenweg4303.ch/apps](https://www.rosenweg4303.ch/apps)** und in den App-Katalog der Telefonanlage – damit bekommen sie die geteilten Telefone und der Rosenweg Updater |
| Prüfung auf der Anlage | Anmeldung per GitHub-OIDC (kein gespeichertes Geheimnis); geprüft werden Repo, Tag, Prüfsumme, Rosenweg-Signatur und Paketname. Die App muss auf /smartphones schon angelegt sein. |
| Erneut senden | `gh workflow run apps.yml --ref <tag>` |

Die übrigen Workflows (`pr.yml`, `testing-build.yml`, `release.yml`, `update-commons.yml` …) stammen aus dem Original und rufen die Fossify-Vorlagen auf; der Play-Store-Release (`release.yml`) läuft nur bei einer Änderung an `.fossify/release-marker.txt`.

Weg auf dem Server: Rosenweg/Website, `pbx/README.md`, Abschnitt „Seite /apps und App-Releases“.

## Konfiguration

| Wo | Was (nur Namen) |
|---|---|
| `gradle.properties` | `APP_ID` (`ch.rosenweg4303.contacts`), `VERSION_NAME`, `VERSION_CODE` |
| `keystore.properties` (nicht im Repo, Vorlage `keystore.properties_sample`) | Pfad und Zugang zum Rosenweg-Signierschlüssel |
| GitHub-Secrets | keine für den Weg nach /apps (OIDC) |
| Server (Rosenweg/Website, PBX-API) | Katalog-Eintrag `ch.rosenweg4303.contacts` auf /smartphones (Gruppen, aktiv); Einstellungen je Person und Paket über `/api/telefon/einstellungen` |

## Zweige

`main` ist der Hauptzweig mit allen Rosenweg-Anpassungen; der frühere Arbeitszweig `rosenweg` ist darin gemergt. Neuerungen aus dem Original werden von [Fossify Contacts](https://github.com/FossifyOrg/Contacts) nach `main` übernommen.

## Herkunft und Lizenz

Basiert auf [Fossify Contacts](https://github.com/FossifyOrg/Contacts). Herzlichen Dank an das Fossify-Team und alle Mitwirkenden für die solide Grundlage.

Lizenz: GNU General Public License v3.0 (GPL-3.0), siehe [LICENSE](LICENSE).
