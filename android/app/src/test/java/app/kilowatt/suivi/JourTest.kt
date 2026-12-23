package app.kilowatt.suivi

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class JourTest {
    private fun j(s: String) = JSONObject(s)

    @Test fun `prochain rappel`() {
        val pesee = setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)
        val h = LocalTime.of(7, 0)
        val jeudi = LocalDateTime.of(2026, 12, 24, 6, 59)
        assertEquals(LocalDateTime.of(2026, 12, 24, 7, 0), prochain(jeudi, h, pesee))
        assertEquals(LocalDateTime.of(2026, 12, 28, 7, 0), prochain(jeudi.plusMinutes(1), h, pesee))
    }

    @Test fun `rappel inutile si deja saisi`() {
        val r = j("""{"date":"2026-12-24","poidsDate":"2026-12-24","repas":1}""")
        assertFalse(utile(Rappel.PESEE, r, "2026-12-24"))
        assertFalse(utile(Rappel.REPAS, r, "2026-12-24"))
        assertTrue(utile(Rappel.REPAS, r, "2026-12-25"))
        assertTrue(utile(Rappel.PESEE, null, "2026-12-24"))
        assertTrue(utile(Rappel.REPAS, null, "2026-12-24"))
    }

    @Test fun `textes du widget`() {
        val r = j("""{"date":"2026-12-24","poids":99.96,"pas":3200,"kcal":1500,"kcalCible":2000,"repas":2}""")
        assertEquals("100,0", affichage(r, "2026-12-24", null).poids)
        assertEquals("500", affichage(r, "2026-12-24", null).kcal)
        assertEquals("kcal en trop", affichage(r.put("kcal", 2300), "2026-12-24", null).kcalTitre)
        val lendemain = affichage(r, "2026-12-25", null)
        assertEquals("–", lendemain.pas)
        assertEquals("kcal restantes", lendemain.kcalTitre)
        assertEquals("42", affichage(r, "2026-12-25", 42).pas)
        assertEquals("–", affichage(j("""{"date":"2026-12-24","poids":null,"kcalCible":null,"kcal":0}"""), "2026-12-24", null).kcal)
        assertEquals("–", affichage(null, "2026-12-24", null).poids)
    }

    @Test fun `samsung health seul quand il a un total`() {
        val a = LocalDate.of(2026, 12, 23); val b = a.plusDays(1)
        val l = choisir(mapOf(a to 5000L), mapOf(a to 6147L, b to 900L))
        assertEquals(listOf(5000L, 900L), l.map { it.pas })
    }
}
