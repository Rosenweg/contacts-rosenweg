package org.fossify.contacts.rosenweg

import android.accounts.AbstractAccountAuthenticator
import android.accounts.Account
import android.accounts.AccountAuthenticatorResponse
import android.accounts.AccountManager
import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.util.Log
import androidx.room.InvalidationTracker
import androidx.work.WorkerParameters
import ch.rosenweg4303.cloud.Konto
import ch.rosenweg4303.cloud.KontoSpeicher
import ch.rosenweg4303.cloud.dav.DavArbeit
import ch.rosenweg4303.cloud.dav.DavPlaner
import ch.rosenweg4303.cloud.dav.AbgleichProtokoll
import ch.rosenweg4303.cloud.dav.KontakteAbgleich
import ch.rosenweg4303.cloud.dav.NextcloudDav
import ch.rosenweg4303.cloud.dav.SpeicherKontakteAbgleich
import org.fossify.commons.databases.ContactsDatabase
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.extensions.hasPermission
import org.fossify.commons.helpers.PERMISSION_READ_CONTACTS
import org.fossify.commons.helpers.PERMISSION_WRITE_CONTACTS
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.extensions.baseConfig
import org.fossify.commons.extensions.getAllContactSources
import org.fossify.commons.models.contacts.Group
import org.fossify.contacts.extensions.config

/**
 * Rosenweg (Stefan 26.11.2026): die Adressbuecher der Rosenweg-Nextcloud direkt per CardDAV, ohne
 * DAVx5. Zugang: KontoSpeicher aus commons-rosenweg - auf geteilten Telefonen von Rosenweg Geraet,
 * auf dem eigenen Handy nach dem Anmeldeschirm (Rosenweg-Karte oder Rosenweg-Konto) ueber die
 * Anlage. Der Abgleich (commons: KontakteAbgleich) legt die Kontakte im Android-Adressbuch unter
 * dem Konto "Rosenweg-Nextcloud" ab; diese App zeigt und bearbeitet sie wie alle Kontakte.
 *
 * Wann: im Hintergrund alle 15 Minuten, kurz nach jeder Aenderung (WorkManager, [KontakteArbeit])
 * und beim Oeffnen (hoechstens alle 2 Minuten).
 *
 * Nur Nextcloud (Stefan 27.11.2026): neue Kontakte gehen in die Nextcloud (erstes beschreibbares
 * Adressbuch), nicht ins lokale Telefon-Adressbuch; zur Wahl beim Speichern steht nur noch die
 * Nextcloud. Andere Konten - z.B. das Rosenweg-Verzeichnis der geteilten Telefone - bleiben
 * sichtbar und unberuehrt.
 */
@Suppress("TooManyFunctions")
object RosenwegNextcloud {
    private const val TAG = "RosenwegNextcloud"
    /** Aenderungen in der App so lange sammeln, bevor andere Apps (Rosenweg Telefon) davon hoeren. */
    private const val AENDERUNG_SAMMELN_MS = 3000L
    /** Kontotyp, fuer den diese App den Authenticator stellt (res/xml/rosenweg_nextcloud_konto.xml). */
    const val KONTOTYP = "ch.rosenweg4303.contacts.nextcloud"
    private const val ABSTAND_MS = 2 * 60 * 1000L
    const val APP = "Rosenweg Kontakte (Android)"
    const val TELEFON_APP = "ch.rosenweg4303.phone"
    const val BESCHREIBUNG = "Deine Adressbücher aus der Rosenweg-Nextcloud erscheinen hier. Was du hier " +
        "einträgst oder änderst, geht sofort zurück in die Nextcloud – mit Fotos, Gruppen und Geburtstagen."

    /** Geteilte Telefone: Android-Adressbuch, Ausloeser auf dessen Inhalte. */
    val PLAN = DavPlaner.Plan("kontakte", KontakteArbeit::class.java, listOf(ContactsContract.AUTHORITY_URI))

    /** Provider der App (MyContactsContentProvider); dient auch als Ausloeser fuer den Abgleich. */
    val LOKAL_URI: Uri = Uri.parse("content://ch.rosenweg4303.commons.contactsprovider/contacts")

    /** Private Handys: eigener Speicher; Ausloeser auf den eigenen Provider (siehe [beobachten]). */
    val PLAN_PRIVAT = DavPlaner.Plan("kontakte", KontakteArbeit::class.java, listOf(LOKAL_URI))

