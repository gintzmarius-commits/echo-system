package fr.echosystem.maps

import android.app.Activity
import android.os.Bundle

/** Les essais automatiques remplacent les services de la carte par scripts/faux_carte.py. */
class EssaiActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        intent.getStringExtra("carte")?.let { Plan.simule = it }
        finish()
    }
}
