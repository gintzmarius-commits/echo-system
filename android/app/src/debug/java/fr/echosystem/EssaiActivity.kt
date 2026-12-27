package fr.echosystem

import android.app.Activity
import android.os.Bundle

class EssaiActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        (application as Echo).relier(Association.depuisQR(intent.getStringExtra("code")!!)!!)
        finish()
    }
}
