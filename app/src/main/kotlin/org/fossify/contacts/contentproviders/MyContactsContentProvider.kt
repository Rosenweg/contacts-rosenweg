package org.fossify.contacts.contentproviders

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.google.gson.Gson
import org.fossify.commons.extensions.contactsDB
import org.fossify.commons.helpers.LocalContactsHelper
import org.fossify.commons.helpers.MyContactsContentProvider
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.contacts.extensions.config
import org.fossify.contacts.rosenweg.LokalerSpeicher
import org.fossify.contacts.rosenweg.RosenwegNextcloud
import java.io.FileNotFoundException

/**
 * Kontakte der App (Quelle SMT_PRIVATE) fuer die anderen Rosenweg-Apps. Rosenweg (12.12.2026): auf
 * privaten Handys liegen hier die Nextcloud-Kontakte; lesen duerfen nur Apps mit Rosenweg-Signatur
 * (Manifest: ch.rosenweg4303.permission.KONTAKTE). Fotos gibt es unter photo/<id>, weil die Bilder in
 * der Datenbank der App liegen und andere Apps sie sonst nicht laden koennten.
 *
 * Rosenweg Telefon (Plan telefon-app-ueberarbeitung, Welle 4): Spalten [UID] (vCard-UID aus dem
 * Nextcloud-Abgleich, leer bei noch nicht hochgeladenen Kontakten) und [FAVORIT] (0/1) sowie
 * call("favorit_setzen", rawId, {"favorit": Boolean}) -> {"ok": true}: setzt den Stern wie die App
 * selbst; der Abgleich laedt ihn als X-ROSENWEG-FAVORIT in die Nextcloud.
 */
class MyContactsContentProvider : ContentProvider() {
    private companion object {
        const val AUTHORITY = "ch.rosenweg4303.commons.contactsprovider"
        const val FOTO = "photo"
        const val STATUS = "status"
        const val KONTAKTE_RECHT = "ch.rosenweg4303.permission.KONTAKTE"
        const val FAVORIT_SETZEN = "favorit_setzen"
        const val EXTRA_FAVORIT = "favorit"
        const val UID = "uid"
        const val FAVORIT = "favorit"
    }

