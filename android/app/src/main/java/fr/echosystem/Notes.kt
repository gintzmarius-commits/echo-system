package fr.echosystem

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** app vide = Google Messages (RCS). id est négatif pour ne jamais croiser un fil de SMS. */
class Conversation(val cle: String, val app: String, val nom: String, val num: String, val groupe: Boolean, val date: Long = 0, val texte: String = "", val nonlu: Boolean = false) {
    val id: Long get() = -1L - (cle.hashCode().toLong() and 0xffffffffL)
}

/** piece : le type d'une photo reçue avec sa notification, rangée dans notes/<id>. */
class Note(val id: Long, val de: String, val texte: String, val date: Long, val moi: Boolean, val piece: String? = null)

/** Les messages qu'Android ne range nulle part (RCS…), notés au passage de leur notification. */
class Notes(private val ctx: Context) : SQLiteOpenHelper(ctx, "notes.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY, cle TEXT, app TEXT, nom TEXT, num TEXT, groupe INTEGER, de TEXT, texte TEXT, date INTEGER, moi INTEGER, lu INTEGER, piece TEXT, UNIQUE(cle, date, texte, moi))")
        db.execSQL("CREATE INDEX parDate ON notes (cle, date)")
    }

    override fun onUpgrade(db: SQLiteDatabase, a: Int, b: Int) {
        if (a < 2) db.execSQL("ALTER TABLE notes ADD COLUMN piece TEXT")
        if (a < 3) effacer(db, "app = 'WhatsApp'", emptyArray())
    }

    private fun effacer(db: SQLiteDatabase, ou: String, args: Array<String>) {
        db.rawQuery("SELECT id FROM notes WHERE piece IS NOT NULL AND $ou", args).use { while (it.moveToNext()) Medias.oublier(ctx, it.getLong(0)) }
        db.delete("notes", ou, args)
    }

    /** Efface pour de bon les messages de cette conversation, jusqu'à cette date. */
    fun effacer(cle: String, jusque: Long) = effacer(writableDatabase, "cle = ? AND date <= ?", arrayOf(cle, "$jusque"))

    /** Renvoie l'identifiant de la note, ou null si ce message était déjà noté. */
    fun ajouter(c: Conversation, de: String, texte: String, date: Long, moi: Boolean, piece: String? = null): Long? =
        writableDatabase.insertWithOnConflict("notes", null, ContentValues().apply {
            put("cle", c.cle); put("app", c.app); put("nom", c.nom); put("num", c.num); put("groupe", if (c.groupe) 1 else 0)
            put("de", de); put("texte", texte); put("date", date); put("moi", if (moi) 1 else 0); put("lu", if (moi) 1 else 0); put("piece", piece)
        }, SQLiteDatabase.CONFLICT_IGNORE).takeIf { it != -1L }

    /** Une photo reçue revient avec chaque nouvelle notification, parfois sous un autre texte. */
    fun existe(c: Conversation, date: Long, moi: Boolean): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM notes WHERE cle = ? AND date = ? AND moi = ?", arrayOf(c.cle, "$date", if (moi) "1" else "0")).use { it.moveToFirst() }

    /** Le type de la pièce rangée avec cette note. */
    fun type(id: Long): String? = readableDatabase.rawQuery("SELECT piece FROM notes WHERE id = ?", arrayOf("$id")).use { if (it.moveToFirst()) it.getString(0) else null }

    fun lu(cle: String) = writableDatabase.execSQL("UPDATE notes SET lu = 1 WHERE cle = ?", arrayOf(cle))

    // Avec MAX(date), SQLite prend les autres colonnes sur la ligne la plus récente.
    fun conversations(): List<Conversation> =
        readableDatabase.rawQuery("SELECT cle, app, nom, num, groupe, MAX(date), texte, lu, piece FROM notes GROUP BY cle", null).use { c ->
            generateSequence { if (c.moveToNext()) Conversation(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4) == 1, c.getLong(5), c.getString(6).ifEmpty { Piece("", c.getString(8) ?: "image/").nature }, c.getInt(7) == 0) else null }.toList()
        }

    fun messages(conv: Conversation, avant: Long, max: Int): List<Note> =
        readableDatabase.rawQuery("SELECT id, de, texte, date, moi, piece FROM notes WHERE cle = ? AND date <= ? ORDER BY date DESC LIMIT $max", arrayOf(conv.cle, "$avant")).use { c ->
            generateSequence { if (c.moveToNext()) Note(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4) == 1, c.getString(5)) else null }.toList()
        }

    /** motif : pour LIKE, avec « ! » comme échappement. */
    fun chercher(motif: String): List<Pair<Conversation, Note>> =
        readableDatabase.rawQuery("SELECT cle, app, nom, num, groupe, id, de, texte, date, moi FROM notes WHERE texte LIKE ? ESCAPE '!' ORDER BY date DESC LIMIT 60", arrayOf(motif)).use { c ->
            generateSequence { if (c.moveToNext()) Conversation(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4) == 1) to Note(c.getLong(5), c.getString(6), c.getString(7), c.getLong(8), c.getInt(9) == 1) else null }.toList()
        }
}
