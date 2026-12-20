package org.fossify.contacts.rosenweg

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.ContactsContract.CommonDataKinds.Email as AEmail
import android.provider.ContactsContract.CommonDataKinds.Event as AEvent
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Photo
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Website
import android.provider.ContactsContract.Data
import android.telephony.PhoneNumberUtils
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import ch.rosenweg4303.cloud.dav.KontakteAbbildung
import ch.rosenweg4303.cloud.dav.KontakteSpeicher
import ch.rosenweg4303.cloud.dav.VCard
import ch.rosenweg4303.cloud.dav.VKontakt
import org.fossify.commons.databases.ContactsDatabase
import org.fossify.commons.helpers.getEmptyLocalContact
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.contacts.Address
import org.fossify.commons.models.contacts.Email
import org.fossify.commons.models.contacts.Event
import org.fossify.commons.models.contacts.Group
import org.fossify.commons.models.contacts.LocalContact
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64

/**
 * Rosenweg (Stefan 12.12.2026): auf privaten Handys liegen die Nextcloud-Kontakte NUR in Rosenweg
 * Kontakte - in Fossifys eigener Datenbank (local_contacts.db, Quelle SMT_PRIVATE, "fuer andere
 * Apps unsichtbar"), nicht im Android-Adressbuch. Die Telefon-App des Handys, WhatsApp, die
 * Google-Sicherung usw. sehen sie nicht; Rosenweg Telefon (und andere Rosenweg-Apps) lesen sie ueber
 * MyContactsContentProvider, geschuetzt mit der Signatur-Berechtigung ch.rosenweg4303.permission.KONTAKTE.
 *
 * Der Abgleich-Stand liegt in eigenen Tabellen derselben Datenbank (Room fasst fremde Tabellen
 * nicht an), so gehen Kontakt und Stand in EINER Transaktion: ein Abbruch mitten im Abgleich kann
 * keinen Kontakt ohne Stand hinterlassen (der sonst als "neu" doppelt hochginge).
 *  - rosenweg_abgleich: je Kontakt Adresse, ETag, UID, Buch, Pruefsumme nach dem letzten Abgleich und
 *    die Server-Fassung ohne Foto (fuer Felder, die Fossify nicht kennt: Abteilung, IMPP, X-...).
 *  - rosenweg_geloescht: in der App geloeschte Kontakte, die auf dem Server noch liegen.
 *  - rosenweg_stand: sync-token/ctag je Buch.
 * "Geaendert" = Pruefsumme des Kontakts anders als nach dem letzten Abgleich (Fossify markiert nichts).
 */
