package app.kilowatt.suivi

import android.Manifest
import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintManager
import android.provider.DocumentsContract
import android.speech.RecognizerIntent
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Affiche KiloWatt depuis son adresse en ligne (gardée hors ligne par le service worker) et lui
 * donne accès aux pas. Le code de l'appli reste unique : index.html, à la racine du dépôt.
 *
 * Pont : la page envoie {id, action, ...} à window.KiloWattNatif et reçoit {id, ok, ...}.
 * Il n'est ouvert qu'à l'adresse de KiloWatt.
 */
class MainActivity : ComponentActivity() {
    private val adresse: Uri = BuildConfig.ADRESSE.toUri()
    private val origine = "${adresse.scheme}://${adresse.encodedAuthority}"
    private val pas by lazy { Pas(applicationContext) }

    private val synchro by lazy { Synchro(applicationContext) }
    private val rappels by lazy { Rappels(applicationContext) }
    private val widgets by lazy { AppWidgetManager.getInstance(this) }

    private lateinit var web: WebView
    private lateinit var horsLigne: View
    private var enErreur = false
    private var affichagePerdu = false

    private var choixFichier: ValueCallback<Array<Uri>>? = null
    private var aEnregistrer: Pair<ByteArray, (JSONObject) -> Unit>? = null
    private var retourAutorisation: ((JSONObject) -> Unit)? = null

