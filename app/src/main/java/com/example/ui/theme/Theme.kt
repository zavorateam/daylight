package com.example.ui.theme

import androidx.compose.runtime.Composable
import com.example.design.DaylightClockTheme

@Composable
fun MyApplicationTheme(
    content: @Composable () -> Unit
) {
    DaylightClockTheme(content = content)
}