@Suppress("TooManyFunctions")
class LokalerSpeicher(c: Context) : KontakteSpeicher {
    companion object {
        private const val T_ABGLEICH = "rosenweg_abgleich"
        private const val T_GELOESCHT = "rosenweg_geloescht"
        private const val T_STAND = "rosenweg_stand"
        private const val FOTO_MAX = 200_000
        private const val FOTO_KANTE = 720f
        private const val FOTO_QUALITAET = 85
        private const val TAG = "RosenwegKontakte"

        // Spalten von T_ABGLEICH in der Reihenfolge von metas()
        private const val S_ID = 0
        private const val S_HREF = 1
        private const val S_ETAG = 2
        private const val S_UID = 3
        private const val S_BUCH = 4
        private const val S_PRUEF = 5
        private const val S_SERVER = 6

        fun tabellen(sql: SupportSQLiteDatabase) {
            sql.execSQL(
                "CREATE TABLE IF NOT EXISTS $T_ABGLEICH (id INTEGER PRIMARY KEY, href TEXT, " +
                    "etag TEXT NOT NULL DEFAULT '', uid TEXT NOT NULL DEFAULT '', buch TEXT, " +
                    "pruef TEXT NOT NULL DEFAULT '', server TEXT)"
            )
            sql.execSQL(
                "CREATE TABLE IF NOT EXISTS $T_GELOESCHT (href TEXT PRIMARY KEY, etag TEXT NOT NULL DEFAULT '')"
            )
            sql.execSQL(
                "CREATE TABLE IF NOT EXISTS $T_STAND (buch TEXT PRIMARY KEY, token TEXT, ctag TEXT NOT NULL DEFAULT '')"
            )
        }

        /** Abgemeldet: alle Kontakte und Gruppen der App und den Stand weg (die Daten bleiben auf dem Server). */
        fun leeren(c: Context) {
            val db = ContactsDatabase.getInstance(c)
            db.runInTransaction(Runnable {
                val sql = db.openHelper.writableDatabase
                tabellen(sql)
                sql.execSQL("DELETE FROM contacts")
                sql.execSQL("DELETE FROM groups")
                listOf(T_ABGLEICH, T_GELOESCHT, T_STAND).forEach { sql.execSQL("DELETE FROM $it") }
            })
        }

        /** vCard-UID je Kontakt-Id (nur Kontakte, die schon einmal abgeglichen wurden). Fuer den Provider. */
        fun uids(c: Context): Map<Long, String> {
            val sql = ContactsDatabase.getInstance(c).openHelper.writableDatabase
            tabellen(sql)
            return sql.query("SELECT id, uid FROM $T_ABGLEICH WHERE uid != ''").use { cur ->
                val m = HashMap<Long, String>()
                while (cur.moveToNext()) m[cur.getLong(0)] = cur.getString(1)
                m
            }
        }

        /** Gibt es lokal etwas hochzuladen? (ohne Netz; fuer den Ausloeser nach Aenderungen) */
        fun lokalGeaendert(c: Context): Boolean = LokalerSpeicher(c).let { s ->
            s.geloeschte().isNotEmpty() || s.eintraege().any { it.geaendert || it.href == null }
        }

        /** Fotos fuer die Datenbank klein halten (Room liest Zeilen ueber ein CursorWindow von 2 MB). */
        fun verkleinern(b: ByteArray): ByteArray {
            if (b.size <= FOTO_MAX) return b
            return try {
                val bm = BitmapFactory.decodeByteArray(b, 0, b.size) ?: return b
                val f = FOTO_KANTE / maxOf(bm.width, bm.height)
                val klein = if (f < 1f) {
                    Bitmap.createScaledBitmap(bm, (bm.width * f).toInt(), (bm.height * f).toInt(), true)
                } else {
                    bm
                }
                ByteArrayOutputStream().use { out ->
                    klein.compress(Bitmap.CompressFormat.JPEG, FOTO_QUALITAET, out)
                    out.toByteArray()
                }
            } catch (e: OutOfMemoryError) {
                Log.w(TAG, "Foto zu gross zum Verkleinern, bleibt wie es ist", e)
                b
            }
        }
    }

    private class Meta(
        val href: String?,
        val etag: String,
        val uid: String,
        val buch: String?,
        val pruef: String,
        val server: String?,
    )

    private val db = ContactsDatabase.getInstance(c)
    private val dao = db.ContactsDao()
    private val gruppenDao = db.GroupsDao()
    private val sql get() = db.openHelper.writableDatabase

    init {
        tabellen(sql)
    }

    // ─── Stand ──────────────────────────────────────────────────────────────

    private fun metas(): Map<Long, Meta> =
        sql.query("SELECT id, href, etag, uid, buch, pruef, server FROM $T_ABGLEICH").use { cur ->
            val m = HashMap<Long, Meta>()
            while (cur.moveToNext()) {
                m[cur.getLong(S_ID)] = Meta(
                    cur.getString(S_HREF), cur.getString(S_ETAG), cur.getString(S_UID),
                    cur.getString(S_BUCH), cur.getString(S_PRUEF), cur.getString(S_SERVER),
                )
            }
            m
        }

    @Suppress("LongParameterList")
    private fun metaSchreiben(
        id: Long,
        href: String?,
        etag: String,
        uid: String,
        buch: String?,
        pruef: String,
        server: String?,
    ) {
        val werte = ContentValues().apply {
            put("id", id)
            put("href", href)
            put("etag", etag)
            put("uid", uid)
            put("buch", buch)
            put("pruef", pruef)
            put("server", server)
        }
        sql.insert(T_ABGLEICH, SQLiteDatabase.CONFLICT_REPLACE, werte)
    }

    /** Stand von Kontakten, die es nicht mehr gibt: auf dem Server loeschen (falls dort), Stand weg. */
    private fun aufraeumen(kontakte: Collection<LocalContact>) {
        val da = kontakte.mapNotNull { it.id?.toLong() }.toHashSet()
        val weg = metas().filterKeys { it !in da }
        if (weg.isEmpty()) return
        db.runInTransaction(Runnable {
            weg.forEach { (id, m) ->
                m.href?.let { h ->
                    val werte = ContentValues().apply {
                        put("href", h)
                        put("etag", m.etag)
                    }
                    sql.insert(T_GELOESCHT, SQLiteDatabase.CONFLICT_REPLACE, werte)
                }
                sql.delete(T_ABGLEICH, "id=?", arrayOf(id))
            }
        })
    }

