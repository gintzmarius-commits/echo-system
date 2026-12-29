package fr.echosystem

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.ContextCompat
import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject

/** Quelqu'un du répertoire, en version courte pour les listes. photo : identifiant lu par Medias. */
data class Personne(val id: Long, val cle: String, val nom: String, val photo: String?, val favori: Boolean, val nums: List<String>) {
    /** La lettre sous laquelle le répertoire range ce nom. */
    val lettre: Char = sansAccent(nom.trimStart().take(1)).uppercase().firstOrNull()?.takeIf { it in 'A'..'Z' } ?: '#'
}

data class Fil(
    val id: Long, val nums: List<String>, val nom: String, val photo: String?, val extrait: String, val date: Long, val nonlu: Boolean,
    /** Vide pour les SMS, MMS et RCS ; sinon le nom de l'autre messagerie. */
    val app: String = "",
    /** On ne peut répondre que par le bouton de la notification. */
    val rep: Boolean = false,
) {
    val groupe get() = nums.size > 1

    fun json(): JSONObject = JSONObject().put("id", id).put("nums", JSONArray(nums)).put("nom", nom).put("photo", photo ?: "")
        .put("extrait", extrait).put("date", date).put("nonlus", if (nonlu) 1 else 0).put("app", app).put("rep", rep)

    companion object {
        fun lire(o: JSONObject) = Fil(
            o.getLong("id"), o.getJSONArray("nums").textes(), o.getString("nom"), o.getString("photo").ifEmpty { null },
            o.getString("extrait"), o.getLong("date"), o.getInt("nonlus") > 0, o.getString("app"), o.getBoolean("rep"),
        )
    }
}

enum class Sens { RECU, ENVOYE, ENCOURS, ECHEC }

/** Une pièce jointe. l et h valent 0 si ce n'est pas une image. */
data class Piece(val id: String, val type: String, val nom: String = "", val l: Int = 0, val h: Int = 0) {
    val image get() = type.startsWith("image/")
    val video get() = type.startsWith("video/")
    val son get() = type.startsWith("audio/") || type == "application/ogg"
    val pdf get() = "pdf" in type
    /** Un texte qu'on sait montrer tel quel. */
    val texte get() = type.startsWith("text/") && "vcard" !in type && "calendar" !in type || type.endsWith("json") || type.endsWith("xml") || TEXTES.any { nom.endsWith(it, true) }
    val nature get() = when {
        image -> "Photo"
        video -> "Vidéo"
        son -> "Message vocal"
        "vcard" in type -> "Contact"
        pdf -> "Document PDF"
        texte -> "Texte"
        else -> "Fichier"
    }
    fun json(): JSONObject = JSONObject().put("id", id).put("type", type).put("nom", nom).put("l", l).put("h", h)

    private companion object { val TEXTES = listOf(".txt", ".csv", ".log", ".md", ".json", ".xml", ".ini") }
}

/**
 * Un message qui vient d'arriver, à montrer dans une goutte de verre (ui/Annonce.kt).
 * fil 0 : ce sont les écouteurs qui arrivent ou, s'il y a [image] et [ouvrir], la notification d'une autre appli.
 */
data class Annonce(val fil: Long, val nom: String, val texte: String, val photo: String?, val groupe: Boolean = false, val app: String = "", val image: Bitmap? = null, val ouvrir: (() -> Unit)? = null)

/**
 * L'allure d'une conversation. couleur : son rang dans COULEURS (ui/Allure.kt), 0 pour celle de l'appli.
 * fond : vide, le nom d'un des dessins proposés, ou « photo: » suivi d'un identifiant lu par Medias.
 */
data class Apparence(val couleur: Int = 0, val fond: String = "") {
    val photo get() = if (fond.startsWith("photo:")) fond.substring(6) else null
    /** Une photo impose ses couleurs : sur une photo sombre, la conversation passe en mode nuit. Null si ce n'est pas une photo. */
    val sombre get() = photo?.endsWith(".1")
}

data class Message(
    val cle: String, val sens: Sens, val date: Long, val texte: String, val pieces: List<Piece> = emptyList(),
    val de: String = "", val erreur: String? = null,
) {
    val moi get() = sens != Sens.RECU
    fun json(): JSONObject = JSONObject().put("cle", cle).put("sens", sens.name.lowercase()).put("date", date).put("texte", texte)
        .put("pieces", JSONArray(pieces.map(Piece::json))).put("de", de)
}

class Page(val liste: List<Message>, val suite: Boolean)

/** Un appel du journal. nombre : combien d'appels à la suite avec la même personne. */
data class Appel(val id: Long, val num: String, val type: Int, val date: Long, val duree: Long, val nombre: Int)

fun JSONArray.textes(): List<String> = List(length()) { getString(it) }
fun JSONArray.objets(): List<JSONObject> = List(length()) { getJSONObject(it) }

fun sansAccent(s: String): String = if (s.all { it.code < 128 }) s else Normalizer.normalize(s, Normalizer.Form.NFD).replace(ACCENTS, "")
private val ACCENTS = Regex("\\p{M}+")

/** +33 6 12… et 06 12… ont la même clé. */
fun cleNumero(n: String): String {
    val d = n.filter(Char::isDigit)
    return when {
        d.length >= 9 -> d.takeLast(9)
        d.isNotEmpty() && n.none(Char::isLetter) -> d
        else -> n.trim().lowercase()
    }
}

fun memeNumero(a: String, b: String): Boolean = a.isNotBlank() && cleNumero(a) == cleNumero(b)

/** Un vrai numéro, à qui on peut répondre (et pas « Chronopost »). */
fun estNumero(n: String): Boolean = n.any(Char::isDigit) && n.none(Char::isLetter)

/** 0612345678 devient 06 12 34 56 78. Les numéros qu'on ne sait pas découper restent tels quels. */
fun joliNumero(n: String): String {
    val d = n.filter { it.isDigit() || it == '+' }
    val fr = when {
        d.length == 10 && d[0] == '0' -> d
        d.length == 12 && d.startsWith("+33") -> "0" + d.substring(3)
        else -> return n
    }
    return fr.chunked(2).joinToString(" ")
}

fun Context.permis(vararg p: String): Boolean = p.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

fun numeroUri(num: String): Uri = Uri.fromParts("tel", num, null)
