package app.kilowatt.suivi

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.io.IOException

/** Réglages du NAS. Écran natif : le mot de passe ne passe jamais par la page web. */
class ReglagesNasActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BuildConfig.DEBUG) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val synchro = Synchro(applicationContext)
        val connu = synchro.reglages
        val marge = (20 * resources.displayMetrics.density).toInt()
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(marge, marge, marge, marge) }

        fun texte(t: String, taille: Float = 14f) = TextView(this).apply { text = t; textSize = taille; page.addView(this) }
        fun champ(nom: String, aide: String, valeur: String?, type: Int): EditText {
            texte(nom).apply { setPadding(0, marge / 2, 0, 0) }
            return EditText(this).apply {
                id = View.generateViewId(); hint = aide; inputType = type; contentDescription = nom; setText(valeur); page.addView(this)
            }
        }
        val brut = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

        texte("Synchro avec ton NAS", 22f)
        texte("Sur le Wi-Fi de la maison seulement. Le mot de passe est chiffré et reste sur ce téléphone.")
        val adresse = champ("Adresse IP du NAS", "ex. 192.168.1.10", connu?.adresse, brut or InputType.TYPE_TEXT_VARIATION_URI)
        val partage = champ("Dossier partagé", "ex. KiloWatt", connu?.partage, brut)
        val dossier = champ("Sous-dossier (facultatif)", "vide = à la racine du partage", connu?.dossier, brut)
        val utilisateur = champ("Utilisateur", "ex. kilowatt", connu?.utilisateur, brut)
        val mdp = champ(
            "Mot de passe", if (connu != null) "inchangé si vide" else "", null,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val resultat = texte("", 15f).apply { setPadding(0, marge / 2, 0, marge / 2) }
        val valider = Button(this).apply { text = "Tester et enregistrer"; page.addView(this) }
        if (connu != null) page.addView(Button(this).apply {
            text = "Désactiver la synchro"
            setOnClickListener { lifecycleScope.launch { synchro.desactiver(); finish() } }
        })

        valider.setOnClickListener {
            val r = ReglagesNas(
                adresse.text.toString().trim(), partage.text.toString().trim().trim('\\', '/'), dossier.text.toString().trim(),
                utilisateur.text.toString().trim(), mdp.text.toString().ifEmpty { connu?.motDePasse.orEmpty() }
            )
            if (r.adresse.isEmpty() || r.partage.isEmpty() || r.utilisateur.isEmpty() || r.motDePasse.isEmpty()) {
                resultat.text = "Il manque une case : adresse, dossier partagé, utilisateur et mot de passe sont obligatoires."
                return@setOnClickListener
            }
            valider.isEnabled = false
            resultat.text = "Essai de connexion…"
            lifecycleScope.launch {
                try {
                    synchro.regler(r)
                    Toast.makeText(applicationContext, "NAS connecté", Toast.LENGTH_SHORT).show()
                    finish()
                } catch (e: IOException) {
                    resultat.text = e.message
                    valider.isEnabled = true
                }
            }
        }

        val ecran = ScrollView(this).apply { addView(page) }
        ViewCompat.setOnApplyWindowInsetsListener(ecran) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        setContentView(ecran)
    }
}
