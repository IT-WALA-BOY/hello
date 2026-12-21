package com.goalalarm.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val scheme = darkColorScheme(
    primary = Color(0xFFFF7A4D), onPrimary = Color(0xFF1C0D07),
    background = Color(0xFF0E1116), onBackground = Color(0xFFF4EFE6),
    surface = Color(0xFF0E1116), onSurface = Color(0xFFF4EFE6),
    surfaceVariant = Color(0xFF1A1F27), onSurfaceVariant = Color(0xFFA9B0BB),
    secondaryContainer = Color(0xFF4A2A1E), onSecondaryContainer = Color(0xFFFFD9CB),
    outline = Color(0xFF4A5260),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme) {
    Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding()) { content() } }
}

@Composable
fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 60.dp), enabled, RoundedCornerShape(16.dp)) {
        Text(text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    }
