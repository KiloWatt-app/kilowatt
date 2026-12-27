package app.kilowatt.suivi

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.SocketFactory

/** Réglages du NAS, chiffrés par une clé qui ne quitte pas le téléphone (Android Keystore). */
class Coffre(context: Context) {
    private val prefs = context.getSharedPreferences("nas", Context.MODE_PRIVATE)

    fun lire(): ReglagesNas? = try {
        prefs.getString("reglages", null)?.let { texte ->
            val octets = Base64.decode(texte, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, cle(), GCMParameterSpec(128, octets, 0, 12))
            val j = JSONObject(String(c.doFinal(octets, 12, octets.size - 12)))
            ReglagesNas(
                j.getString("adresse"), j.getString("partage"), j.getString("dossier"),
                j.getString("utilisateur"), j.getString("motDePasse"), j.getString("identifiant")
            )
        }
    } catch (e: Exception) {
        null // clé perdue (restauration sur un autre téléphone) : il faudra ressaisir
    }

    fun ecrire(r: ReglagesNas) {
        val j = JSONObject().put("adresse", r.adresse).put("partage", r.partage).put("dossier", r.dossier)
            .put("utilisateur", r.utilisateur).put("motDePasse", r.motDePasse).put("identifiant", r.identifiant)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, cle())
        prefs.edit { putString("reglages", Base64.encodeToString(c.iv + c.doFinal(j.toString().toByteArray()), Base64.NO_WRAP)) }
    }

    fun effacer() = prefs.edit { clear() }

    private fun cle(): SecretKey {
        val magasin = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (magasin.getKey("kilowatt-nas", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder("kilowatt-nas", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
            )
            generateKey()
        }
    }
}

data class Lecture(val contenu: String?, val base: String?)

/**
 * Synchro avec le NAS. La fusion se fait dans la page (synchro.js), seule à connaître les données.
 * Ici : lecture, écriture, dernier état commun (base) et saisies en attente d'envoi.
 */
class Synchro(private val context: Context) {
    companion object {
        private val verrou = Mutex()
        private const val TRAVAIL = "synchro-nas"
        internal var port = 445 // changé seulement par les essais
    }

    private val coffre = Coffre(context)
    private val dossier = File(context.filesDir, "synchro").apply { mkdirs() }
    private val base = File(dossier, "base.json")
    private val attente = File(dossier, "attente.json")
    private val prefs = context.getSharedPreferences("synchro", Context.MODE_PRIVATE)

    val reglages get() = coffre.lire()
    val derniere get() = prefs.getLong("derniere", 0)
    val enAttente get() = attente.exists()

    suspend fun lire(): Lecture = echange { nas -> Lecture(nas.lire(), if (base.exists()) base.readText() else null) }

    suspend fun ecrire(contenu: String, attendu: String?, jour: String) = echange { nas ->
        nas.ecrire(contenu, attendu, jour)
        commun(contenu)
    }

    suspend fun photos() = echange { it.photos() }
    suspend fun lirePhoto(nom: String) = echange { it.lirePhoto(nom) }
    suspend fun ecrirePhoto(nom: String, contenu: ByteArray) = echange { it.ecrirePhoto(nom, contenu) }
    suspend fun supprimerPhoto(nom: String) = echange { it.supprimerPhoto(nom) }

    /** Garde les dernières saisies, pour l'envoi en arrière-plan si l'appli est fermée avant la synchro. */
    suspend fun garder(contenu: String) = withContext(Dispatchers.IO) {
        verrou.withLock { if (!base.exists() || base.readText() != contenu) remplacer(attente, contenu) }
    }

    /**
     * Envoi sans l'appli : seulement si le NAS n'a pas bougé depuis la dernière synchro.
     * Sinon la fusion attendra l'ouverture de l'appli.
     */
    suspend fun envoyerAttente(jour: String) = echange { nas ->
        if (!attente.exists() || !base.exists()) return@echange
        val contenu = attente.readText()
        nas.ecrire(contenu, empreinte(base.readText()), jour)
        commun(contenu)
    }

