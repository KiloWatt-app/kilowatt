package app.kilowatt.suivi

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale

internal data class Affichage(val poids: String, val pas: String, val kcal: String, val kcalTitre: String)

/** Textes du widget. Un résumé d'hier ne compte ni pour les pas ni pour les calories d'aujourd'hui. */
internal fun affichage(r: JSONObject?, jour: String, pasLus: Long?): Affichage {
    fun nombre(cle: String) = r?.optDouble(cle)?.takeIf { !it.isNaN() }
    fun entier(v: Double) = String.format(Locale.FRANCE, "%,d", Math.round(v))
    val duJour = r?.optString("date") == jour
    val pas = pasLus?.toDouble() ?: if (duJour) nombre("pas") else null
    val mange = if (duJour) nombre("kcal") ?: 0.0 else 0.0
    val cible = nombre("kcalCible")
    val reste = cible?.minus(mange)
    return Affichage(
        poids = nombre("poids")?.let { String.format(Locale.FRANCE, "%.1f", it) } ?: "–",
        pas = pas?.let(::entier) ?: "–",
        kcal = when { reste != null -> entier(Math.abs(reste)); duJour && mange > 0 -> entier(mange); else -> "–" },
        kcalTitre = when { reste == null -> "kcal"; reste < 0 -> "kcal en trop"; else -> "kcal restantes" }
    )
}

class WidgetKiloWatt : AppWidgetProvider() {
    companion object {
        fun ids(c: Context): IntArray =
            AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, WidgetKiloWatt::class.java))

        fun dessiner(c: Context, pasLus: Long? = null) {
            val ids = ids(c)
            if (ids.isNotEmpty()) AppWidgetManager.getInstance(c).updateAppWidget(ids, vue(c, pasLus))
        }

        internal fun vue(c: Context, pasLus: Long?): RemoteViews {
            val a = affichage(Resume.lire(c), LocalDate.now().toString(), pasLus)
            return RemoteViews(c.packageName, R.layout.widget).apply {
                setTextViewText(R.id.poids, a.poids)
                setTextViewText(R.id.pas, a.pas)
                setTextViewText(R.id.kcal, a.kcal)
                setTextViewText(R.id.kcal_titre, a.kcalTitre)
                setOnClickPendingIntent(
                    R.id.widget, PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
                )
            }
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        dessiner(context)
        val suite = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val pas = Pas(context.applicationContext)
                if (pas.fond() == "accorde") withTimeoutOrNull(8000) {
                    dessiner(context, pas.lire(1).lastOrNull()?.pas)
                }
            } catch (e: Exception) {
                // Santé Connect indisponible : le widget garde les derniers pas connus
            } finally {
                suite.finish()
            }
        }
    }
}
