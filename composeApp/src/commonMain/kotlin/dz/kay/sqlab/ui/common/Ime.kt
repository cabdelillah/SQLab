package dz.kay.sqlab.ui.common

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity

/** True while the on-screen keyboard takes space at the bottom (works on Android and iOS). */
@Composable
fun rememberImeVisible(): Boolean = WindowInsets.ime.getBottom(LocalDensity.current) > 0