    /** Teste la connexion, puis enregistre. Un autre NAS ou un autre dossier repart sans état commun. */
    suspend fun regler(r: ReglagesNas) = withContext(Dispatchers.IO) {
        val id = Nas(r.copy(identifiant = null), wifi(), port).tester()
        verrou.withLock {
            val ancien = coffre.lire()
            if (ancien?.identifiant != id || ancien.partage != r.partage || ancien.dossier != r.dossier) oublier()
            coffre.ecrire(r.copy(identifiant = id))
        }
        programmer()
    }

    suspend fun desactiver() = withContext(Dispatchers.IO) {
        WorkManager.getInstance(context).cancelUniqueWork(TRAVAIL)
        verrou.withLock { coffre.effacer(); oublier() }
    }

    private fun oublier() {
        base.delete()
        attente.delete()
        prefs.edit { clear() }
    }

    private fun commun(contenu: String) {
        remplacer(base, contenu)
        // même si elle diffère : après une fusion, la renvoyer plus tard annulerait les ajouts venus du NAS
        attente.delete()
        prefs.edit { putLong("derniere", System.currentTimeMillis()) }
    }

    private fun remplacer(fichier: File, contenu: String) {
        val tmp = File(dossier, fichier.name + ".tmp")
        tmp.writeText(contenu)
        if (!tmp.renameTo(fichier)) throw ErreurNas("Mémoire du téléphone pleine")
    }

    private suspend fun <T> echange(action: (Nas) -> T): T = withContext(Dispatchers.IO) {
        verrou.withLock {
            val r = coffre.lire() ?: throw ErreurNas("Le NAS n'est pas réglé sur ce téléphone")
            action(Nas(r, wifi(), port))
        }
    }

    private fun programmer() {
        val travail = PeriodicWorkRequestBuilder<TravailSynchro>(1, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(TRAVAIL, ExistingPeriodicWorkPolicy.UPDATE, travail)
    }

    /** Passe par le Wi-Fi même si Android préfère la 4G/5G ; jamais par le réseau mobile. */
    private fun wifi(): SocketFactory {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        fun local(n: Network?) = cm.getNetworkCapabilities(n)?.run {
            hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } == true

        @Suppress("DEPRECATION") // allNetworks : pas d'équivalent pour une simple lecture à un instant donné
        val reseau = cm.activeNetwork?.takeIf(::local) ?: cm.allNetworks.firstOrNull(::local)
            ?: throw ErreurNas("Pas de Wi-Fi", injoignable = true)
        return Prises(reseau.socketFactory)
    }

    /** Abandonne après 3 s si le NAS ne répond pas, au lieu des 2 min du système. */
    private class Prises(private val reseau: SocketFactory) : SocketFactory() {
        override fun createSocket(): Socket = reseau.createSocket()
        override fun createSocket(hote: String, port: Int): Socket = relier(InetSocketAddress(hote, port))
        override fun createSocket(hote: InetAddress, port: Int): Socket = relier(InetSocketAddress(hote, port))
        override fun createSocket(hote: String, port: Int, local: InetAddress?, portLocal: Int) = createSocket(hote, port)
        override fun createSocket(hote: InetAddress, port: Int, local: InetAddress?, portLocal: Int) = createSocket(hote, port)
        private fun relier(cible: InetSocketAddress): Socket {
            val s = reseau.createSocket()
            try { s.connect(cible, 3000) } catch (e: Exception) { s.close(); throw e }
            return s
        }
    }
}

class TravailSynchro(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        try { Synchro(applicationContext).envoyerAttente(java.time.LocalDate.now().toString()) }
        catch (e: java.io.IOException) { /* pas à la maison, NAS éteint ou fusion à faire : prochain passage */ }
        return Result.success()
    }
}
