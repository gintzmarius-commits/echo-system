package fr.echosystem

import android.Manifest
import android.accounts.Account
import android.content.ContentProviderOperation
import android.content.ContentProviderResult
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import android.provider.ContactsContract.CommonDataKinds.Note as NoteContact

/** Une ligne d'une fiche : un numéro, une adresse… id vaut 0 tant qu'elle n'est pas enregistrée. */
data class Ligne(val id: Long, val valeur: String, val type: Int, val etiquette: String = "", val modifiable: Boolean = true)

/** Un contact en entier. raw : la partie modifiable du contact, 0 pour un nouveau, -1 si rien n'est modifiable. */
data class Fiche(
    val id: Long = 0, val cle: String = "", val raw: Long = 0, val nom: String = "",
    val prenom: String = "", val famille: String = "", val entreprise: String = "", val poste: String = "",
    val nums: List<Ligne> = emptyList(), val mails: List<Ligne> = emptyList(), val adresses: List<Ligne> = emptyList(),
    val anniversaire: String = "", val note: String = "", val photo: String? = null, val favori: Boolean = false, val compte: String = "",
) {
    val existe get() = id != 0L
    val modifiable get() = raw >= 0

    fun json(): JSONObject {
        fun l(x: List<Ligne>, etiquette: (Ligne) -> String) = JSONArray(x.map {
            JSONObject().put("id", it.id).put("valeur", it.valeur).put("type", it.type).put("etiquette", etiquette(it)).put("modifiable", it.modifiable)
        })
        return JSONObject().put("id", id).put("nom", nom).put("prenom", prenom).put("famille", famille).put("entreprise", entreprise).put("poste", poste)
            .put("nums", l(nums, ::etiquetteNumero)).put("mails", l(mails, ::etiquetteMail)).put("adresses", l(adresses, ::etiquetteAdresse))
            .put("anniversaire", anniversaire).put("note", note).put("photo", photo ?: "").put("favori", favori).put("modifiable", modifiable).put("compte", compte)
    }

    /** Applique ce que le PC a modifié : il n'envoie que ce qu'il sait afficher. */
    fun avec(o: JSONObject): Fiche {
        fun l(cle: String, avant: List<Ligne>, type: Int) = o.optJSONArray(cle)?.objets()?.map { x ->
            val id = x.optLong("id")
            avant.firstOrNull { it.id == id && id != 0L }?.copy(valeur = x.getString("valeur")) ?: Ligne(0, x.getString("valeur"), type)
        } ?: avant
        return copy(
            prenom = o.optString("prenom", prenom), famille = o.optString("famille", famille), entreprise = o.optString("entreprise", entreprise),
            nums = l("nums", nums, Phone.TYPE_MOBILE), mails = l("mails", mails, Email.TYPE_HOME), adresses = l("adresses", adresses, StructuredPostal.TYPE_HOME),
            note = o.optString("note", note),
        )
    }
}

val TYPES_NUMERO = listOf(Phone.TYPE_MOBILE to "Mobile", Phone.TYPE_HOME to "Domicile", Phone.TYPE_WORK to "Travail", Phone.TYPE_OTHER to "Autre")
val TYPES_LIEU = listOf(Email.TYPE_HOME to "Personnel", Email.TYPE_WORK to "Travail", Email.TYPE_OTHER to "Autre")
fun etiquetteNumero(l: Ligne) = l.etiquette.ifEmpty { TYPES_NUMERO.firstOrNull { it.first == l.type }?.second ?: "Autre" }
fun etiquetteMail(l: Ligne) = l.etiquette.ifEmpty { TYPES_LIEU.firstOrNull { it.first == l.type }?.second ?: "Autre" }
fun etiquetteAdresse(l: Ligne) = l.etiquette.ifEmpty {
    when (l.type) { StructuredPostal.TYPE_HOME -> "Domicile"; StructuredPostal.TYPE_WORK -> "Travail"; else -> "Autre" }
}

/** Le répertoire d'Android, gardé en mémoire pour que les noms et les photos s'affichent tout de suite. */
class Repertoire(private val ctx: Context) {
    private val r = ctx.contentResolver
    val liste = MutableStateFlow<List<Personne>?>(null)
    @Volatile private var parNumero = emptyMap<String, Personne>()
    private val fond = Handler(HandlerThread("repertoire").apply { start() }.looper)
    private var observe = false
    var quandChange: () -> Unit = {}

    val permis get() = ctx.permis(Manifest.permission.READ_CONTACTS)

