package app.carlens

import android.content.Context
import android.graphics.Bitmap
import app.carlens.core.GarageBook
import java.io.File
import java.io.FileOutputStream

/** Garage on disk: one JSON file plus a small JPEG thumbnail per car. */
class GarageStore(context: Context) {
    private val dir: File = context.filesDir
    private val file = File(dir, "garage.json")
    private val thumbDir = File(dir, "thumbs").apply { mkdirs() }

    @Synchronized
    fun load(): GarageBook {
        return try {
            if (file.exists()) GarageBook.fromJsonString(file.readText()) else GarageBook()
        } catch (e: Exception) {
            GarageBook()
        }
    }

    @Synchronized
    fun save(book: GarageBook) {
        val tmp = File(dir, "garage.json.tmp")
        tmp.writeText(book.toJsonString())
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    fun thumbFile(name: String): File = File(thumbDir, name)

    fun saveThumb(name: String, bmp: Bitmap) {
        FileOutputStream(thumbFile(name)).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        }
    }

    fun deleteThumb(name: String?) {
        if (name != null) thumbFile(name).delete()
    }
}