    fun plan(c: Context) = if (privat(c)) PLAN_PRIVAT else PLAN

    @Volatile private var zuletzt = 0L

    /** Privat braucht es keine Kontaktrechte: die Kontakte liegen in der App. */
    fun berechtigt(c: Context) = privat(c) ||
        (c.hasPermission(PERMISSION_READ_CONTACTS) && c.hasPermission(PERMISSION_WRITE_CONTACTS))

    /**
     * Mit der Nextcloud verbunden? Geteilt: das Konto "Rosenweg-Nextcloud" im Android-Adressbuch.
     * Privat: Nextcloud-Zugang gespeichert (die Kontakte liegen in der App, ohne Android-Konto).
     */
    fun aktiv(c: Context) = if (privat(c)) KontoSpeicher(c).laden() != null
    else AccountManager.get(c).getAccountsByType(KONTOTYP).isNotEmpty()

    /**
     * Stefan 27.11.2026: Die App zeigt NUR Kontakte aus der Nextcloud. Alle anderen Quellen auf dem
     * Telefon (Telefon/lokal, Google, SIM, WhatsApp, Rosenweg-Verzeichnis von Geraet ...) kommen in
     * Fossifys "ignorierte Quellen" - damit sind sie weg aus Liste, Favoriten, Suche und Export.
     * Andere Apps (z.B. Rosenweg Telefon) sind davon nicht betroffen. Bei jedem Oeffnen und nach dem
     * Abgleich neu setzen (neue Konten kommen dazu). true = geaendert.
     */
    fun quellenFestlegen(c: Context): Boolean {
        val privat = privat(c)
        // privat (12.12.2026): nur die eigene Ablage der App (SMT_PRIVATE) - dort liegt die Nextcloud
        if (privat && !c.config.showPrivateContacts) c.config.showPrivateContacts = true
        val unsere = if (privat) SMT_PRIVATE else KONTOTYP
        val ignoriert = c.getAllContactSources().filter { it.type != unsere }.map { it.getFullIdentifier() }
            .filter { it.isNotEmpty() }.toHashSet()
        if (c.baseConfig.ignoredContactSources == ignoriert) return false
        c.baseConfig.ignoredContactSources = ignoriert
        return true
    }

    /**
     * Privates Handy (ohne Rosenweg Geraet; Stefan 27.11.2026: "nix Lokales auf privaten
     * Smartphones"). Dort ohne Nextcloud-Verbindung weder lokale Kontakte noch neue lokale Kontakte,
     * sondern ein Hinweis mit "Mit der Nextcloud verbinden". Geteilte Telefone bleiben, wie sie sind.
     */
    fun privat(c: Context) = !ch.rosenweg4303.cloud.RosenwegAnmeldung.geraetDa(c)

    /** Privat ohne Nextcloud-Konto: kein lokaler Speicherort fuer neue Kontakte. */
    fun ohneZiel(c: Context) = privat(c) && !aktiv(c)

    const val HINWEIS_NEU = "Neue Kontakte speichert Rosenweg Kontakte in deiner Rosenweg-Nextcloud. " +
        "Verbinde dich zuerst mit der Nextcloud."

    /** Seite "Rosenweg-Nextcloud" (Anmelden/Verbindung), wie in den Einstellungen. */
    fun verbinden(a: Activity) {
        a.startActivity(
            Intent(a, ch.rosenweg4303.cloud.AnmeldenActivity::class.java)
                .putExtra(ch.rosenweg4303.cloud.AnmeldenActivity.EXTRA_BESCHREIBUNG, BESCHREIBUNG)
        )
    }

    const val HINWEIS_FREMD = "Dieser Kontakt liegt im Telefonbuch des Handys, nicht in deiner Rosenweg-Nextcloud. " +
        "Rosenweg Kontakte zeigt auf diesem Handy nur Nextcloud-Kontakte."

    /**
     * Privates Handy: Kontakt aus einer anderen Quelle (Google, Samsung, SIM, Telefonspeicher), z.B.
     * von einer anderen App zum Ansehen/Bearbeiten geschickt? Dann nicht zeigen (aber nie loeschen).
     */
    fun fremd(c: Context, contact: org.fossify.commons.models.contacts.Contact) =
        privat(c) && contact.source != SMT_PRIVATE

