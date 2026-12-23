package app.kilowatt.suivi

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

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

    private lateinit var web: WebView
    private lateinit var horsLigne: View
    private var enErreur = false
    private var affichagePerdu = false

    private var choixFichier: ValueCallback<Array<Uri>>? = null
    private var aEnregistrer: Pair<String, (JSONObject) -> Unit>? = null
    private var retourAutorisation: ((JSONObject) -> Unit)? = null

    private val ouvrirFichier = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        choixFichier?.onReceiveValue(if (uri == null) null else arrayOf(uri))
        choixFichier = null
    }

    private val creerFichier = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val (texte, repondre) = aEnregistrer ?: return@registerForActivityResult
        aEnregistrer = null
        if (uri == null) return@registerForActivityResult repondre(erreur("annule"))
        repondre(
            try {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(texte.toByteArray()) }
                JSONObject().put("ok", true)
            } catch (e: Exception) {
                erreur(e.message ?: "écriture impossible")
            }
        )
    }

    private val demanderPas = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { accordees ->
        retourAutorisation?.invoke(JSONObject().put("ok", true).put("autorise", Pas.AUTORISATION in accordees))
        retourAutorisation = null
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
                    "exporter" -> {
                        aEnregistrer = m.getString("contenu") to repondre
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

    private inner class Fichiers : WebChromeClient() {
        override fun onShowFileChooser(
            view: WebView, retour: ValueCallback<Array<Uri>>, params: FileChooserParams
        ): Boolean {
            choixFichier?.onReceiveValue(null)
            choixFichier = retour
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
