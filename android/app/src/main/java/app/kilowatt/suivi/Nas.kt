package app.kilowatt.suivi

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

data class ReglagesNas(
    val adresse: String,
    val partage: String,
    val dossier: String,
    val utilisateur: String,
    val motDePasse: String,
    /** Identifiant du NAS, retenu à la première connexion. */
    val identifiant: String? = null
)

/** Erreur à montrer telle quelle ; injoignable = pas à la maison ou NAS éteint. */
class ErreurNas(message: String, val injoignable: Boolean = false) : IOException(message)

/** Le fichier du NAS a changé depuis sa lecture : il faut refaire la fusion. */
class ConflitNas : IOException("Le fichier du NAS a changé entre-temps")

fun empreinte(contenu: String): String =
    MessageDigest.getInstance("SHA-256").digest(contenu.toByteArray()).joinToString("") { "%02x".format(it) }

/**
 * Fichier KiloWatt sur le NAS, par partage SMB 2/3 signé, et chiffré si le NAS le permet.
 * Sans dépendance Android, pour pouvoir être testé contre un serveur Samba.
 */
class Nas(private val r: ReglagesNas, private val reseau: SocketFactory? = null, private val port: Int = 445) {
    companion object {
        const val FICHIER = "kilowatt.json"
        const val TEMPORAIRE = "kilowatt.json.tmp"
        const val SAUVEGARDES = "sauvegardes"
        const val JOURS_GARDES = 30
        const val PHOTOS = "photos"

        // date_pose_identifiant.jpg : tout ce qu'il faut pour reprendre la photo sur un téléphone neuf
        private val NOM_PHOTO = Regex("""\d{4}-\d{2}-\d{2}_[\p{L}\p{N} -]{0,40}_[A-Za-z0-9-]{1,64}\.jpg""")
        private val NOM_SAUVEGARDE = Regex("""kilowatt-\d{4}-\d{2}-\d{2}\.json""")
    }

    /** Contenu du fichier, ou null s'il n'existe pas encore. */
    fun lire(): String? = ouvrir { it.lireTexte(chemin(FICHIER)) }

    /**
     * Remplace le fichier. attendu = empreinte du contenu lu juste avant, null si le fichier n'existait pas.
     * Écrit à côté puis renomme : une coupure ne laisse jamais un fichier à moitié écrit.
     */
    fun ecrire(contenu: String, attendu: String?, jour: String) = ouvrir { partage ->
        val actuel = partage.lireTexte(chemin(FICHIER))
        if (actuel?.let(::empreinte) != attendu) throw ConflitNas()
        if (actuel == contenu) return@ouvrir
        if (actuel != null) partage.sauvegarder(actuel, jour)
        partage.ecrireTexte(chemin(TEMPORAIRE), contenu)
        partage.renommer(chemin(TEMPORAIRE), chemin(FICHIER))
    }

    /** Photos complètes présentes sur le NAS. */
    fun photos(): List<String> = ouvrir { p ->
        if (!p.folderExists(chemin(PHOTOS))) emptyList()
        else p.list(chemin(PHOTOS)).filter { it.endOfFile > 0 }.map { it.fileName }.filter { NOM_PHOTO.matches(it) }
    }

    fun lirePhoto(nom: String): ByteArray? = ouvrir { it.lireOctets(cheminPhoto(nom)) }

    /** Écrit la photo si elle manque ; une photo ne change jamais, donc rien n'est remplacé. */
    fun ecrirePhoto(nom: String, contenu: ByteArray) = ouvrir { p ->
        val cible = cheminPhoto(nom)
        if (p.fileExists(cible)) return@ouvrir
        if (!p.folderExists(chemin(PHOTOS))) p.mkdir(chemin(PHOTOS))
        p.ecrireOctets("$cible.tmp", contenu)
        p.renommer("$cible.tmp", cible)
    }

    fun supprimerPhoto(nom: String) = ouvrir { p ->
        if (p.fileExists(cheminPhoto(nom))) p.rm(cheminPhoto(nom))
    }

    private fun cheminPhoto(nom: String): String {
        if (!NOM_PHOTO.matches(nom)) throw ErreurNas("Nom de photo refusé")
        return chemin(PHOTOS) + "\\" + nom
    }

    /** Vérifie l'accès en lecture et en écriture, crée le dossier au besoin ; renvoie l'identifiant du NAS. */
    fun tester(): String {
        var id = ""
        ouvrir({ id = it }) { partage ->
            var parent = ""
            for (nom in r.dossier.split('/', '\\').filter { it.isNotBlank() }) {
                parent = if (parent.isEmpty()) nom else "$parent\\$nom"
                if (!partage.folderExists(parent)) partage.mkdir(parent)
            }
            val essai = chemin("essai-kilowatt.tmp")
            partage.ecrireTexte(essai, "essai")
            partage.rm(essai)
        }
        return id
    }

    internal fun lireNomme(nom: String): String? = ouvrir { it.lireTexte(chemin(nom)) }

    internal fun noms(): List<String> = ouvrir { p -> p.list(chemin("").trimEnd('\\')).map { it.fileName }.filter { it.endsWith(".json") } }