    /** Leere Kontaktliste auf dem privaten Handy erklaeren; null = Fossify-Standard (geteiltes Telefon). */
    fun leerText(c: Context): Pair<String, String>? = when {
        !privat(c) -> null
        !aktiv(c) -> Pair(
            "Hier erscheinen deine Adressbücher aus der Rosenweg-Nextcloud. Das Telefonbuch des Handys " +
                "(Google, Samsung, SIM) zeigt Rosenweg Kontakte nicht an. Die Verbindung zur Nextcloud fehlt noch.",
            "Mit der Nextcloud verbinden"
        )
        else -> Pair(
            "Deine Adressbücher in der Rosenweg-Nextcloud sind noch leer. Das Telefonbuch des Handys " +
                "(Google, Samsung, SIM) zeigt Rosenweg Kontakte nicht an.",
            "Neuer Kontakt"
        )
    }

    /** Nur die Gruppen der Nextcloud (CATEGORIES) - keine Gruppen anderer Konten oder lokale. */
    fun gruppen(c: Context, alle: ArrayList<Group>): ArrayList<Group> {
        if (privat(c)) return ArrayList(alle.filter { it.isPrivateSecretGroup() })
        val g = ContactsContract.Groups.CONTENT_URI
        val wo = "${ContactsContract.Groups.ACCOUNT_TYPE}=? AND ${ContactsContract.Groups.DELETED}=0"
        val unsere = c.contentResolver.query(g, arrayOf(ContactsContract.Groups._ID), wo, arrayOf(KONTOTYP), null)
            ?.use { cur -> generateSequence { if (cur.moveToNext()) cur.getLong(0) else null }.toSet() } ?: emptySet()
        return ArrayList(alle.filter { it.id in unsere })
    }

    /** Quelle (Kontoname) fuer neue Kontakte, wenn die Nextcloud da ist; sonst null. */
    fun standardQuelle(c: Context): String? = when {
        !aktiv(c) -> null
        privat(c) -> SMT_PRIVATE
        else -> KontakteAbgleich.KONTO_NAME
    }

    /** Beim Oeffnen: Hintergrund planen und (hoechstens alle 2 Minuten) gleich abgleichen; [fertig] im UI-Thread. */
    fun abgleichen(a: Activity, sofort: Boolean = false, fertig: (Boolean) -> Unit = {}) {
        if (!berechtigt(a)) return
        if (privat(a)) beobachten(a)
        DavPlaner.einrichten(a, plan(a))
        // noch kein Nextcloud-Konto im Adressbuch (gleich nach der Anmeldung): immer sofort
        if (!sofort && aktiv(a) && System.currentTimeMillis() - zuletzt < ABSTAND_MS) return
        zuletzt = System.currentTimeMillis()
        val app = a.applicationContext
        ensureBackgroundThread {
            var geaendert = false
            try {
                geaendert = DavArbeit.exklusiv(PLAN.name) { abgleichenJetzt(app, KontoSpeicher(app).laden()) }
            } catch (e: Exception) {
                Log.w(TAG, "Abgleich: ${e.javaClass.simpleName} ${e.message}")
            }
            a.runOnUiThread { fertig(geaendert) }
        }
    }

    /** Anmeldung am geteilten Telefon u.ae.: im Hintergrund gleich abgleichen. */
    fun anstossen(c: Context) {
        if (!berechtigt(c)) return
        DavPlaner.einrichten(c, plan(c))
        DavPlaner.sofort(c, plan(c))
    }

    /** Blockierend (Hintergrund). true = etwas geaendert. */
    fun abgleichenJetzt(c: Context, konto: Konto?): Boolean {
        if (privat(c)) return abgleichenPrivat(c, konto)
        if (konto == null) {
            val da = aktiv(c)
            if (da) {
                KontakteAbgleich.entfernen(c, KONTOTYP)
                DavPlaner.abschalten(c, PLAN)
            }
            return da
        }
        val e = KontakteAbgleich(c, konto, APP, KONTOTYP).abgleichen()
        quellenFestlegen(c)
        // neue Kontakte in die Nextcloud statt ins Telefon-Adressbuch
        if (c.config.lastUsedContactSource != KontakteAbgleich.KONTO_NAME) {
            c.config.lastUsedContactSource = KontakteAbgleich.KONTO_NAME
        }
        return e.hoch + e.herunter + e.geloescht > 0
    }

