package io.github.sinan234.vaaniq.feature.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
public fun VaaniqTheme(content: @Composable () -> Unit): Unit {
    MaterialTheme(content = content)
}

@Composable
public fun VaaniqHomeScreen(modifier: Modifier = Modifier): Unit {
    Surface(modifier = modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(id = R.string.home_title),
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.padding(24.dp),
            )
        }
    }
}
