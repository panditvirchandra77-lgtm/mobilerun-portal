package com.mobilerun.portal.nebula

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.mobilerun.portal.ui.MainActivity

/** Receives nebulaportal://auth?... from the Nebula login, stores the token, returns to Portal. */
class NebulaAuthCallbackActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri != null) {
            val token = NebulaConnect.tokenFrom(uri)
            NebulaConnect.markConnected(this, if (token != null) "callback_token" else "callback", token)
            Toast.makeText(this, "Nebula connected", Toast.LENGTH_SHORT).show()
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }
}