    fun wiederherstellen(c: Context, e: ch.rosenweg4303.cloud.dav.AbgleichProtokoll.Eintrag): Boolean {
        val konto = KontoSpeicher(c).laden() ?: return false
        if (privat(c)) {
            val href = e.href ?: return false
            val daten = e.daten ?: return false
            return DavArbeit.exklusiv(PLAN.name) {
                schreibtSelbst {
                    privatAbgleich(c, konto).wiederherstellen(href, daten).also { ok ->
                        if (ok) AbgleichProtokoll(c, NextcloudDav.Art.ADRESSEN).entfernen(e.id)
                    }
                }
            }
        }
        return DavArbeit.exklusiv(PLAN.name) { KontakteAbgleich(c, konto, APP, KONTOTYP).wiederherstellen(e) }
    }

    // ─── private Handys: Kontakte nur in der App (Stefan 12.12.2026) ─────────

    @Volatile private var selbst = false
    @Volatile private var beobachtet = false
    private val haupt by lazy { Handler(Looper.getMainLooper()) }

    /** Eigene Schreibvorgaenge des Abgleichs loesen keinen Ausloeser aus. */
    private fun <T> schreibtSelbst(block: () -> T): T {
        selbst = true
        try {
            return block()
        } finally {
            selbst = false
        }
    }

    /**
     * Aenderungen in der App (neu, bearbeitet, geloescht, Favorit, Gruppe) an den Abgleich melden:
     * Room meldet jede Aenderung an contacts/groups; wir geben sie als notifyChange auf [LOKAL_URI]
     * weiter, darauf wartet der Ausloeser von [PLAN_PRIVAT] (WorkManager prueft erst lokal, ob es
     * etwas hochzuladen gibt). Einmal je Prozess.
     */
    fun beobachten(c: Context) {
        if (beobachtet) return
        beobachtet = true
        val app = c.applicationContext
        val melden = Runnable { app.contentResolver.notifyChange(LOKAL_URI, null) }
        val beobachter = object : InvalidationTracker.Observer(arrayOf("contacts", "groups")) {
            override fun onInvalidated(tables: Set<String>) {
                if (selbst) return
                haupt.removeCallbacks(melden)
                haupt.postDelayed(melden, AENDERUNG_SAMMELN_MS)
            }
        }
        ContactsDatabase.getInstance(app).invalidationTracker.addObserver(beobachter)
    }

    /**
     * Privat: Waehltastatur von Rosenweg Telefon (mit Nummer), falls installiert; sonst null (dann wie
     * bisher die Telefon-App des Handys per DIAL, ohne Rechte). Geteilt: null (Rosenweg Telefon ist dort
     * ohnehin die Standard-Telefon-App).
     */
    fun rosenwegTelefon(c: Context, nummer: String?): Intent? {
        if (!privat(c)) return null
        val i = Intent(Intent.ACTION_DIAL).setClassName(TELEFON_APP, "org.fossify.phone.activities.DialpadActivity")
        nummer?.let { i.data = Uri.fromParts("tel", it, null) }
        return i.takeIf { c.packageManager.resolveActivity(it, 0) != null }
    }

    /** Rechte aufs Android-Adressbuch braucht die App privat nicht mehr: zurueckgeben (ab Android 13). */
    private fun rechteZurueckgeben(c: Context) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
        val rechte = listOf(android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.WRITE_CONTACTS,
            android.Manifest.permission.GET_ACCOUNTS, android.Manifest.permission.CALL_PHONE)
            .filter { c.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (rechte.isNotEmpty()) c.revokeSelfPermissionsOnKill(rechte)
    }

    private fun privatAbgleich(c: Context, konto: Konto) =
        SpeicherKontakteAbgleich(NextcloudDav(konto, APP), LokalerSpeicher(c)) { typ, titel, text, href, daten ->
            AbgleichProtokoll(c, NextcloudDav.Art.ADRESSEN).eintragen(typ, titel, text, href, daten)
        }