    private fun chemin(nom: String) =
        (r.dossier.split('/', '\\').filter { it.isNotBlank() } + nom).joinToString("\\")

    /** Une copie par jour, prise avant la première écriture du jour ; les plus anciennes sont supprimées. */
    private fun DiskShare.sauvegarder(actuel: String, jour: String) {
        val dossier = chemin(SAUVEGARDES)
        if (!folderExists(dossier)) mkdir(dossier)
        val copie = "$dossier\\kilowatt-$jour.json"
        if (fileExists(copie)) return
        ecrireTexte(copie, actuel)
        list(dossier).map { it.fileName }.filter { NOM_SAUVEGARDE.matches(it) }.sortedDescending()
            .drop(JOURS_GARDES).forEach { rm("$dossier\\$it") }
    }

    private fun DiskShare.renommer(de: String, vers: String) = openFile(
        de, EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ), null,
        SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null
    ).use { it.rename(vers, true) }

    private fun DiskShare.lireTexte(chemin: String) = lireOctets(chemin)?.toString(Charsets.UTF_8)
    private fun DiskShare.ecrireTexte(chemin: String, texte: String) = ecrireOctets(chemin, texte.toByteArray())

    private fun DiskShare.lireOctets(chemin: String): ByteArray? {
        if (!fileExists(chemin)) return null
        return openFile(
            chemin, EnumSet.of(AccessMask.GENERIC_READ), null,
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ), SMB2CreateDisposition.FILE_OPEN, null
        ).use { f -> f.inputStream.use { it.readBytes() } }
    }

    private fun DiskShare.ecrireOctets(chemin: String, octets: ByteArray) {
        openFile(
            chemin, EnumSet.of(AccessMask.GENERIC_WRITE), EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
            EnumSet.noneOf(SMB2ShareAccess::class.java), SMB2CreateDisposition.FILE_OVERWRITE_IF,
            EnumSet.of(SMB2CreateOptions.FILE_WRITE_THROUGH)
        ).use { f ->
            f.outputStream.use { it.write(octets) }
            f.flush()
        }
    }

    private fun <T> ouvrir(identifie: (String) -> Unit = {}, action: (DiskShare) -> T): T {
        val config = SmbConfig.builder()
            .withTimeout(20, TimeUnit.SECONDS).withSoTimeout(25, TimeUnit.SECONDS)
            .withSigningRequired(true).withEncryptData(true)
            .apply { if (reseau != null) withSocketFactory(reseau) }
            .build()
        try {
            SMBClient(config).use { client ->
                client.connect(r.adresse, port).use { connexion ->
                    // avant d'envoyer l'identifiant : est-ce bien le même NAS, et pas un autre appareil
                    // qui a la même adresse sur un autre Wi-Fi ?
                    val id = connexion.connectionContext.serverGuid.toString()
                    if (r.identifiant != null && r.identifiant != id)
                        throw ErreurNas("Un autre appareil répond à l'adresse du NAS", injoignable = true)
                    identifie(id)
                    val session = connexion.authenticate(
                        AuthenticationContext(r.utilisateur, r.motDePasse.toCharArray(), "")
                    )
                    (session.connectShare(r.partage) as? DiskShare ?: throw ErreurNas("« ${r.partage} » n'est pas un dossier partagé"))
                        .use { return action(it) }
                }
            }
        } catch (e: ErreurNas) {
            throw e
        } catch (e: ConflitNas) {
            throw e
        } catch (e: Exception) {
            throw traduire(e)
        }
    }

    private fun traduire(e: Exception): IOException {
        val causes = generateSequence<Throwable>(e) { it.cause }.toList()
        causes.filterIsInstance<ErreurNas>().firstOrNull()?.let { return it }
        causes.filterIsInstance<SMBApiException>().firstOrNull()?.let {
            return ErreurNas(
                when (it.status) {
                    NtStatus.STATUS_LOGON_FAILURE -> "Utilisateur ou mot de passe refusé par le NAS"
                    NtStatus.STATUS_ACCOUNT_DISABLED -> "Ce compte est désactivé sur le NAS"
                    NtStatus.STATUS_ACCESS_DENIED -> "Le compte n'a pas le droit d'écrire dans ce dossier"
                    NtStatus.STATUS_BAD_NETWORK_NAME -> "Dossier partagé « ${r.partage} » introuvable sur le NAS"
                    NtStatus.STATUS_OBJECT_PATH_NOT_FOUND -> "Dossier « ${r.dossier} » introuvable sur le NAS"
                    NtStatus.STATUS_DISK_FULL -> "Le NAS est plein"
                    else -> "Réponse du NAS : ${it.status}"
                }
            )
        }
        val absent = causes.any {
            it is ConnectException || it is SocketTimeoutException || it is NoRouteToHostException || it is UnknownHostException
        }
        if (absent) return ErreurNas("NAS injoignable", injoignable = true)
        return ErreurNas("Échange interrompu avec le NAS (${causes.last().javaClass.simpleName})", injoignable = true)
    }
}
