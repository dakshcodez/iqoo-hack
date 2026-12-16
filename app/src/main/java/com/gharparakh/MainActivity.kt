package com.gharparakh

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.gharparakh.ui.navigation.AppNavHost
import com.gharparakh.ui.theme.GharParakhTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GharParakhTheme {
                AppNavHost()
            }
        }
    }
}