    /** Lit tout le répertoire en deux requêtes. À appeler hors du fil principal. */
    @Synchronized fun charger() {
        if (!permis) return
        if (!observe) {
            observe = true
            val relire = Runnable { charger() }
            r.registerContentObserver(ContactsContract.AUTHORITY_URI, true, object : ContentObserver(fond) {
                override fun onChange(selfChange: Boolean) { fond.removeCallbacks(relire); fond.postDelayed(relire, 400) }
            })
        }
        val nums = HashMap<Long, MutableList<String>>()
        r.query(Phone.CONTENT_URI, arrayOf(Phone.CONTACT_ID, Phone.NUMBER), null, null, null)?.use {
            while (it.moveToNext()) {
                val n = it.getString(1) ?: continue
                val l = nums.getOrPut(it.getLong(0)) { mutableListOf() }
                if (l.none { x -> memeNumero(x, n) }) l += n
            }
        }
        val l = ArrayList<Personne>()
        r.query(Contacts.CONTENT_URI, arrayOf(Contacts._ID, Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY, Contacts.PHOTO_ID, Contacts.STARRED, Contacts.PHOTO_FILE_ID), null, null, Contacts.SORT_KEY_PRIMARY)?.use {
            while (it.moveToNext()) {
                val nom = it.getString(2)?.trim().orEmpty()
                if (nom.isEmpty()) continue
                val id = it.getLong(0)
                l += Personne(id, it.getString(1) ?: "", nom, photo("c$id", it.getLong(3), it.getLong(5)), it.getInt(4) == 1, nums[id] ?: emptyList())
            }
        }
        val m = HashMap<String, Personne>()
        for (p in l) for (n in p.nums) m.putIfAbsent(cleNumero(n), p)
        parNumero = m
        if (l == liste.value) return
        liste.value = l
        quandChange()
    }

    fun assurer() { if (liste.value == null) charger() }

    /** L'image en grand change de numéro de fichier quand on la remplace, pas toujours de numéro tout court. */
    private fun photo(qui: String, numero: Long, fichier: Long) = if (numero > 0) "$qui.$numero$fichier" else null

    fun qui(num: String): Personne? = parNumero[cleNumero(num)]
    fun nom(num: String): String = qui(num)?.nom ?: if (num.isBlank()) "Inconnu" else joliNumero(num)