    override fun insert(uri: Uri, contentValues: ContentValues?) = null

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        // Rosenweg Telefon: ist Rosenweg Kontakte mit der Nextcloud verbunden? (fuer den Hinweis bei leerer Liste)
        if (uri.pathSegments.firstOrNull() == STATUS) {
            val verbunden = context?.let { RosenwegNextcloud.aktiv(it) } == true
            return MatrixCursor(arrayOf("verbunden")).apply { addRow(arrayOf(if (verbunden) 1 else 0)) }
        }
        if (context == null || !context!!.config.showPrivateContacts) {
            return null
        } else {
            val matrixCursor = MatrixCursor(
                arrayOf(
                    MyContactsContentProvider.COL_RAW_ID,
                    MyContactsContentProvider.COL_CONTACT_ID,
                    MyContactsContentProvider.COL_NAME,
                    MyContactsContentProvider.COL_PHOTO_URI,
                    MyContactsContentProvider.COL_PHONE_NUMBERS,
                    MyContactsContentProvider.COL_BIRTHDAYS,
                    MyContactsContentProvider.COL_ANNIVERSARIES,
                    UID,
                    FAVORIT,
                )
            )

            val favoritesOnly = selectionArgs?.getOrNull(0)?.equals("1") ?: false
            val withPhoneNumbersOnly = selectionArgs?.getOrNull(1)?.equals("1") ?: true

            val alle = context!!.contactsDB.getContacts()
            val mitFoto = alle
                .filter { it.photo?.isNotEmpty() == true }
                .mapNotNull { it.id }
                .toHashSet()
            val favoriten = alle.filter { it.starred == 1 }.mapNotNull { it.id }.toHashSet()
            val uids = try {
                LokalerSpeicher.uids(context!!)
            } catch (e: android.database.SQLException) {
                android.util.Log.w("RosenwegKontakte", "UIDs nicht lesbar", e)
                emptyMap()
            }
            LocalContactsHelper(context!!).getPrivateSimpleContactsSync(favoritesOnly, withPhoneNumbersOnly).forEach {
                val phoneNumbers = Gson().toJson(it.phoneNumbers)
                val birthdays = Gson().toJson(it.birthdays)
                val anniversaries = Gson().toJson(it.anniversaries)
                val foto = if (it.rawId in mitFoto) "content://$AUTHORITY/$FOTO/${it.rawId}" else it.photoUri

                matrixCursor.newRow()
                    .add(MyContactsContentProvider.COL_RAW_ID, it.rawId)
                    .add(MyContactsContentProvider.COL_CONTACT_ID, it.contactId)
                    .add(MyContactsContentProvider.COL_NAME, it.name)
                    .add(MyContactsContentProvider.COL_PHOTO_URI, foto)
                    .add(MyContactsContentProvider.COL_PHONE_NUMBERS, phoneNumbers)
                    .add(MyContactsContentProvider.COL_BIRTHDAYS, birthdays)
                    .add(MyContactsContentProvider.COL_ANNIVERSARIES, anniversaries)
                    .add(UID, uids[it.rawId.toLong()].orEmpty())
                    .add(FAVORIT, if (it.rawId in favoriten) 1 else 0)
            }

            return matrixCursor
        }
    }

    /** Foto eines Kontakts (photo/<id>), als Datenstrom aus der Datenbank. */
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val c = context ?: throw FileNotFoundException()
        val teile = uri.pathSegments
        val fotoPfad = teile.size == 2 && teile[0] == FOTO
        if (mode != "r" || !fotoPfad || !c.config.showPrivateContacts) throw FileNotFoundException(uri.toString())
        val bytes = teile[1].toIntOrNull()?.let { c.contactsDB.getContactWithId(it)?.photo }?.takeIf { it.isNotEmpty() }
            ?: throw FileNotFoundException(uri.toString())
        val (lesen, schreiben) = ParcelFileDescriptor.createPipe()
        ensureBackgroundThread {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(schreiben).use { it.write(bytes) }
            } catch (e: java.io.IOException) {
                android.util.Log.d("RosenwegKontakte", "Foto: Leser hat abgebrochen", e)
            }
        }
        return lesen
    }

    /**
     * favorit_setzen(arg = rawId, extras {"favorit": Boolean}): Stern setzen/entfernen wie in der App
     * (LocalContactsHelper.toggleFavorites, Datenbank der App) und den Nextcloud-Abgleich anstossen.
     * call() prueft die Manifest-Berechtigung des Providers NICHT selbst - darum hier.
     */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val c = context ?: return null
        if (method != FAVORIT_SETZEN) return super.call(method, arg, extras)
        if (c.checkCallingPermission(KONTAKTE_RECHT) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("$KONTAKTE_RECHT fehlt")
        }
        val id = arg?.toIntOrNull()
        if (id == null || extras == null || !extras.containsKey(EXTRA_FAVORIT)) return fehler("falsche_anfrage")
        if (!c.config.showPrivateContacts) return fehler("keine_kontakte")
        val kontakt = c.contactsDB.getContactWithId(id) ?: return fehler("unbekannt")
        val favorit = extras.getBoolean(EXTRA_FAVORIT)
        if ((kontakt.starred == 1) != favorit) {
            LocalContactsHelper(c).toggleFavorites(arrayOf(id), favorit)
            // Die App laeuft vielleicht gar nicht (kein Beobachter der Datenbank): Abgleich selbst anstossen.
            // Nur privat: dort liegen die Nextcloud-Kontakte in der App (geteilt: Android-Adressbuch)
            if (RosenwegNextcloud.privat(c)) RosenwegNextcloud.anstossen(c)
            c.contentResolver.notifyChange(RosenwegNextcloud.LOKAL_URI, null)
        }
        return Bundle().apply { putBoolean("ok", true) }
    }

    private fun fehler(grund: String) = Bundle().apply {
        putBoolean("ok", false)
        putString("grund", grund)
    }

    override fun onCreate() = true

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun getType(uri: Uri) = if (uri.pathSegments.firstOrNull() == FOTO) "image/jpeg" else ""
}
