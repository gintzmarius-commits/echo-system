package fr.echosystem

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** app vide = Google Messages (RCS). id est négatif pour ne jamais croiser un fil de SMS. */
class Conversation(val cle: String, val app: String, val nom: String, val num: String, val groupe: Boolean, val date: Long = 0, val texte: String = "", val nonlu: Boolean = false) {
    val id: Long get() = -1L - (cle.hashCode().toLong() and 0xffffffffL)
}

class Note(val id: Long, val de: String, val texte: String, val date: Long, val moi: Boolean)

/** Les messages qu'Android ne range nulle part (RCS…), notés au passage de leur notification. */
class Notes(ctx: Context) : SQLiteOpenHelper(ctx, "notes.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY, cle TEXT, app TEXT, nom TEXT, num TEXT, groupe INTEGER, de TEXT, texte TEXT, date INTEGER, moi INTEGER, lu INTEGER, UNIQUE(cle, date, texte, moi))")
        db.execSQL("CREATE INDEX parDate ON notes (cle, date)")
    }

    override fun onUpgrade(db: SQLiteDatabase, a: Int, b: Int) = Unit

    /** Renvoie false si ce message était déjà noté. */
    fun ajouter(c: Conversation, de: String, texte: String, date: Long, moi: Boolean): Boolean =
        writableDatabase.insertWithOnConflict("notes", null, ContentValues().apply {
            put("cle", c.cle); put("app", c.app); put("nom", c.nom); put("num", c.num); put("groupe", if (c.groupe) 1 else 0)
            put("de", de); put("texte", texte); put("date", date); put("moi", if (moi) 1 else 0); put("lu", if (moi) 1 else 0)
        }, SQLiteDatabase.CONFLICT_IGNORE) != -1L

    fun lu(cle: String) = writableDatabase.execSQL("UPDATE notes SET lu = 1 WHERE cle = ?", arrayOf(cle))

    // Avec MAX(date), SQLite prend les autres colonnes sur la ligne la plus récente.
    fun conversations(): List<Conversation> =
        readableDatabase.rawQuery("SELECT cle, app, nom, num, groupe, MAX(date), texte, lu FROM notes GROUP BY cle", null).use { c ->
            generateSequence { if (c.moveToNext()) Conversation(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4) == 1, c.getLong(5), c.getString(6), c.getInt(7) == 0) else null }.toList()
        }

    fun messages(conv: Conversation, avant: Long, max: Int): List<Note> =
        readableDatabase.rawQuery("SELECT id, de, texte, date, moi FROM notes WHERE cle = ? AND date <= ? ORDER BY date DESC LIMIT $max", arrayOf(conv.cle, "$avant")).use { c ->
            generateSequence { if (c.moveToNext()) Note(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4) == 1) else null }.toList()
        }
}
