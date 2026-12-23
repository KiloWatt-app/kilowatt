package app.kilowatt.suivi

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Explique l'usage des pas ; ouverte par Santé Connect depuis l'écran d'autorisation. */
class ConfidentialiteActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val marge = (20 * resources.displayMetrics.density).toInt()
        val texte = TextView(this).apply {
            setText(R.string.confidentialite_texte)
            textSize = 16f
            setPadding(marge, marge, marge, marge)
        }
        val page = ScrollView(this).apply { addView(texte) }
        ViewCompat.setOnApplyWindowInsetsListener(page) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        setContentView(page)
    }
}
