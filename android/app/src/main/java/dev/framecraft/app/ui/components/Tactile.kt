package dev.framecraft.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import dev.framecraft.app.ui.LocalHaptics

@Composable
fun Modifier.tactileClick(
    enabled: Boolean = true,
    role: Role? = null,
    onClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier {
    val haptics = LocalHaptics.current
    return clickable(
        enabled = enabled,
        role = role,
        onClickLabel = onClickLabel,
    ) {
        haptics?.toggle()
        onClick()
    }
}
