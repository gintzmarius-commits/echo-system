package fr.echosystem

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog.Calls
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import android.provider.Telephony
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import com.google.zxing.BarcodeFormat
import fr.echosystem.ui.Fluidite
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sin

/** Relie sans caméra (code), prend cet appareil Bluetooth pour le PC (pc), remplace le canal Bluetooth par une prise réseau (bt), publie une notification de RCS (rcs, num) ou d'une autre appli (autre, appel), appaire un casque (casque), joue de la musique (musique), ou remplit un téléphone vide (semer). */
class EssaiActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val e = application as Echo
        intent.getStringExtra("bt")?.let { a -> Bluetooth.simulee = { java.net.Socket(a.substringBefore(':'), a.substringAfter(':').toInt()).let { s -> object : java.net.Socket() {
            override fun connect(x: java.net.SocketAddress?, d: Int) = Unit
            override fun getInputStream() = s.getInputStream()
            override fun getOutputStream() = s.getOutputStream()
            override fun close() = s.close()
        } } } }
        intent.getStringExtra("code")?.let { e.relier(Association.depuisQR(it)!!) }
        intent.getStringExtra("pc")?.let { Reglages.bt(this, it) }
        intent.getStringExtra("casque")?.let { Log.i("Echo", "appairage : ${Bluetooth.radio(this)?.getRemoteDevice(it)?.createBond()}") }
        if (intent.hasExtra("musique")) musique()
        intent.getIntExtra("niveau", -1).let { if (it >= 0) Fluidite.niveau = it }
        intent.getStringExtra("carte")?.let { Plan.simule = it }
        intent.getStringExtra("paiement")?.let { Paiement.simulee = Paiement.Situation(Paiement.Etat.valueOf(it)) }
        intent.getStringExtra("autre")?.let { autre(it, intent.hasExtra("appel")) }
        intent.getStringExtra("rcs")?.let { rcs(it, intent.getStringExtra("num")!!) }
        // On reste à l'écran pendant le travail : Android gèle les applis passées derrière.
        val pay = intent.hasExtra("cartes")
        if (b == null && (pay || intent.hasExtra("semer"))) thread { // une seule fois, même si Android recrée la page
            runCatching { if (pay) cartes(e) else semer(e) }.onSuccess { Log.i("Echo", if (pay) "cartes rangées" else "semis fini") }.onFailure { Log.e("Echo", "semis raté", it) }
            runOnUiThread(::finish)
        } else if (b == null) finish()
    }

    /** De la musique comme en joue Spotify : une session qu'on peut mettre en pause. */
    private fun musique() {
        session?.let { return it.controller.transportControls.play() } // une seule musique : sinon, en couper une laisserait jouer les autres
        val son = ShortArray(44100) { (3000 * sin(it * .05)).toInt().toShort() }
        val piste = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()).setTransferMode(AudioTrack.MODE_STATIC)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(44100).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(son.size * 2).build()
        piste.write(son, 0, son.size)
        piste.setLoopPoints(0, son.size, -1)
        val session = MediaSession(applicationContext, "essai").also { session = it }
        fun jouer(oui: Boolean) {
            if (oui) piste.play() else piste.pause()
            session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE).setState(if (oui) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 0, 1f).build())
            Log.i("Echo", "musique : ${if (oui) "joue" else "en pause"}")
        }
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = jouer(true)
            override fun onPause() = jouer(false)
        })
        session.isActive = true
        jouer(true)
    }

    private fun rcs(texte: String, num: String) {
        val g = getSystemService(NotificationManager::class.java)
        g.createNotificationChannel(NotificationChannel("essai", "Essai", NotificationManager.IMPORTANCE_DEFAULT))
        val lui = Person.Builder().setName(num).setUri("tel:$num").build()
        val (fichier, photo) = Medias.fichier(this, "rcs.jpg")
        fichier.writeBytes(image(800, 600, 0xFF6E3AD6.toInt(), 0xFFFFC79A.toInt()))
        val rep = PendingIntent.getBroadcast(this, 0, Intent(this, EssaiReponse::class.java), PendingIntent.FLAG_MUTABLE)
        g.notify(77, NotificationCompat.Builder(this, "essai").setSmallIcon(R.drawable.ic_petit)
            .setStyle(NotificationCompat.MessagingStyle(Person.Builder().setName("Moi").build())
                .addMessage(NotificationCompat.MessagingStyle.Message("Photo", System.currentTimeMillis() - 500, lui).setData("image/jpeg", photo))
                .addMessage(texte, System.currentTimeMillis(), lui))
            .addAction(NotificationCompat.Action.Builder(null, "Répondre", rep).addRemoteInput(RemoteInput.Builder("texte").setLabel("Répondre").build()).build())
            .build())
    }

    /** La notification d'une autre appli, qui veut faire surgir sa bulle : « canal|titre|texte ». */
    private fun autre(t: String, appel: Boolean) {
        val (canal, titre, texte) = t.split('|')
        val g = getSystemService(NotificationManager::class.java)
        g.createNotificationChannel(NotificationChannel(canal, "Essai $canal", NotificationManager.IMPORTANCE_HIGH))
        val ouvrir = PendingIntent.getActivity(this, 0, Intent(android.provider.Settings.ACTION_SETTINGS), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, canal).setSmallIcon(R.drawable.ic_petit).setContentTitle(titre).setContentText(texte).setContentIntent(ouvrir).setAutoCancel(true)
        if (appel) n.setCategory(NotificationCompat.CATEGORY_CALL).setFullScreenIntent(ouvrir, true)
        g.notify(titre.hashCode(), n.build())
    }

    /** Des cartes inventées, dont une lue dans une image et un billet lu dans un PDF, comme le ferait « Choisir une image ou un PDF ». */
    private fun cartes(e: Echo) {
        fun dessin(c: Canvas, code: String, f: BarcodeFormat, pas: Float) {
            val m = Codes.dessiner(code, f)
            for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) c.drawRect(60 + x * pas, 60 + y * pas, 60 + (x + 1) * pas, 60 + (y + 1) * pas, Paint())
        }
        val billet = String(CharArray(150) { (it * 11 % 256).toChar() })
        val (png, lienPng) = Medias.fichier(this, "capture.png")
        Bitmap.createBitmap(700, 700, Bitmap.Config.ARGB_8888).also { dessin(Canvas(it), "PISCINE-20418", BarcodeFormat.QR_CODE, 12f) }.compress(Bitmap.CompressFormat.PNG, 100, png.outputStream()) // fond transparent
        val (pdf, lienPdf) = Medias.fichier(this, "billet.pdf")
        android.graphics.pdf.PdfDocument().run {
            repeat(2) { n -> startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, n + 1).create()).also { if (n == 1) dessin(it.canvas, billet, BarcodeFormat.AZTEC, 3f) }.let(::finishPage) }
            pdf.outputStream().use(::writeTo)
            close()
        }
        val lus = listOf(lienPng, lienPdf).map { Medias.code(this, "$it") ?: error("rien lu dans $it") }
        check(lus[0].text == "PISCINE-20418" && lus[1].text == billet && lus[1].barcodeFormat == BarcodeFormat.AZTEC) { "mal lu" }
        fun carte(nom: String, note: String, code: String, f: BarcodeFormat, couleur: Int) = e.portefeuille.enregistrer(Carte(0, nom, note, code, f, couleur))
        carte("Boulangerie du port", "10e baguette offerte", "3017620422003", BarcodeFormat.EAN_13, 4)
        carte("Médiathèque", "Jusqu'au 30 juin", "20418000731", BarcodeFormat.CODE_128, 7)
        carte("Piscine", "8 entrées", lus[0].text, lus[0].barcodeFormat, 8)
        carte("Train pour Montpellier", "Samedi 14 h 12, voiture 4, place 61", lus[1].text, lus[1].barcodeFormat, 1)
        check(Portefeuille(this).cartes.value == e.portefeuille.cartes.value) { "mal relues" }
    }

    private fun image(l: Int, h: Int, a: Int, b: Int): ByteArray {
        val i = Bitmap.createBitmap(l, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(i)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), a, b, Shader.TileMode.CLAMP) })
        c.drawCircle(l * .72f, h * .3f, l * .13f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        for (k in 0..2) c.drawCircle(l * (.15f + .4f * k), h * (1.12f + .06f * k), l * .42f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 10, 40 + 30 * k, 60) })
        return ByteArrayOutputStream().also { i.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    /** Des contacts créés par notre propre code, puis des messages, une photo et des appels écrits dans la base d'Android. */
    private fun semer(e: Echo) {
        val gens = listOf("Inès Martin" to "0639981201", "Lucas Bernard" to "0639981202", "Maman" to "0639981203", "Yanis Petit" to "0639981205", "Chloé Robert" to "0639981206", "Hugo Durand" to "0639981207",
            "Zoé Laurent" to "0639981208", "Adam Faure" to "0639981209", "Léa Moreau" to "0639981210", "Nathan Girard" to "0639981211", "Sarah Benali" to "0639981212", "Tom Rousseau" to "0639981213")
        for ((i, x) in gens.withIndex()) {
            val (nom, num) = x
            val f = Fiche(prenom = nom.substringBefore(' '), famille = nom.substringAfter(' ', ""), nums = listOf(Ligne(0, num, 2)),
                mails = if (i == 0) listOf(Ligne(0, "ines.martin@example.com", 1)) else emptyList(), entreprise = if (i == 0) "Lycée Paul-Valéry" else "", anniversaire = if (i == 0) "2008-05-12" else "")
            val id = e.repertoire.enregistrer(f, if (i == 1) image(600, 600, 0xFFFFB36B.toInt(), 0xFFE0567A.toInt()) else null)
            if (i in listOf(0, 1, 2, 4)) e.repertoire.favori(id, true)
        }
        // Une photo remplacée doit changer de numéro, sinon l'ancienne resterait affichée. Android la range un peu après l'enregistrement.
        fun photo(avant: String?): String { repeat(100) { e.repertoire.charger(); e.repertoire.qui("0639981202")?.photo?.takeIf { it != avant }?.let { return it }; Thread.sleep(100) }; error("photo pas renumérotée : $avant") }
        val vieille = photo(null)
        e.repertoire.enregistrer(e.repertoire.fiche(e.repertoire.qui("0639981202")!!.id)!!, image(600, 600, 0xFF3FB6A8.toInt(), 0xFF2D5BD8.toInt()))
        Log.i("Echo", "photo : $vieille puis ${photo(vieille)}")
        val t0 = System.currentTimeMillis()
        val r = contentResolver
        // de quoi faire défiler : 60 personnes et leurs conversations, dans le bas de la liste
        val noms = "Alice Amine Anaïs Antoine Baptiste Camille Clara David Elsa Emma Enzo Fatou Gabriel Hana Iris Jade Jules Karim Lina Louis Manon Marc Mehdi Mila Nina Noé Ousmane Paul Rayan Rose".split(" ")
        val ops = ArrayList<ContentProviderOperation>()
        for (i in 0 until 60) {
            val n = ops.size
            ops += ContentProviderOperation.newInsert(RawContacts.CONTENT_URI).withValue(RawContacts.ACCOUNT_TYPE, null).withValue(RawContacts.ACCOUNT_NAME, null).build()
            ops += ContentProviderOperation.newInsert(Data.CONTENT_URI).withValueBackReference(Data.RAW_CONTACT_ID, n).withValue(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE).withValue(StructuredName.DISPLAY_NAME, noms[i % 30] + if (i < 30) " Roux" else " Blanc").build()
            ops += ContentProviderOperation.newInsert(Data.CONTENT_URI).withValueBackReference(Data.RAW_CONTACT_ID, n).withValue(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE).withValue(Phone.NUMBER, "06399813%02d".format(i)).withValue(Phone.TYPE, 2).build()
        }
        r.applyBatch(ContactsContract.AUTHORITY, ops)
        r.bulkInsert(Telephony.Sms.CONTENT_URI, Array(60) { i ->
            ContentValues().apply { val num = "06399813%02d".format(i); put("address", num); put("body", "Message numéro $i, pour voir défiler la liste"); put("type", 1 + i % 2); put("date", t0 - 864e5.toLong() * (20 + i)); put("read", 1); put("seen", 1); put("thread_id", Telephony.Threads.getOrCreateThreadId(this@EssaiActivity, num)) }
        })
        r.bulkInsert(Telephony.Sms.CONTENT_URI, Array(150) { i ->
            ContentValues().apply { put("address", "0639981201"); put("body", if (i % 7 == 0) "Un message un peu plus long que les autres, pour que les bulles prennent plusieurs lignes comme dans une vraie conversation." else "Ancien message $i"); put("type", 1 + i % 3 % 2); put("date", t0 - 6 * 3_600_000L - i * 1_900_000L); put("read", 1); put("seen", 1); put("thread_id", Telephony.Threads.getOrCreateThreadId(this@EssaiActivity, "0639981201")) }
        })
        fun sms(num: String, texte: String, recu: Boolean, minutes: Long, lu: Boolean = true) = r.insert(Telephony.Sms.CONTENT_URI, ContentValues().apply {
            put("address", num); put("body", texte); put("type", if (recu) 1 else 2); put("date", t0 - minutes * 60_000); put("read", if (lu) 1 else 0); put("seen", 1)
            put("thread_id", Telephony.Threads.getOrCreateThreadId(this@EssaiActivity, num))
        })
        sms("0639981201", "Tu viens au ciné samedi ?", true, 190)
        sms("0639981201", "Oui ! C'est à quelle heure ?", false, 186)
        sms("0639981201", "20 h 15, on se retrouve devant", true, 184)
        sms("0639981201", "Et prends les billets ici : https://example.com/seance", true, 184)
        sms("0639981201", "Parfait, à samedi", false, 180)
        sms("0639981201", "😄", false, 180)
        sms("0639981202", "Je te rappelle au 06 39 98 12 09", true, 600)
        sms("0639981203", "N'oublie pas le pain en rentrant", true, 34, false)
        sms("0639981205", "Le code du portail a changé, c'est le 4821 maintenant. Tu peux passer par le jardin si jamais ça ne marche pas, je laisse ouvert jusqu'à 19 h.", true, 1500)
        sms("0639981206", "Merci pour hier, c'était super", false, 2900)
        sms("0639981207", "On joue ce soir ?", true, 4400)
        sms("Chronopost", "Votre colis arrive demain entre 9 h et 12 h.", true, 5900)
        sms("0639981208", "Ok ça marche", false, 9000)
        sms("0639981210", "Bien arrivée !", true, 20000)
        mms("0639981201", "Regarde la vue", image(1200, 900, 0xFF2D7BD8.toInt(), 0xFFFFC79A.toInt()), "image/jpeg", "vue.jpg", t0 - 20 * 60_000)
        // de quoi essayer le lecteur
        fun joint(nom: String) = assets.open(nom).use { it.readBytes() }
        mms("0639981212", "", vocal(9), "audio/amr", "vocal.amr", t0 - 55 * 60_000)
        mms("0639981212", "", joint("programme.pdf"), "application/pdf", "programme.pdf", t0 - 53 * 60_000)
        mms("0639981212", "La liste", joint("liste.txt"), "text/x-log", "liste.txt", t0 - 52 * 60_000)
        mms("0639981212", "", joint("vue.mp4"), "video/mp4", "vue.mp4", t0 - 50 * 60_000)
        for ((i, a) in listOf(Triple("0639981203", Calls.MISSED_TYPE, 0), Triple("0639981203", Calls.MISSED_TYPE, 0), Triple("0639981201", Calls.OUTGOING_TYPE, 312), Triple("0467000000", Calls.INCOMING_TYPE, 45), Triple("0639981202", Calls.INCOMING_TYPE, 1260), Triple("0639981205", Calls.OUTGOING_TYPE, 0)).withIndex())
            r.insert(Calls.CONTENT_URI, ContentValues().apply { put(Calls.NUMBER, a.first); put(Calls.TYPE, a.second); put(Calls.DURATION, a.third); put(Calls.DATE, t0 - (i + 1) * 5_400_000L); put(Calls.NUMBER_PRESENTATION, Calls.PRESENTATION_ALLOWED) })
    }

    /** Un message vocal en AMR, comme ceux des vieux téléphones : le PC ne sait pas lire ce format. */
    private fun vocal(secondes: Int): ByteArray {
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AMR_NB)
        c.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AMR_NB, 8000, 1).apply { setInteger(MediaFormat.KEY_BIT_RATE, 12200) }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        c.start()
        val o = ByteArrayOutputStream().apply { write("#!AMR\n".toByteArray()) }
        val info = MediaCodec.BufferInfo()
        var n = 0
        while (true) {
            if (n < secondes * 8000) c.dequeueInputBuffer(10_000).let { i ->
                if (i < 0) return@let
                val b = c.getInputBuffer(i)!!.order(ByteOrder.nativeOrder())
                val k = minOf(b.remaining() / 2, secondes * 8000 - n)
                for (j in n until n + k) { val t = j / 8000.0; b.putShort((15000 * sin(1200 * t) * abs(sin(5.1 * t)) * (.25 + .75 * abs(sin(.9 * t)))).toInt().toShort()) }
                c.queueInputBuffer(i, 0, 2 * k, n * 125L, if (n + k == secondes * 8000) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                n += k
            }
            val j = c.dequeueOutputBuffer(info, 10_000)
            if (j < 0) continue
            o.write(ByteArray(info.size).also { b -> c.getOutputBuffer(j)!!.run { position(info.offset); get(b) } })
            c.releaseOutputBuffer(j, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        c.release()
        return o.toByteArray()
    }

    private fun mms(num: String, texte: String, piece: ByteArray, type: String, nom: String, date: Long) {
        val r = contentResolver
        val fil = Telephony.Threads.getOrCreateThreadId(this, num)
        val id = ContentUris.parseId(r.insert(Telephony.Mms.Inbox.CONTENT_URI, ContentValues().apply {
            put("thread_id", fil); put("date", date / 1000); put("msg_box", 1); put("read", 1); put("seen", 1); put("m_type", 132); put("ct_t", "application/vnd.wap.multipart.related"); put("v", 18)
        })!!)
        r.insert(Uri.parse("content://mms/$id/addr"), ContentValues().apply { put("address", num); put("type", 137); put("charset", 106) })
        val parts = Uri.parse("content://mms/$id/part")
        val p = r.insert(parts, ContentValues().apply { put("mid", id); put("ct", type); put("name", nom); put("cl", nom) })!!
        r.openOutputStream(p)!!.use { it.write(piece) }
        if (texte.isNotEmpty()) r.insert(parts, ContentValues().apply { put("mid", id); put("ct", "text/plain"); put("text", texte) })
    }
}

private var session: MediaSession? = null // sans quoi Android la jette avec l'activité

class EssaiReponse : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Log.i("Echo", "RCS envoyé : " + RemoteInput.getResultsFromIntent(i)?.getCharSequence("texte"))
    }
}
