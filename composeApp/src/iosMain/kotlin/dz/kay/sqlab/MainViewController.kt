package dz.kay.sqlab

import androidx.compose.ui.uikit.OnFocusBehavior
import androidx.compose.ui.window.ComposeUIViewController
import dz.kay.sqlab.ui.App

// The app moves its own content above the keyboard (imePadding), so Compose shouldn't shift the view too.
fun MainViewController() = ComposeUIViewController(configure = { onFocusBehavior = OnFocusBehavior.DoNothing }) { App() }