    private fun gruppenTitel(): Map<Long, String> =
        gruppenDao.getGroups().mapNotNull { g -> g.id?.let { it to g.title } }.toMap()

    // ─── KontakteSpeicher ───────────────────────────────────────────────────

    override fun eintraege(): List<KontakteSpeicher.Eintrag> {
        val alle = dao.getContacts()
        aufraeumen(alle)
        val m = metas()
        val titel = gruppenTitel()
        return alle.mapNotNull { lc ->
            val id = lc.id?.toLong() ?: return@mapNotNull null
            val meta = m[id]
            val geaendert = meta != null && meta.href != null && pruefsumme(lc, titel) != meta.pruef
            KontakteSpeicher.Eintrag(
                id, meta?.href, meta?.etag.orEmpty(), meta?.uid?.ifEmpty { null }, meta?.buch, geaendert,
            )
        }
    }

    override fun geloeschte(): List<KontakteSpeicher.Geloescht> {
        aufraeumen(dao.getContacts())
        return sql.query("SELECT href, etag FROM $T_GELOESCHT").use { cur ->
            generateSequence {
                if (cur.moveToNext()) KontakteSpeicher.Geloescht(cur.getString(0), cur.getString(1)) else null
            }.toList()
        }
    }

    override fun lesen(id: Long, uid: String): VKontakt? {
        val lc = dao.getContactWithId(id.toInt()) ?: return null
        val v = nachV(lc, uid, gruppenTitel())
        val server = metas()[id]?.server?.let { VCard.lesen(it) } ?: return v
        // Felder, die Fossify nicht fuehrt, aus der Server-Fassung; FN bleibt, solange der Name gleich ist
        val gleicherName = listOf(server.praefix, server.vorname, server.zweitname, server.nachname, server.suffix) ==
            listOf(v.praefix, v.vorname, v.zweitname, v.nachname, v.suffix)
        return v.copy(
            anzeigename = if (gleicherName && server.anzeigename.isNotBlank()) server.anzeigename else v.anzeigename,
            abteilung = server.abteilung,
            unbekannt = server.unbekannt,
            webseiten = v.webseiten.map { w -> server.webseiten.firstOrNull { it.wert == w.wert } ?: w },
        )
    }

    override fun einspielen(
        k: VKontakt,
        href: String,
        etag: String,
        buch: String,
        nurLesen: Boolean,
        vorhanden: Long?,
    ): Long {
        var id = 0L
        db.runInTransaction(Runnable {
            val alt = vorhanden?.let { dao.getContactWithId(it.toInt()) }
            val lc = vonV(k, alt)
            id = dao.insertOrUpdate(lc)
            lc.id = id.toInt()
            val ohneFoto = VCard.schreiben(k.copy(foto = null))
            metaSchreiben(id, href, etag, k.uid, buch, pruefsumme(lc, gruppenTitel()), ohneFoto)
        })
        return id
    }

    override fun hochgeladen(id: Long, href: String, etag: String, uid: String, buch: String) {
        db.runInTransaction(Runnable {
            val lc = dao.getContactWithId(id.toInt()) ?: return@Runnable
            val titel = gruppenTitel()
            // Server-Fassung = das Hochgeladene (ohne Foto), damit unbekannte Felder beim naechsten Mal bleiben
            val server = lesen(id, uid)?.copy(foto = null)?.let { VCard.schreiben(it) }
            metaSchreiben(id, href, etag, uid, buch, pruefsumme(lc, titel), server)
        })
    }

    override fun zuruecksetzen(id: Long) {
        val lc = dao.getContactWithId(id.toInt()) ?: return
        val m = metas()[id] ?: return
        metaSchreiben(id, m.href, "", m.uid, m.buch, pruefsumme(lc, gruppenTitel()), m.server)
    }

    override fun entfernen(id: Long) {
        db.runInTransaction(Runnable {
            dao.deleteContactId(id.toInt())
            sql.delete(T_ABGLEICH, "id=?", arrayOf(id))
        })
    }

    override fun geloeschtErledigt(href: String) {
        sql.delete(T_GELOESCHT, "href=?", arrayOf(href))
    }

    override fun stand(buch: String): Pair<String?, String?> =
        sql.query("SELECT token, ctag FROM $T_STAND WHERE buch=?", arrayOf(buch)).use { cur ->
            if (cur.moveToFirst()) cur.getString(0) to cur.getString(1) else null to null
        }

