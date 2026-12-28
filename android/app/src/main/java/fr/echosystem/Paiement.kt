package fr.echosystem

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.nfc.cardemulation.HostApduService
import android.nfc.cardemulation.OffHostApduService
import android.os.Build

/**
 * Qui paie quand on approche le téléphone d'un terminal. Les banques ne répondent qu'aux applis avec qui elles ont un contrat :
 * Echo-pay montre l'écran, et l'appli de paiement par défaut du téléphone fait le reste, même fermée.
 */
object Paiement {
    const val WALLET = "com.google.android.apps.walletnfcrel"

    enum class Etat { SANS_NFC, COUPE, INTROUVABLE, PRET }
    /** [nom] et [paquet] : l'appli qui paie, si on la connaît. */
    class Situation(val etat: Etat, val nom: String = "Google Wallet", val paquet: String = WALLET)

    /** Pour les essais : un émulateur n'a pas de puce NFC. */
    var simulee: Situation? = null

    fun situation(ctx: Context): Situation {
        simulee?.let { return it }
        val pm = ctx.packageManager
        val nfc = NfcAdapter.getDefaultAdapter(ctx)?.takeIf { pm.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION) } ?: return Situation(Etat.SANS_NFC)
        if (!nfc.isEnabled) return Situation(Etat.COUPE)
        val cartes = CardEmulation.getInstance(nfc)
        val defaut = listOf(HostApduService.SERVICE_INTERFACE, OffHostApduService.SERVICE_INTERFACE).flatMap { pm.queryIntentServices(Intent(it), 0) }.map { it.serviceInfo }
            .firstOrNull { runCatching { cartes.isDefaultServiceForCategory(ComponentName(it.packageName, it.name), CardEmulation.CATEGORY_PAYMENT) }.getOrDefault(false) }?.packageName
        // Google Wallet paie par un service rangé dans les services Google Play.
        if (defaut != null && defaut != "com.google.android.gms" && defaut != WALLET) return Situation(Etat.PRET, runCatching { pm.getApplicationLabel(pm.getApplicationInfo(defaut, 0)).toString() }.getOrDefault("Ton appli de paiement"), defaut)
        if (defaut != null) return Situation(Etat.PRET)
        val dit = if (Build.VERSION.SDK_INT >= 31) runCatching { cartes.descriptionForPreferredPaymentService?.toString() }.getOrNull() else null
        return if (dit.isNullOrBlank()) Situation(Etat.INTROUVABLE) else Situation(Etat.PRET, dit)
    }
}
