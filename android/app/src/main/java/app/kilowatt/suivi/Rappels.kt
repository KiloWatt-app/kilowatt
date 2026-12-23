package app.kilowatt.suivi

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

enum class Rappel(val cle: String, val heureParDefaut: String, val jours: Set<DayOfWeek>, val titre: String, val texte: String) {
    PESEE("pesee", "07:00", setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), "Jour de pesée", "À jeun, même balance. Note ton poids dans KiloWatt."),
    REPAS("repas", "20:30", DayOfWeek.entries.toSet(), "Aucun repas noté aujourd'hui", "Deux minutes suffisent pour noter ta journée.")
}

internal fun prochain(maintenant: LocalDateTime, heure: LocalTime, jours: Set<DayOfWeek>): LocalDateTime =
    generateSequence(maintenant.toLocalDate()) { it.plusDays(1) }.filter { it.dayOfWeek in jours }
        .map { it.atTime(heure) }.first { it > maintenant }

/** Dernier résumé envoyé par la page : sert au widget et à éviter un rappel inutile. */
object Resume {
    fun lire(c: Context): JSONObject? =
        c.getSharedPreferences("resume", Context.MODE_PRIVATE).getString("json", null)?.let(::JSONObject)

    fun ecrire(c: Context, r: JSONObject) =
        c.getSharedPreferences("resume", Context.MODE_PRIVATE).edit { putString("json", r.toString()) }
}

internal fun utile(rappel: Rappel, r: JSONObject?, jour: String): Boolean = when (rappel) {
    Rappel.PESEE -> r?.optString("poidsDate") != jour
    Rappel.REPAS -> !(r?.optString("date") == jour && r.optInt("repas") > 0)
}

class Rappels(private val context: Context) {
    private val prefs = context.getSharedPreferences("rappels", Context.MODE_PRIVATE)
    private fun actif(r: Rappel) = prefs.getBoolean(r.cle + ".actif", false)
    private fun heure(r: Rappel) = prefs.getString(r.cle + ".heure", r.heureParDefaut)!!

    fun etat() = JSONObject().apply {
        for (r in Rappel.entries) put(r.cle, JSONObject().put("actif", actif(r)).put("heure", heure(r)))
    }

    fun regler(m: JSONObject) {
        prefs.edit {
            for (r in Rappel.entries) m.optJSONObject(r.cle)?.let {
                LocalTime.parse(it.getString("heure")) // refuse une heure invalide avant d'enregistrer
                putBoolean(r.cle + ".actif", it.getBoolean("actif"))
                putString(r.cle + ".heure", it.getString("heure"))
            }
        }
        programmer()
    }

    fun programmer() {
        val alarmes = context.getSystemService(AlarmManager::class.java)
        for (r in Rappel.entries) {
            val intent = PendingIntent.getBroadcast(
                context, r.ordinal, Intent(context, RecepteurRappel::class.java).setAction(r.cle),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmes.cancel(intent)
            if (!actif(r)) continue
            val quand = prochain(LocalDateTime.now(), LocalTime.parse(heure(r)), r.jours)
            alarmes.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, quand.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), intent
            )
        }
    }

    fun autorises() = NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun montrer(r: Rappel) {
        if (!actif(r) || !utile(r, Resume.lire(context), LocalDate.now().toString())) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("rappels", "Rappels", NotificationManager.IMPORTANCE_DEFAULT))
        val ouvrir = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        NotificationManagerCompat.from(context).notify(
            r.ordinal, NotificationCompat.Builder(context, "rappels")
                .setSmallIcon(R.drawable.ic_eclair).setContentTitle(r.titre).setContentText(r.texte)
                .setContentIntent(ouvrir).setAutoCancel(true).build()
        )
    }
}

class RecepteurRappel : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val rappels = Rappels(context)
        Rappel.entries.firstOrNull { it.cle == intent.action }?.let(rappels::montrer)
        rappels.programmer() // rappel suivant ; aussi après un redémarrage, une mise à jour ou un changement d'heure
    }
}
