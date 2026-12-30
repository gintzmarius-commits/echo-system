package fr.echosystem

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject

fun JSONArray.objets(): List<JSONObject> = List(length()) { getJSONObject(it) }

fun sansAccent(s: String): String = if (s.all { it.code < 128 }) s else Normalizer.normalize(s, Normalizer.Form.NFD).replace(ACCENTS, "")
private val ACCENTS = Regex("\\p{M}+")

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