    private val ouvrirFichier = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        choixFichier?.onReceiveValue(if (uri == null) null else arrayOf(uri))
        choixFichier = null
    }

    private val creerFichier = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val (octets, repondre) = aEnregistrer ?: return@registerForActivityResult
        aEnregistrer = null
        if (uri == null) return@registerForActivityResult repondre(erreur("annule"))
        repondre(
            try {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(octets) }
                JSONObject().put("ok", true)
            } catch (e: Exception) {
                erreur(e.message ?: "écriture impossible")
            }
        )
    }

    private val demanderPas = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { _ ->
        // relu à la source : le retour ne contient que ce qui vient d'être demandé
        val repondre = retourAutorisation ?: return@registerForActivityResult
        retourAutorisation = null
        lifecycleScope.launch {
            repondre(JSONObject().put("ok", true).put("autorise", pas.autorise()).put("accorde", pas.fond() == "accorde"))
        }
    }

    // --- caméra (scan et photos), notifications, dictée ---

    private var suiteCamera: ((Boolean) -> Unit)? = null
    private val demanderCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        suiteCamera?.invoke(ok)
        suiteCamera = null
    }

    private var photo: Uri? = null
    private val prendrePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        choixFichier?.onReceiveValue(photo?.takeIf { ok }?.let { arrayOf(it) })
        choixFichier = null
    }

    private var suiteNotifications: (() -> Unit)? = null
    private val demanderNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        suiteNotifications?.invoke()
        suiteNotifications = null
    }

    private var retourDictee: ((JSONObject) -> Unit)? = null
    private val dictee = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val texte = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        retourDictee?.invoke(if (texte.isNullOrBlank()) erreur("annule") else JSONObject().put("ok", true).put("texte", texte))
        retourDictee = null
    }
    private val intentDictee = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
        .putExtra(RecognizerIntent.EXTRA_PROMPT, "150 g de poulet, riz, un yaourt")

    private fun avecCamera(suite: (Boolean) -> Unit) {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) return suite(true)
        suiteCamera?.invoke(false)
        suiteCamera = suite
        demanderCamera.launch(Manifest.permission.CAMERA)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = Navigation()
            webChromeClient = Fichiers()
        }
        horsLigne = pageHorsLigne()
        val racine = FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.encre))
            addView(web)
            addView(horsLigne)
        }
        // Android 15+ dessine sous les barres système : on garde la page entre les barres et le clavier.
        ViewCompat.setOnApplyWindowInsetsListener(racine) { v, insets ->
            val b = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, racine).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContentView(racine)

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "KiloWattNatif", setOf(origine)) { _, message, _, cadrePrincipal, reponse ->
                if (cadrePrincipal) message.data?.let { recevoir(it, reponse) }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else moveTaskToBack(true)
            }
        })

        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) web.loadUrl(BuildConfig.ADRESSE)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!affichagePerdu) web.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (affichagePerdu) recreate() else web.onResume()
    }

    override fun onPause() {
        if (!affichagePerdu) web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    // --- pont avec la page ---

    private fun recevoir(texte: String, proxy: JavaScriptReplyProxy) {
        val m = try { JSONObject(texte) } catch (e: Exception) { return }
        val repondre = { r: JSONObject -> proxy.postMessage(r.put("id", m.opt("id")).toString()) }
        lifecycleScope.launch {
            try {
                when (m.optString("action")) {
                    "etat" -> repondre(etat())
                    "autoriser" -> {
                        if (!pas.disponible()) return@launch repondre(erreur("indisponible"))
                        retourAutorisation = repondre
                        demanderPas.launch(Pas.AUTORISATIONS)
                    }
                    "pas" -> repondre(lirePas(m.optInt("jours", Pas.JOURS_MAX)))
                    "reglages" -> repondre(JSONObject().put("ok", ouvrirReglages()))
                    "samsung" -> repondre(JSONObject().put("ok", ouvrirSamsungHealth()))
                    "nasEtat" -> repondre(
                        JSONObject().put("ok", true).put("configure", synchro.reglages != null)
                            .put("dernier", synchro.derniere).put("attente", synchro.enAttente)
                    )
                    "nasReglages" -> {
                        startActivity(Intent(this@MainActivity, ReglagesNasActivity::class.java))
                        repondre(JSONObject().put("ok", true))
                    }
                    "nasAttente" -> {
                        synchro.garder(m.getString("contenu"))
                        repondre(JSONObject().put("ok", true))
                    }
                    "nasLire" -> repondre(nas {
                        val l = synchro.lire()
                        put("contenu", l.contenu ?: JSONObject.NULL).put("base", l.base ?: JSONObject.NULL)
                        put("empreinte", l.contenu?.let(::empreinte) ?: JSONObject.NULL)
                    })
                    "nasEcrire" -> repondre(nas {
                        val attendu = if (m.isNull("empreinte")) null else m.getString("empreinte")
                        synchro.ecrire(m.getString("contenu"), attendu, m.getString("jour"))
                    })
                    "nasPhotos" -> repondre(nas { put("noms", JSONArray(synchro.photos())) })
                    "nasPhotoLire" -> repondre(nas {
                        val o = synchro.lirePhoto(m.getString("nom")) ?: throw ErreurNas("Photo absente du NAS")
                        put("contenu", Base64.encodeToString(o, Base64.NO_WRAP))
                    })
                    "nasPhotoEcrire" -> repondre(nas { synchro.ecrirePhoto(m.getString("nom"), Base64.decode(m.getString("contenu"), Base64.DEFAULT)) })
                    "nasPhotoSupprimer" -> repondre(nas { synchro.supprimerPhoto(m.getString("nom")) })
                    "imprimer" -> imprimer(m.optString("titre", "KiloWatt"), repondre)
                    "choisirDossier" -> {
                        retourDossier = repondre
                        choisirDossier.launch(null)
                    }
                    "enregistrerDans" -> repondre(enregistrerDans(m))
                    "telephone" -> repondre(telephone())
                    "resume" -> {
                        Resume.ecrire(this@MainActivity, m.getJSONObject("resume"))
                        WidgetKiloWatt.dessiner(this@MainActivity)
                        repondre(JSONObject().put("ok", true))
                    }
                    "rappels" -> {
                        rappels.regler(m)
                        val fin = { repondre(JSONObject().put("ok", true).put("notifications", rappels.autorises())) }
                        if (Build.VERSION.SDK_INT >= 33 && !rappels.autorises()) {
                            suiteNotifications = { fin() }
                            demanderNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else fin()
                    }
                    "widget" -> repondre(JSONObject().put("ok", widgets.isRequestPinAppWidgetSupported &&
                        widgets.requestPinAppWidget(ComponentName(this@MainActivity, WidgetKiloWatt::class.java), null, null)))
                    "pasFond" -> {
                        retourAutorisation = repondre
                        demanderPas.launch(setOf(Pas.FOND))
                    }
                    "dicter" -> {
                        retourDictee = repondre
                        dictee.launch(intentDictee)
                    }
                    "exporter" -> {
                        val base64 = m.optString("base64")
                        aEnregistrer = (if (base64.isEmpty()) m.getString("contenu").toByteArray() else Base64.decode(base64, Base64.DEFAULT)) to repondre
                        creerFichier.launch(m.getString("nom"))
                    }
                    else -> repondre(erreur("action inconnue"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                repondre(erreur(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    // copie des photos dans un dossier choisi par l'utilisateur
    private var dossierChoisi: Uri? = null
    private var retourDossier: ((JSONObject) -> Unit)? = null
    private val choisirDossier = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        dossierChoisi = uri
        retourDossier?.invoke(if (uri == null) erreur("annule") else JSONObject().put("ok", true))
        retourDossier = null
    }

    private suspend fun enregistrerDans(m: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val arbre = dossierChoisi ?: return@withContext erreur("aucun dossier choisi")
        val parent = DocumentsContract.buildDocumentUriUsingTree(arbre, DocumentsContract.getTreeDocumentId(arbre))
        val uri = DocumentsContract.createDocument(contentResolver, parent, m.getString("type"), m.getString("nom"))
            ?: return@withContext erreur("dossier refusé par Android")
        contentResolver.openOutputStream(uri, "w")!!.use { it.write(Base64.decode(m.getString("base64"), Base64.DEFAULT)) }
        JSONObject().put("ok", true)
    }

    /** window.print() n'existe pas dans une WebView : passe par l'impression Android (imprimante ou PDF). */
    private fun imprimer(titre: String, repondre: (JSONObject) -> Unit) {
        val page = web.createPrintDocumentAdapter(titre)
        val suivi = object : PrintDocumentAdapter() {
            override fun onStart() = page.onStart()
            override fun onLayout(
                avant: PrintAttributes?, apres: PrintAttributes?, annulation: CancellationSignal?,
                retour: LayoutResultCallback?, extras: Bundle?
            ) = page.onLayout(avant, apres, annulation, retour, extras)

            override fun onWrite(
                pages: Array<out PageRange>?, sortie: ParcelFileDescriptor?, annulation: CancellationSignal?, retour: WriteResultCallback?
            ) = page.onWrite(pages, sortie, annulation, retour)

            override fun onFinish() {
                page.onFinish()
                repondre(JSONObject().put("ok", true))
            }
        }
        getSystemService(PrintManager::class.java).print(titre, suivi, PrintAttributes.Builder().build())
    }

    private suspend fun nas(action: suspend JSONObject.() -> Unit): JSONObject = try {
        JSONObject().put("ok", true).apply { action() }
    } catch (e: ConflitNas) {
        erreur(e.message!!).put("conflit", true)
    } catch (e: ErreurNas) {
        erreur(e.message!!).put("injoignable", e.injoignable)
    }

    private suspend fun telephone() = JSONObject().put("ok", true)
        .put("rappels", rappels.etat())
        .put("notifications", rappels.autorises())
        .put("widget", widgets.isRequestPinAppWidgetSupported && WidgetKiloWatt.ids(this).isEmpty())
        .put("pasFond", try { pas.fond() } catch (e: Exception) { "indisponible" })
        .put("dictee", intentDictee.resolveActivity(packageManager) != null)

    private fun erreur(message: String) = JSONObject().put("ok", false).put("erreur", message)

    private suspend fun etat() = JSONObject()
        .put("ok", true)
        .put("version", BuildConfig.VERSION_CODE)
        .put("versionNom", BuildConfig.VERSION_NAME)
        .put("disponible", pas.disponible())
        .put("aInstaller", pas.aInstaller())
        .put("autorise", pas.disponible() && pas.autorise())
        .put("samsungHealth", packageManager.getLaunchIntentForPackage(SAMSUNG_HEALTH) != null)

    private suspend fun lirePas(jours: Int): JSONObject {
        val liste = JSONArray()
        for (j in pas.lire(jours)) liste.put(
            JSONObject().put("date", j.date.toString()).put("pas", j.pas)
                .put("source", if (j.samsung) "Samsung Health" else "Santé Connect")
        )
        return JSONObject().put("ok", true).put("jours", liste)
    }

    private fun ouvrirReglages(): Boolean {
        if (pas.aInstaller()) return ouvrir(
            Intent(Intent.ACTION_VIEW, "market://details?id=com.google.android.apps.healthdata".toUri())
        )
        return ouvrir(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
    }

    private fun ouvrirSamsungHealth() =
        packageManager.getLaunchIntentForPackage(SAMSUNG_HEALTH)?.let { ouvrir(it) } ?: false

    private fun ouvrir(intent: Intent) = try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    // --- navigateur ---

    private inner class Navigation : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url
            val interne = u.scheme == adresse.scheme && u.encodedAuthority == adresse.encodedAuthority &&
                u.path.orEmpty().startsWith(adresse.path.orEmpty())
            if (interne) return false
            if (u.scheme == "https" || u.scheme == "mailto") ouvrir(Intent(Intent.ACTION_VIEW, u))
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            enErreur = false
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                enErreur = true
                horsLigne.visibility = View.VISIBLE
            }
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (!enErreur) horsLigne.visibility = View.GONE
        }

        // Android peut couper le moteur d'affichage (mémoire) : sans cette reprise, l'appli se fermerait.
        // Les saisies sont dans le stockage de l'appli, elles ne sont pas perdues.
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            (view.parent as? ViewGroup)?.removeView(view)
            affichagePerdu = true
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) recreate()
            return true
        }
    }

    private fun photographier() {
        val dossier = File(cacheDir, "photos").apply { deleteRecursively(); mkdirs() }
        val uri = FileProvider.getUriForFile(this, "$packageName.photos", File(dossier, "photo-${System.currentTimeMillis()}.jpg"))
        photo = uri
        try {
            prendrePhoto.launch(uri)
        } catch (e: ActivityNotFoundException) {
            choixFichier?.onReceiveValue(null)
            choixFichier = null
        }
    }

    private inner class Fichiers : WebChromeClient() {
        // getUserMedia : image seule, et seulement pour KiloWatt
        override fun onPermissionRequest(request: PermissionRequest) {
            val video = arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
            if (request.origin.toString().trimEnd('/') != origine || !request.resources.contentEquals(video)) return request.deny()
            avecCamera { ok -> if (ok) request.grant(video) else request.deny() }
        }

        override fun onShowFileChooser(
            view: WebView, retour: ValueCallback<Array<Uri>>, params: FileChooserParams
        ): Boolean {
            choixFichier?.onReceiveValue(null)
            choixFichier = retour
            val types = params.acceptTypes.filter { it.isNotBlank() }
            val image = types.isNotEmpty() && types.all { it.startsWith("image/") }
            if (image && params.isCaptureEnabled) {
                avecCamera { ok -> if (ok) photographier() else { choixFichier?.onReceiveValue(null); choixFichier = null } }
                return true
            }
            if (image) {
                ouvrirFichier.launch(arrayOf("image/*"))
                return true
            }
            return try {
                // tout type : beaucoup de gestionnaires de fichiers ne reconnaissent pas le .json
                ouvrirFichier.launch(arrayOf("*/*"))
                true
            } catch (e: ActivityNotFoundException) {
                choixFichier = null
                false
            }
        }
    }

    private fun pageHorsLigne() = LinearLayout(this).apply {
        val marge = (24 * resources.displayMetrics.density).toInt()
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        setPadding(marge, marge, marge, marge)
        setBackgroundColor(getColor(R.color.encre))
        addView(TextView(context).apply {
            setText(R.string.hors_ligne)
            setTextColor(Color.WHITE)
            textSize = 17f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, marge)
        })
        addView(Button(context).apply {
            setText(R.string.reessayer)
            setOnClickListener { web.loadUrl(BuildConfig.ADRESSE) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }
}
