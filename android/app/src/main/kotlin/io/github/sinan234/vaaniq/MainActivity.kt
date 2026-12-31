package io.github.sinan234.vaaniq

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import io.github.sinan234.vaaniq.feature.ui.VaaniqHomeScreen
import io.github.sinan234.vaaniq.feature.ui.VaaniqTheme

@AndroidEntryPoint
public class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { VaaniqTheme { VaaniqHomeScreen() } }
    }
}
