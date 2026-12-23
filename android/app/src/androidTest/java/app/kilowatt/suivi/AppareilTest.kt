package app.kilowatt.suivi

import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/**
 * Sur émulateur. Synchro : serveur Samba du PC sur le port 1445, partage « KiloWatt »,
 * avec -e smb utilisateur:motdepasse.
 */
@RunWith(AndroidJUnit4::class)
class AppareilTest {
    private val c = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun synchro() = runBlocking {
        val smb = InstrumentationRegistry.getArguments().getString("smb")?.split(":")
        assumeTrue(smb != null)
        Synchro.port = 1445
        val s = Synchro(c)
        s.desactiver()
        val r = ReglagesNas("10.0.2.2", "KiloWatt", "appareil-${System.nanoTime()}", smb!![0], smb[1])
        val refus = try { s.regler(r.copy(motDePasse = "faux")); null } catch (e: ErreurNas) { e }
        assertTrue(refus!!.message, refus.message!!.contains("mot de passe"))
        assertNull(s.reglages)
        s.regler(r)
        assertEquals(smb[1], Synchro(c).reglages!!.motDePasse)
        val prefs = File(c.dataDir, "shared_prefs/nas.xml").readText()
        assertFalse(prefs.contains(smb[1]) || prefs.contains("10.0.2.2"))

        assertNull(s.lire().contenu)
        s.ecrire("un", null, "2026-12-01")
        assertEquals(Lecture("un", "un"), s.lire())
        s.garder("deux")
        assertTrue(s.enAttente)
        s.envoyerAttente("2026-12-01")
        assertEquals(Lecture("deux", "deux"), s.lire())
        assertFalse(s.enAttente)
        // un autre appareil écrit : l'envoi en arrière-plan ne doit rien écraser
        Nas(s.reglages!!, port = 1445).ecrire("ailleurs", empreinte("deux"), "2026-12-01")
        s.garder("trois")
        assertThrows(ConflitNas::class.java) { runBlocking { s.envoyerAttente("2026-12-01") } }
        assertEquals(Lecture("ailleurs", "deux"), s.lire())
        s.ecrire("fusion", empreinte("ailleurs"), "2026-12-01")
        assertFalse(s.enAttente)
        s.desactiver()
        assertNull(s.reglages)
    }

    @Test fun rappels() {
        val r = Rappels(c)
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.cancelAll()
        r.regler(JSONObject("""{"pesee":{"actif":true,"heure":"07:15"},"repas":{"actif":true,"heure":"20:30"}}"""))
        assertEquals("07:15", Rappels(c).etat().getJSONObject("pesee").getString("heure"))
        Resume.ecrire(c, JSONObject().put("date", LocalDate.now().toString()).put("repas", 1))
        r.montrer(Rappel.REPAS)
        Thread.sleep(1500)
        assertEquals(0, nm.activeNotifications.size)
        Resume.ecrire(c, JSONObject().put("date", LocalDate.now().toString()).put("repas", 0))
        r.montrer(Rappel.REPAS)
        Thread.sleep(3000)
        assertEquals(1, nm.activeNotifications.size)
    }

    @Test fun widget() {
        Resume.ecrire(c, JSONObject("""{"date":"${LocalDate.now()}","poids":128.3,"pas":3210,"kcal":850,"kcalCible":2000}"""))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            WidgetKiloWatt.dessiner(c)
            val v = WidgetKiloWatt.vue(c, null).apply(c, FrameLayout(c))
            assertEquals("128,3", v.findViewById<TextView>(R.id.poids).text)
            assertEquals("kcal restantes", v.findViewById<TextView>(R.id.kcal_titre).text)
            val d = c.resources.displayMetrics.density
            val l = (320 * d).toInt(); val h = (72 * d).toInt()
            v.measure(View.MeasureSpec.makeMeasureSpec(l, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, l, h)
            val image = Bitmap.createBitmap(l, h, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
            File(c.filesDir, "widget.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
