package com.mobimarkt.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.mobimarkt.mobile.MobimarktApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            MobimarktApp(BuildConfig.MOBIMARKT_API_ORIGIN, "Android") { website ->
                val uri = Uri.parse(website)
                if (uri.scheme == "https" || BuildConfig.DEBUG && uri.host == "10.0.2.2") {
                    startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
                }
            }
        }
    }
}