    override fun standSetzen(buch: String, token: String?, ctag: String) {
        val werte = ContentValues().apply {
            put("buch", buch)
            put("token", token)
            put("ctag", ctag)
        }
        sql.insert(T_STAND, SQLiteDatabase.CONFLICT_REPLACE, werte)
    }

    /** Leere, von uns angelegte Gruppen weg (Kategorien, die es nicht mehr gibt). */
    fun gruppenAufraeumen() {
        val benutzt = dao.getContacts().flatMap { it.groups }.toHashSet()
        gruppenDao.getGroups()
            .mapNotNull { it.id }
            .filter { it !in benutzt }
            .forEach { gruppenDao.deleteGroupId(it) }
    }

    // ─── Abbildung Fossify <-> vCard (ueber die Data-Zeilen von KontakteAbbildung) ─────

    private fun pruefsumme(lc: LocalContact, titel: Map<Long, String>): String {
        val text = VCard.schreiben(nachV(lc, "-", titel)).lineSequence()
            .filterNot { it.startsWith("REV:") }
            .joinToString("\n")
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun daten(mime: String, vararg werte: Pair<String, Any?>) = KontakteAbbildung.Daten(mime, mapOf(*werte))

    private fun nachV(lc: LocalContact, uid: String, titel: Map<Long, String>): VKontakt {
        val d = mutableListOf<KontakteAbbildung.Daten>()
        d.add(
            daten(
                StructuredName.CONTENT_ITEM_TYPE,
                StructuredName.GIVEN_NAME to lc.firstName, StructuredName.FAMILY_NAME to lc.surname,
                StructuredName.MIDDLE_NAME to lc.middleName, StructuredName.PREFIX to lc.prefix,
                StructuredName.SUFFIX to lc.suffix,
            )
        )
        if (lc.nickname.isNotEmpty()) d.add(daten(Nickname.CONTENT_ITEM_TYPE, Nickname.NAME to lc.nickname))
        if (lc.company.isNotEmpty() || lc.jobPosition.isNotEmpty()) {
            d.add(
                daten(
                    Organization.CONTENT_ITEM_TYPE,
                    Organization.COMPANY to lc.company, Organization.TITLE to lc.jobPosition,
                )
            )
        }
        lc.phoneNumbers.forEach {
            d.add(
                daten(
                    Phone.CONTENT_ITEM_TYPE, Phone.NUMBER to it.value, Phone.TYPE to it.type,
                    Phone.LABEL to it.label, Data.IS_PRIMARY to if (it.isPrimary) 1 else 0,
                )
            )
        }
        lc.emails.forEach {
            d.add(
                daten(
                    AEmail.CONTENT_ITEM_TYPE,
                    AEmail.ADDRESS to it.value, AEmail.TYPE to it.type, AEmail.LABEL to it.label,
                )
            )
        }
        lc.addresses.forEach {
            d.add(
                daten(
                    StructuredPostal.CONTENT_ITEM_TYPE,
                    StructuredPostal.FORMATTED_ADDRESS to it.value, StructuredPostal.TYPE to it.type,
                    StructuredPostal.LABEL to it.label, StructuredPostal.STREET to it.street,
                    StructuredPostal.POBOX to it.pobox, StructuredPostal.NEIGHBORHOOD to it.neighborhood,
                    StructuredPostal.CITY to it.city, StructuredPostal.REGION to it.region,
                    StructuredPostal.POSTCODE to it.postcode, StructuredPostal.COUNTRY to it.country,
                )
            )
        }
        lc.websites.forEach {
            d.add(daten(Website.CONTENT_ITEM_TYPE, Website.URL to it, Website.TYPE to Website.TYPE_HOMEPAGE))
        }
        lc.events.forEach {
            d.add(daten(AEvent.CONTENT_ITEM_TYPE, AEvent.START_DATE to it.value, AEvent.TYPE to it.type))
        }
        if (lc.notes.isNotEmpty()) d.add(daten(Note.CONTENT_ITEM_TYPE, Note.NOTE to lc.notes))
        val kategorien = lc.groups.mapNotNull { titel[it] }.sorted()
        val foto = lc.photo?.takeIf { it.isNotEmpty() }
        return KontakteAbbildung.vonAndroid(uid, d, kategorien, foto).copy(favorit = lc.starred == 1)
    }

    private fun s(m: Map<String, Any?>, k: String) = m[k]?.toString().orEmpty()
    private fun i(m: Map<String, Any?>, k: String) = (m[k] as? Number)?.toInt() ?: m[k]?.toString()?.toIntOrNull() ?: 0

    private fun vonV(k: VKontakt, alt: LocalContact?): LocalContact {
        val lc = getEmptyLocalContact().apply {
            id = alt?.id
            ringtone = alt?.ringtone
        }
        // Gruppen = Kategorien (fehlende anlegen)
        val vorhanden = gruppenDao.getGroups().associateBy { it.title }.toMutableMap()
        lc.groups = ArrayList(k.kategorien.distinct().map { t ->
            vorhanden[t]?.id ?: gruppenDao.insertOrUpdate(Group(null, t)).also { vorhanden[t] = Group(it, t) }
        })
        lc.starred = if (k.favorit) 1 else 0
        for (z in KontakteAbbildung.nachAndroid(k)) zeileUebernehmen(lc, z.mime, z.werte, k)
        if (lc.photo == null) {
            k.foto?.let { b ->
                try {
                    lc.photo = verkleinern(Base64.getMimeDecoder().decode(b))
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "Foto in der vCard ist kein gueltiges Base64", e)
                }
            }
        }
        return lc
    }

