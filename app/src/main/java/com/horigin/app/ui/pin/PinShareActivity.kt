package com.horigin.app.ui.pin

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.horigin.app.R
import com.horigin.app.capsule.IslandExtras
import com.horigin.app.core.AppSettings

/** Share target: text shared from any app is pinned on the capsule. No screen of its own. */
class PinShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(applicationContext)
        val text = intent?.takeIf { it.action == Intent.ACTION_SEND }?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (!text.isNullOrBlank()) {
            IslandExtras.pin(applicationContext, text)
            Toast.makeText(this, R.string.pin_done, Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
