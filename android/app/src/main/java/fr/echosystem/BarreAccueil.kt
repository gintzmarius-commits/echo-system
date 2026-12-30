package fr.echosystem

import android.app.PendingIntent
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import androidx.core.graphics.luminance
import androidx.core.graphics.scale
import fr.echosystem.ui.couleursDe
import fr.echosystem.ui.verreEnImage
import java.lang.ref.SoftReference
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * La barre de recherche de l'écran d'accueil. Un widget n'est qu'une image, dessinée par une autre appli : le verre y montre le fond d'écran,
 * courbé comme ailleurs. Il faut savoir où elle est posée, et Android ne le dit qu'au moment où on la touche.
 */
class BarreAccueil : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = plusTard(c) { ids.forEach { peindre(c, it) } }
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) = plusTard(c) { peindre(c, id) }
    override fun onDeleted(c: Context, ids: IntArray) = places(c).edit().apply { ids.forEach { remove("$it") } }.apply()

    private fun plusTard(c: Context, f: () -> Unit) { val a = goAsync(); peintre.execute { try { f() } finally { a.finish() } } }

    companion object {
        const val ID = "barre"
        const val HAUT = 56
        /** Une chose après l'autre : la barre cachée pendant qu'on cherche ne doit pas revenir trop tôt, ni rester cachée. */
        val peintre: ExecutorService = Executors.newSingleThreadExecutor()

        private fun places(c: Context) = c.getSharedPreferences("barre", Context.MODE_PRIVATE)
        private fun largeur(c: Context, id: Int) = AppWidgetManager.getInstance(c).getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320)
        private fun ids(c: Context) = AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, BarreAccueil::class.java))

        fun ecran(c: Context) = Point().also { @Suppress("DEPRECATION") c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(it) }

        /** Là où elle était la dernière fois. Au milieu de l'écran tant qu'on ne l'a pas touchée, ou si on a changé sa largeur. */
        fun place(c: Context, id: Int): Rect {
            val l = largeur(c, id)
            places(c).getString("$id", null)?.split(' ')?.map(String::toInt)?.takeIf { it.size == 5 && it[4] == l }?.let { return Rect(it[0], it[1], it[2], it[3]) }
            val dp = c.resources.displayMetrics.density
            val e = ecran(c)
            val large = ((l - 12) * dp).toInt().coerceIn((80 * dp).toInt(), e.x)
            val haut = (HAUT * dp).toInt()
            return Rect((e.x - large) / 2, (e.y - haut) / 2, (e.x + large) / 2, (e.y + haut) / 2)
        }

        /** On l'a touchée : elle était [r]. Elle disparaît de l'écran d'accueil, puisqu'une autre descend à sa place. */
        fun prendre(c: Context, id: Int, r: Rect) = peintre.execute {
            montrer(c, id, false)
            places(c).edit().putString("$id", "${r.left} ${r.top} ${r.right} ${r.bottom} ${largeur(c, id)}").apply()
            peindre(c, id, false)
        }
        fun rendre(c: Context, id: Int, fait: () -> Unit) = peintre.execute { montrer(c, id, true); Handler(Looper.getMainLooper()).postDelayed(fait, 90) } // le temps que l'écran d'accueil la redessine

        private fun montrer(c: Context, id: Int, oui: Boolean) =
            AppWidgetManager.getInstance(c).partiallyUpdateAppWidget(id, RemoteViews(c.packageName, R.layout.barre).apply { setViewVisibility(R.id.barre, if (oui) View.VISIBLE else View.INVISIBLE) })

        fun repeindre(c: Context) = peintre.execute { ids(c).forEach { peindre(c, it) } }
        /** Quand le fond d'écran change, le verre change avec lui. */
        fun suivre(c: Context) {
            if (Build.VERSION.SDK_INT >= 27) runCatching { WallpaperManager.getInstance(c).addOnColorsChangedListener({ _, _ -> repeindre(c) }, Handler(Looper.getMainLooper())) }
            repeindre(c)
        }

        /** Vrai si l'écran d'accueil accepte qu'on la lui propose, et qu'elle n'y est pas déjà. */
        fun proposable(c: Context) = ids(c).isEmpty() && AppWidgetManager.getInstance(c).isRequestPinAppWidgetSupported
        fun poser(c: Context) { AppWidgetManager.getInstance(c).requestPinAppWidget(ComponentName(c, BarreAccueil::class.java), null, null) }

        private fun peindre(c: Context, id: Int, visible: Boolean = true) {
            val r = place(c, id)
            val papier = papier(c)
            val nuit = papier != null && sombre(papier, r)
            val k = couleursDe(nuit)
            val image = if (papier != null && Build.VERSION.SDK_INT >= 33) runCatching {
                verreEnImage(r.width(), r.height(), c.resources.displayMetrics.density, k) { it.drawBitmap(papier, -r.left.toFloat(), -r.top.toFloat(), null) }
            }.onFailure { Log.w("Echo", "barre", it) }.getOrNull() else null
            val v = RemoteViews(c.packageName, R.layout.barre)
            if (image != null) {
                v.setImageViewBitmap(R.id.verre, image)
                v.setTextColor(R.id.texte, k.texte.toArgb())
                v.setInt(R.id.loupe, "setColorFilter", k.texte.toArgb())
            }
            v.setViewVisibility(R.id.barre, if (visible) View.VISIBLE else View.INVISIBLE)
            // modifiable : c'est ainsi que l'écran d'accueil ajoute l'endroit où elle est. L'activité visée, elle, est la nôtre et ne change pas.
            val i = Intent(c, RechercheActivity::class.java).setData(Uri.parse("barre:$id")).putExtra(ID, id)
            v.setOnClickPendingIntent(R.id.barre, PendingIntent.getActivity(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
            AppWidgetManager.getInstance(c).updateAppWidget(id, v)
        }

        // ---- Le fond d'écran

        private var garde: Pair<String, SoftReference<Bitmap>>? = null

        /** Android traite le fond d'écran comme une photo privée, et depuis la version 13 il le cache aussi à qui n'a pas l'accès à tous les fichiers. */
        fun permis(c: Context) = c.permis(Fichiers.PHOTOS[0]) && (Build.VERSION.SDK_INT < 33 || Environment.isExternalStorageManager())

        /** Le fond d'écran tel que l'écran le montre. Null s'il est animé, ou si on n'a pas le droit de le voir. */
        @Synchronized
        fun papier(c: Context): Bitmap? {
            val m = WallpaperManager.getInstance(c)
            if (m.wallpaperInfo != null || !permis(c)) return null
            val e = ecran(c)
            val cle = "${m.getWallpaperId(WallpaperManager.FLAG_SYSTEM)} $e"
            garde?.let { (k, b) -> if (k == cle) b.get()?.let { return it } }
            return runCatching {
                val b = (m.drawable as? BitmapDrawable)?.bitmap ?: return null
                java.io.File(c.getExternalFilesDir(null), "papier.png").outputStream().use { o -> b.copy(Bitmap.Config.ARGB_8888, false).compress(Bitmap.CompressFormat.PNG, 100, o) }
                Log.w("Echo", "papier ${b.width}x${b.height} ecran $e voulu ${m.desiredMinimumWidth}x${m.desiredMinimumHeight} max ${android.content.res.Resources.getSystem().run { getIdentifier("config_wallpaperMaxScale", "dimen", "android").let { if (it != 0) runCatching { getFloat(it) }.getOrNull() else null } }}")
                val k = maxOf(e.x.toFloat() / b.width, e.y.toFloat() / b.height)
                // shortcut: plus large que l'écran, il est calé à gauche, comme Android le fait sur la première page. Sur les suivantes, il peut avoir glissé, et rien ne dit de combien.
                createBitmap(e.x, e.y).also { r ->
                    Canvas(r).run { translate(0f, (e.y - b.height * k) / 2); scale(k, k); drawBitmap(b, 0f, 0f, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)) }
                    garde = cle to SoftReference(r)
                }
            }.onFailure { Log.w("Echo", "fond d'écran", it) }.getOrNull().also { m.forgetLoadedWallpaper() }
        }

        /** Le fond est sombre sous la barre : on y écrit en clair. */
        fun sombre(papier: Bitmap, r: Rect): Boolean {
            val z = Rect(r).apply { if (!intersect(0, 0, papier.width, papier.height)) return false }
            val b = Bitmap.createBitmap(papier, z.left, z.top, z.width(), z.height()).scale(12, 2)
            return (0 until 24).map { b.getPixel(it % 12, it / 12).luminance }.average() < .3
        }
    }
}