    /**
     * Privates Handy. Beim ersten Mal Umzug aus dem Android-Adressbuch: was dort noch nicht hochgeladen
     * war, geht zuerst in die Nextcloud (mit dem alten Abgleich, solange die App die Rechte hat), dann
     * verschwindet das Konto "Rosenweg-Nextcloud" samt Kontakten aus Android. Danach gleicht die App
     * nur noch ihre eigene Ablage ab.
     */
    private fun abgleichenPrivat(c: Context, konto: Konto?): Boolean {
        val altesKonto = AccountManager.get(c).getAccountsByType(KONTOTYP).isNotEmpty()
        if (altesKonto) {
            val darf = c.hasPermission(PERMISSION_READ_CONTACTS) && c.hasPermission(PERMISSION_WRITE_CONTACTS)
            if (konto != null && darf) {
                try {
                    KontakteAbgleich(c, konto, APP, KONTOTYP).abgleichen()
                } catch (e: Exception) {
                    // ohne Netz o.ae.: beim naechsten Mal (das Konto bleibt bis dahin)
                    Log.w(TAG, "Umzug: letzter Abgleich im Adressbuch fehlgeschlagen, spaeter nochmals", e)
                    return false
                }
            }
            KontakteAbgleich.entfernen(c, KONTOTYP)
            // Ausloeser mit den neuen Inhalten einrichten (der alte wartete aufs Android-Adressbuch)
            DavPlaner.abschalten(c, PLAN)
            if (konto != null) DavPlaner.einrichten(c, PLAN_PRIVAT)
            Log.i(TAG, "Umzug: Konto $KONTOTYP aus dem Android-Adressbuch entfernt")
        }
        rechteZurueckgeben(c)
        if (konto == null) {
            val da = LokalerSpeicher(c).eintraege().isNotEmpty()
            if (da) {
                schreibtSelbst { LokalerSpeicher.leeren(c) }
                DavPlaner.abschalten(c, PLAN_PRIVAT)
            }
            return da || altesKonto
        }
        val e = schreibtSelbst {
            val s = LokalerSpeicher(c)
            privatAbgleich(c, konto).abgleichen().also { s.gruppenAufraeumen() }
        }
        quellenFestlegen(c)
        if (c.config.lastUsedContactSource != SMT_PRIVATE) c.config.lastUsedContactSource = SMT_PRIVATE
        return altesKonto || e.hoch + e.herunter + e.geloescht > 0
    }
}

/** Hintergrund-Abgleich (WorkManager, siehe commons DavArbeit). */
class KontakteArbeit(c: Context, p: WorkerParameters) : DavArbeit(c, p) {
    override val plan get() = RosenwegNextcloud.plan(applicationContext)
    override fun berechtigt() = RosenwegNextcloud.berechtigt(applicationContext)
    override fun lokalGeaendert() = if (RosenwegNextcloud.privat(applicationContext)) {
        LokalerSpeicher.lokalGeaendert(applicationContext)
    } else {
        KontakteAbgleich.lokalGeaendert(applicationContext, RosenwegNextcloud.KONTOTYP)
    }
    override fun abgleichen(konto: Konto) = RosenwegNextcloud.abgleichenJetzt(applicationContext, konto)
    // Im Hintergrund nie lokal loeschen: "kein Konto" kann auch heissen, dass Rosenweg Geraet gerade
    // nicht antwortet. Aufgeraeumt wird beim naechsten Oeffnen der App.
    override fun abgemeldet() { DavPlaner.abschalten(applicationContext, plan) }
}

/** Authenticator fuer das Konto "Rosenweg-Nextcloud" (nur lokal; anmelden geht ueber die App). */
class NextcloudKontoDienst : Service() {
    private val authenticator by lazy {
        object : AbstractAccountAuthenticator(this) {
            override fun editProperties(r: AccountAuthenticatorResponse?, t: String?): Bundle? = null
            override fun addAccount(r: AccountAuthenticatorResponse?, t: String?, a: String?, f: Array<out String>?, o: Bundle?): Bundle? = null
            override fun confirmCredentials(r: AccountAuthenticatorResponse?, a: Account?, o: Bundle?): Bundle? = null
            override fun getAuthToken(r: AccountAuthenticatorResponse?, a: Account?, t: String?, o: Bundle?): Bundle? = null
            override fun getAuthTokenLabel(t: String?): String? = null
            override fun updateCredentials(r: AccountAuthenticatorResponse?, a: Account?, t: String?, o: Bundle?): Bundle? = null
            override fun hasFeatures(r: AccountAuthenticatorResponse?, a: Account?, f: Array<out String>?): Bundle? = null
        }
    }

    override fun onBind(intent: Intent?): IBinder? = authenticator.iBinder
}