    /** Lit la fiche entière. null si le contact n'existe plus. */
    fun fiche(id: Long): Fiche? {
        var f = r.query(ContentUris.withAppendedId(Contacts.CONTENT_URI, id), arrayOf(Contacts.DISPLAY_NAME_PRIMARY, Contacts.LOOKUP_KEY, Contacts.PHOTO_ID, Contacts.STARRED, Contacts.PHOTO_FILE_ID), null, null, null)?.use {
            if (!it.moveToFirst()) null
            else Fiche(id = id, nom = it.getString(0) ?: "", cle = it.getString(1) ?: "", photo = photo("C$id", it.getLong(2), it.getLong(4)), favori = it.getInt(3) == 1)
        } ?: return null

        // Un contact rassemble souvent plusieurs sources : Google, WhatsApp… On ne modifie que celles qui l'acceptent.
        val raws = ArrayList<Triple<Long, String?, String?>>()
        r.query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID, RawContacts.ACCOUNT_TYPE, RawContacts.ACCOUNT_NAME), "${RawContacts.CONTACT_ID} = ? AND ${RawContacts.DELETED} = 0", arrayOf("$id"), null)?.use {
            while (it.moveToNext()) raws += Triple(it.getLong(0), it.getString(1), it.getString(2))
        }
        val libres = raws.filter { modifiable(it.second) }
        val principal = libres.firstOrNull { it.second == GOOGLE } ?: libres.firstOrNull()
        val rawsLibres = libres.map { it.first }.toSet()

        val nums = ArrayList<Ligne>(); val mails = ArrayList<Ligne>(); val adresses = ArrayList<Ligne>()
        var prenom = ""; var famille = ""; var entreprise = ""; var poste = ""; var anniversaire = ""; var note = ""
        r.query(Data.CONTENT_URI, arrayOf(Data._ID, Data.RAW_CONTACT_ID, Data.MIMETYPE, Data.DATA1, Data.DATA2, Data.DATA3, Data.DATA4), "${Data.CONTACT_ID} = ?", arrayOf("$id"), Data._ID)?.use {
            while (it.moveToNext()) {
                val libre = it.getLong(1) in rawsLibres
                val v = it.getString(3)?.trim().orEmpty()
                fun ajouter(l: MutableList<Ligne>, meme: (String, String) -> Boolean) {
                    if (v.isEmpty()) return
                    val i = l.indexOfFirst { x -> meme(x.valeur, v) }
                    val neuve = Ligne(it.getLong(0), v, it.getInt(4), if (it.getInt(4) == 0) it.getString(5) ?: "" else "", libre)
                    if (i < 0) l += neuve else if (libre && !l[i].modifiable) l[i] = neuve // la même en double : on garde celle qu'on peut modifier
                }
                when (it.getString(2)) {
                    Phone.CONTENT_ITEM_TYPE -> ajouter(nums, ::memeNumero)
                    Email.CONTENT_ITEM_TYPE -> ajouter(mails) { a, b -> a.equals(b, true) }
                    StructuredPostal.CONTENT_ITEM_TYPE -> ajouter(adresses) { a, b -> a == b }
                    StructuredName.CONTENT_ITEM_TYPE -> if (it.getLong(1) == principal?.first || prenom.isEmpty() && famille.isEmpty()) {
                        prenom = it.getString(4) ?: ""; famille = it.getString(5) ?: ""
                    }
                    Organization.CONTENT_ITEM_TYPE -> if (entreprise.isEmpty()) { entreprise = v; poste = it.getString(6) ?: "" }
                    Event.CONTENT_ITEM_TYPE -> if (it.getInt(4) == Event.TYPE_BIRTHDAY && anniversaire.isEmpty()) anniversaire = v
                    NoteContact.CONTENT_ITEM_TYPE -> if (note.isEmpty()) note = v
                }
            }
        }
        f = f.copy(
            raw = principal?.first ?: -1, prenom = prenom, famille = famille, entreprise = entreprise, poste = poste, nums = nums, mails = mails,
            adresses = adresses, anniversaire = anniversaire, note = note, compte = principal?.third ?: "",
        )
        return f
    }

    /** Enregistre la fiche et renvoie l'identifiant du contact. photo : null = inchangée, vide = retirée. */
    fun enregistrer(f: Fiche, photo: ByteArray? = null): Long {
        check(ctx.permis(Manifest.permission.WRITE_CONTACTS)) { "Autorise la modification des contacts sur le téléphone." }
        check(f.modifiable) { "Ce contact vient d'une autre appli, qui ne permet pas de le modifier." }
        val avant = if (f.existe) fiche(f.id) ?: error("Ce contact n'existe plus.") else Fiche()
        check(listOf(f.prenom, f.famille, f.entreprise).any(String::isNotBlank) || (f.nums + f.mails).any { it.valeur.isNotBlank() }) { "Écris au moins un nom ou un numéro." }
        val ops = ArrayList<ContentProviderOperation>()
        if (!f.existe) {
            val c = compteParDefaut()
            ops += ContentProviderOperation.newInsert(RawContacts.CONTENT_URI).withValue(RawContacts.ACCOUNT_TYPE, c?.type).withValue(RawContacts.ACCOUNT_NAME, c?.name).build()
        }

        fun inserer(type: String, valeurs: ContentValues) = ContentProviderOperation.newInsert(Data.CONTENT_URI).withValue(Data.MIMETYPE, type).withValues(valeurs).run {
            if (f.existe) withValue(Data.RAW_CONTACT_ID, f.raw) else withValueBackReference(Data.RAW_CONTACT_ID, 0)
            ops += build()
        }
        fun modifier(id: Long, valeurs: ContentValues) { ops += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(Data.CONTENT_URI, id)).withValues(valeurs).build() }
        fun retirer(id: Long) { ops += ContentProviderOperation.newDelete(ContentUris.withAppendedId(Data.CONTENT_URI, id)).build() }

        /** Une donnée unique par contact : nom, entreprise, note, anniversaire. */
        fun unique(type: String, change: Boolean, vide: Boolean, valeurs: ContentValues, filtre: String = "") {
            if (!change) return
            val id = if (f.existe) r.query(Data.CONTENT_URI, arrayOf(Data._ID), "${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ?$filtre", arrayOf("${f.raw}", type), null)?.use { if (it.moveToFirst()) it.getLong(0) else null } else null
            when {
                id == null -> if (!vide) inserer(type, valeurs)
                vide -> retirer(id)
                else -> modifier(id, valeurs)
            }
        }
        fun v(vararg x: Pair<String, Any?>) = ContentValues().apply { x.forEach { (k, y) -> if (y is Int) put(k, y) else put(k, y as String?) } }

        // On ne touche qu'au prénom et au nom : un deuxième prénom ou un titre déjà rempli reste en place.
        unique(StructuredName.CONTENT_ITEM_TYPE, f.prenom != avant.prenom || f.famille != avant.famille, false, v(StructuredName.GIVEN_NAME to f.prenom.trim(), StructuredName.FAMILY_NAME to f.famille.trim()))
        unique(Organization.CONTENT_ITEM_TYPE, f.entreprise != avant.entreprise || f.poste != avant.poste, f.entreprise.isBlank() && f.poste.isBlank(), v(Organization.COMPANY to f.entreprise.trim(), Organization.TITLE to f.poste.trim()))
        unique(NoteContact.CONTENT_ITEM_TYPE, f.note != avant.note, f.note.isBlank(), v(NoteContact.NOTE to f.note.trim()))
        unique(Event.CONTENT_ITEM_TYPE, f.anniversaire != avant.anniversaire, f.anniversaire.isBlank(), v(Event.START_DATE to f.anniversaire, Event.TYPE to Event.TYPE_BIRTHDAY), " AND ${Event.TYPE} = ${Event.TYPE_BIRTHDAY}")

        fun lignes(type: String, nouvelles: List<Ligne>, anciennes: List<Ligne>) {
            val restent = nouvelles.filter { it.valeur.isNotBlank() }
            for (a in anciennes) if (a.modifiable && restent.none { it.id == a.id }) retirer(a.id)
            for (n in restent) {
                val a = anciennes.firstOrNull { it.id == n.id && n.id != 0L }
                val vals = v(Data.DATA1 to n.valeur.trim(), Data.DATA2 to n.type).apply { if (n.type == 0) put(Data.DATA3, n.etiquette) }
                if (n.id == 0L) inserer(type, vals) else if (a != null && a.modifiable && a != n) modifier(n.id, vals)
            }
        }
        lignes(Phone.CONTENT_ITEM_TYPE, f.nums, avant.nums)
        lignes(Email.CONTENT_ITEM_TYPE, f.mails, avant.mails)
        lignes(StructuredPostal.CONTENT_ITEM_TYPE, f.adresses, avant.adresses)

        val res = if (ops.isEmpty()) emptyArray<ContentProviderResult>() else r.applyBatch(ContactsContract.AUTHORITY, ops)
        val raw = if (f.existe) f.raw else ContentUris.parseId(res[0].uri ?: error("Le contact n'a pas été créé."))
        if (photo != null) {
            if (photo.isEmpty()) r.delete(Data.CONTENT_URI, "${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ?", arrayOf("$raw", ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE))
            else {
                val uri = Uri.withAppendedPath(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw), RawContacts.DisplayPhoto.CONTENT_DIRECTORY)
                (r.openAssetFileDescriptor(uri, "rw") ?: error("La photo n'a pas été enregistrée.")).use { a -> a.createOutputStream().use { it.write(photo) } }
            }
        }
        val id = r.query(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw), arrayOf(RawContacts.CONTACT_ID), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else null } ?: f.id
        charger()
        return id
    }

    fun favori(id: Long, oui: Boolean) {
        r.update(ContentUris.withAppendedId(Contacts.CONTENT_URI, id), ContentValues().apply { put(Contacts.STARRED, if (oui) 1 else 0) }, null, null)
        charger()
    }

    fun supprimer(f: Fiche) {
        r.delete(Uri.withAppendedPath(Contacts.CONTENT_LOOKUP_URI, f.cle), null, null)
        charger()
    }

    /** Les applis comme WhatsApp ajoutent des fiches en lecture seule : leur synchronisation n'envoie rien. */
    private fun modifiable(type: String?): Boolean =
        type == null || ContentResolver.getSyncAdapterTypes().firstOrNull { it.accountType == type && it.authority == ContactsContract.AUTHORITY }?.supportsUploading() ?: true

    /** Les nouveaux contacts vont dans le compte choisi dans les réglages d'Android, sinon dans le compte modifiable qui en contient déjà le plus. */
    private fun compteParDefaut(): Account? {
        runCatching {
            if (Build.VERSION.SDK_INT >= 36) RawContacts.DefaultAccount.getDefaultAccountForNewContacts(r).account
            else if (Build.VERSION.SDK_INT >= 33) ContactsContract.Settings.getDefaultAccount(r) else null
        }.getOrNull()?.let { return it }
        val n = HashMap<Account?, Int>()
        r.query(RawContacts.CONTENT_URI, arrayOf(RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE), "${RawContacts.DELETED} = 0", null, null)?.use {
            while (it.moveToNext()) {
                val nom = it.getString(0); val type = it.getString(1)
                if (modifiable(type)) n.merge(if (nom != null && type != null) Account(nom, type) else null, 1, Int::plus)
            }
        }
        return n.maxByOrNull { it.value }?.key
    }

    companion object {
        private const val GOOGLE = "com.google"
        fun flux(ctx: Context, id: Long, grande: Boolean): InputStream? =
            Contacts.openContactPhotoInputStream(ctx.contentResolver, ContentUris.withAppendedId(Contacts.CONTENT_URI, id), grande)
    }
}
