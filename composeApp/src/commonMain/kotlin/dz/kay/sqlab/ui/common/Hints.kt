package dz.kay.sqlab.ui.common

import androidx.compose.animation.AnimatedVisibility
import dz.kay.sqlab.ui.tr
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.app.AppState

/** Ids of the tip cards, so Settings can bring them back. */
object HintIds {
    const val EDITOR_RUN = "editor.run"
    const val RESULTS_GRID = "results.grid"
    const val SCHEMA_TABLES = "schema.tables"
    const val FILES_OPEN = "files.open"
}

/** A small tip that stays until the user closes it, or turns hints off in Settings. */
@Composable
fun HintCard(app: AppState, id: String, text: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    AnimatedVisibility(
        app.hintVisible(id),
        enter = expandVertically(tween(200)) + fadeIn(tween(200)),
        exit = shrinkVertically(tween(220)) + fadeOut(tween(150)),
    ) {
        Row(
            modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.tertiary.copy(alpha = 0.10f))
                .padding(start = 10.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Lightbulb, null, Modifier.size(16.dp), tint = colors.tertiary)
            Spacer(Modifier.width(8.dp))
            IconText(tr(text), Modifier.weight(1f).padding(vertical = 6.dp), fontSize = 13.sp, color = colors.onSurfaceVariant)
            IconButton(onClick = { app.dismissHint(id) }, Modifier.size(36.dp)) {
                Icon(Icons.Filled.Close, "Hide this tip", Modifier.size(16.dp), tint = colors.outline)
            }
        }
    }
}
