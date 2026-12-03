package com.scrollguard.nearby

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.io.File

/** Debug-only test hook (see src/debug/AndroidManifest.xml). Writes the QR payload to app-private storage. */
class NearbyDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try {
                val app = context.applicationContext
                if (intent.action == "com.scrollguard.debug.NEARBY_PAIR") {
                    val payload = NearbyChild.beginPairing(app, "Test child")
                    File(app.filesDir, "debug_pairing.txt").writeText(payload.encode())
                }
                NearbyChild.startHosting(app)
            } finally { pending.finish() }
        }.start()
    }
}
