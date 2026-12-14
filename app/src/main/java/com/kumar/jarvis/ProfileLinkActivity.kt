package com.kumar.jarvis

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Receives kumar://id/... and hands only the parsed user id to the single app screen. */
class ProfileLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val userId = ProfileLinks.parse(intent?.dataString)
        if (userId != null) {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_USER_ID, userId))
        }
        finish()
    }

    companion object { const val EXTRA_USER_ID = "kumar_profile_user_id" }
}
