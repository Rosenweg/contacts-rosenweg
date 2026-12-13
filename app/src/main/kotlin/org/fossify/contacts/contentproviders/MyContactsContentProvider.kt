package org.fossify.contacts.contentproviders

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.google.gson.Gson
import org.fossify.commons.extensions.contactsDB
import org.fossify.commons.helpers.LocalContactsHelper
import org.fossify.commons.helpers.MyContactsContentProvider
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.contacts.extensions.config
import org.fossify.contacts.rosenweg.RosenwegNextcloud
import java.io.FileNotFoundException

/**
 * Kontakte der App (Quelle SMT_PRIVATE) fuer die anderen Rosenweg-Apps. Rosenweg (12.12.2026): auf
 * privaten Handys liegen hier die Nextcloud-Kontakte; lesen duerfen nur Apps mit Rosenweg-Signatur
 * (Manifest: ch.rosenweg4303.permission.KONTAKTE). Fotos gibt es unter photo/<id>, weil die Bilder in
 * der Datenbank der App liegen und andere Apps sie sonst nicht laden koennten.
 */
class MyContactsContentProvider : ContentProvider() {
    private companion object {
        const val AUTHORITY = "ch.rosenweg4303.commons.contactsprovider"
        const val FOTO = "photo"
        const val STATUS = "status"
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
                    MyContactsContentProvider.COL_ANNIVERSARIES
                )
            )

            val favoritesOnly = selectionArgs?.getOrNull(0)?.equals("1") ?: false
            val withPhoneNumbersOnly = selectionArgs?.getOrNull(1)?.equals("1") ?: true

            val mitFoto = context!!.contactsDB.getContacts()
                .filter { it.photo?.isNotEmpty() == true }
                .mapNotNull { it.id }
                .toHashSet()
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

    override fun onCreate() = true

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun getType(uri: Uri) = if (uri.pathSegments.firstOrNull() == FOTO) "image/jpeg" else ""
}
