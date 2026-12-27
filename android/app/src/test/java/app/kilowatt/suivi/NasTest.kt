package app.kilowatt.suivi

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Contre un vrai serveur Samba : KILOWATT_SMB=adresse:port:utilisateur:motdepasse,
 * avec un partage « KiloWatt » en écriture et « Lecture » en lecture seule.
 */
class NasTest {
    private val smb = System.getenv("KILOWATT_SMB")?.split(":")
    private lateinit var base: ReglagesNas
    private val dossier = "essai é/${System.nanoTime()}"

    @Before fun prepare() {
        assumeTrue(smb != null)
        base = ReglagesNas(smb!![0], "KiloWatt", dossier, smb[2], smb[3])
    }

    private fun nas(r: ReglagesNas = base, port: Int = smb!![1].toInt()) = Nas(r, port = port)
    private fun erreur(bloc: () -> Unit) = assertThrows(ErreurNas::class.java) { bloc() }

    @Test fun `cree, relit, remplace et refuse d'ecraser un fichier modifie ailleurs`() {
        val id = nas().tester()
        assertTrue(id.length > 30)
        val n = nas(base.copy(identifiant = id))
        assertNull(n.lire())
        n.ecrire("{\"a\":\"été\"}", null, "2026-12-01")
        assertEquals("{\"a\":\"été\"}", n.lire())
        val lu = empreinte(n.lire()!!)
        n.ecrire("v2", lu, "2026-12-02")
        assertThrows(ConflitNas::class.java) { n.ecrire("v3", lu, "2026-12-02") }
        assertThrows(ConflitNas::class.java) { n.ecrire("v3", null, "2026-12-02") }
        assertEquals("v2", n.lire())
        assertEquals("{\"a\":\"été\"}", nas(base.copy(dossier = "$dossier/sauvegardes")).lireNomme("kilowatt-2026-12-02.json"))
    }

    @Test fun `gros fichier et rotation des sauvegardes`() {
        nas().tester()
        val gros = "é".repeat(3_000_000)
        nas().ecrire(gros, null, "2026-01-01")
        assertEquals(gros, nas().lire())
        var precedent = gros
        for (j in 1..33) {
            val t = "jour $j"
            nas().ecrire(t, empreinte(precedent), "2026-%02d-%02d".format(2 + j / 28, 1 + j % 28))
            precedent = t
        }
        val s = nas(base.copy(dossier = "$dossier/sauvegardes"))
        assertEquals(30, s.noms().size)
        assertFalse("kilowatt-2026-02-02.json" in s.noms())
    }

    @Test fun `photos, ecriture, liste, lecture et suppression`() {
        nas().tester()
        val nom = "2026-12-27_Face_mjq1abcd.jpg"
        val octets = ByteArray(900_000) { (it * 31).toByte() }
        assertEquals(emptyList<String>(), nas().photos())
        assertNull(nas().lirePhoto(nom))
        nas().ecrirePhoto(nom, octets)
        nas().ecrirePhoto(nom, byteArrayOf(1)) // déjà là : inchangée
        assertEquals(listOf(nom), nas().photos())
        assertArrayEquals(octets, nas().lirePhoto(nom))
        nas().supprimerPhoto(nom)
        nas().supprimerPhoto(nom)
        assertEquals(emptyList<String>(), nas().photos())
        for (mauvais in listOf("../kilowatt.json", "2026-12-27_a\\b_x.jpg", "x.jpg")) erreur { nas().supprimerPhoto(mauvais) }
    }

    @Test fun `erreurs comprehensibles`() {
        assertTrue(erreur { nas(base.copy(motDePasse = "faux")).tester() }.message!!.contains("mot de passe"))
        assertTrue(erreur { nas(base.copy(partage = "Absent")).tester() }.message!!.contains("introuvable"))
        assertTrue(erreur { nas(base.copy(partage = "Lecture", dossier = "")).tester() }.message!!.contains("droit"))
        assertTrue(erreur { nas(port = 1).lire() }.injoignable)
        assertTrue(erreur { nas(base.copy(identifiant = "autre")).lire() }.message!!.contains("autre appareil"))
    }
}