    private fun nameUebernehmen(lc: LocalContact, w: Map<String, Any?>, k: VKontakt) {
        lc.prefix = s(w, StructuredName.PREFIX)
        lc.firstName = s(w, StructuredName.GIVEN_NAME)
        lc.middleName = s(w, StructuredName.MIDDLE_NAME)
        lc.surname = s(w, StructuredName.FAMILY_NAME)
        lc.suffix = s(w, StructuredName.SUFFIX)
        val name = listOf(lc.prefix, lc.firstName, lc.middleName, lc.surname, lc.suffix).any { it.isNotBlank() }
        // nur FN (ohne N-Teile) und keine Firma: als Vorname, sonst zeigt Fossify keinen Namen
        if (!name && k.firma.isBlank()) lc.firstName = s(w, StructuredName.DISPLAY_NAME)
    }

    private fun adresse(w: Map<String, Any?>) = Address(
        s(w, StructuredPostal.FORMATTED_ADDRESS), i(w, StructuredPostal.TYPE), s(w, StructuredPostal.LABEL),
        s(w, StructuredPostal.COUNTRY), s(w, StructuredPostal.REGION), s(w, StructuredPostal.CITY),
        s(w, StructuredPostal.POSTCODE), s(w, StructuredPostal.POBOX), s(w, StructuredPostal.STREET),
        s(w, StructuredPostal.NEIGHBORHOOD),
    )

    private fun nummer(w: Map<String, Any?>) = PhoneNumber(
        s(w, Phone.NUMBER), i(w, Phone.TYPE), s(w, Phone.LABEL),
        PhoneNumberUtils.normalizeNumber(s(w, Phone.NUMBER)).orEmpty(), i(w, Data.IS_PRIMARY) == 1,
    )

    private fun zeileUebernehmen(lc: LocalContact, mime: String, w: Map<String, Any?>, k: VKontakt) {
        when (mime) {
            StructuredName.CONTENT_ITEM_TYPE -> nameUebernehmen(lc, w, k)
            Nickname.CONTENT_ITEM_TYPE -> lc.nickname = s(w, Nickname.NAME)
            Organization.CONTENT_ITEM_TYPE -> {
                lc.company = s(w, Organization.COMPANY)
                lc.jobPosition = s(w, Organization.TITLE)
            }
            Phone.CONTENT_ITEM_TYPE -> lc.phoneNumbers.add(nummer(w))
            AEmail.CONTENT_ITEM_TYPE ->
                lc.emails.add(Email(s(w, AEmail.ADDRESS), i(w, AEmail.TYPE), s(w, AEmail.LABEL)))
            StructuredPostal.CONTENT_ITEM_TYPE -> lc.addresses.add(adresse(w))
            Website.CONTENT_ITEM_TYPE -> lc.websites.add(s(w, Website.URL))
            AEvent.CONTENT_ITEM_TYPE -> lc.events.add(Event(s(w, AEvent.START_DATE), i(w, AEvent.TYPE)))
            Note.CONTENT_ITEM_TYPE -> lc.notes = s(w, Note.NOTE)
            Photo.CONTENT_ITEM_TYPE -> (w[Photo.PHOTO] as? ByteArray)?.let { lc.photo = verkleinern(it) }
        }
    }
}
