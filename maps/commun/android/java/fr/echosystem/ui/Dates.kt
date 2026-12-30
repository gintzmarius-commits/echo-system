package fr.echosystem.ui

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private fun f(motif: String) = DateTimeFormatter.ofPattern(motif, Locale.FRENCH)
private val HEURE = f("HH:mm")
private val JOUR = f("EEE")
private val JOUR_LONG = f("EEEE")
private val MOIS = f("d MMM")
private val MOIS_LONG = f("d MMMM")
private val COMPLET = f("d MMM yyyy")
private val MOIS_AN = f("MMMM yyyy")
private val NAISSANCE = f("d MMMM yyyy")

private fun local(ms: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault())

fun heure(ms: Long): String = HEURE.format(local(ms))

/** Court, pour les listes : 14:32, hier, lun., 12 déc. */
fun quand(ms: Long): String {
    val d = local(ms)
    val auj = LocalDate.now()
    return when (ChronoUnit.DAYS.between(d.toLocalDate(), auj)) {
        in Long.MIN_VALUE..0 -> HEURE.format(d)
        1L -> "Hier"
        in 2..6 -> JOUR.format(d)
        else -> (if (d.year == auj.year) MOIS else COMPLET).format(d)
    }
}

/** Entre deux messages : Aujourd'hui 14:32. */
fun moment(ms: Long): String = "${jourDe(ms)} ${heure(ms)}"

/** Aujourd'hui, Hier, Lundi, 12 décembre, 12 déc. 2024. */
fun jourDe(ms: Long): String {
    val d = local(ms)
    val auj = LocalDate.now()
    return when (ChronoUnit.DAYS.between(d.toLocalDate(), auj)) {
        in Long.MIN_VALUE..0 -> "Aujourd'hui"
        1L -> "Hier"
        in 2..6 -> JOUR_LONG.format(d).replaceFirstChar { it.uppercase() }
        else -> (if (d.year == auj.year) MOIS_LONG else COMPLET).format(d)
    }
}

/** Décembre 2025 */
fun moisDe(ms: Long): String = MOIS_AN.format(local(ms)).replaceFirstChar { it.uppercase() }

fun memeJour(a: Long, b: Long) = local(a).toLocalDate() == local(b).toLocalDate()

/** Un anniversaire tel qu'Android le range : 1990-05-12, ou --05-12 sans l'année. */
fun joliDate(s: String): String = runCatching {
    if (s.startsWith("--")) MOIS_LONG.format(LocalDate.parse("2000-" + s.substring(2))) else NAISSANCE.format(LocalDate.parse(s.take(10)))
}.getOrDefault(s)

/** 4:07, ou 1:04:07. */
fun chrono(s: Long): String = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)

/** 3 min 12 s */
fun duree(s: Long): String = when {
    s < 60 -> "$s s"
    s < 3600 -> "${s / 60} min" + if (s % 60 > 0) " ${s % 60} s" else ""
    else -> "${s / 3600} h ${s / 60 % 60} min"
}
