package com.gatherlens.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.gatherlens.app.ui.GatherLensNavHost
import com.gatherlens.app.ui.theme.GatherLensTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        val container = (application as GatherLensApp).container
        lifecycleScope.launch { container.uploads.recoverPending() }
        val initialInvite = intent?.data?.getQueryParameter("invite")
            ?: intent?.data?.getQueryParameter("token")
        setContent {
            GatherLensTheme {
                GatherLensNavHost(container, initialInvite)
            }
        }
    }
}
