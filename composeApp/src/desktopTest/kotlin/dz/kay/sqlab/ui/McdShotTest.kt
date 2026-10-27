package dz.kay.sqlab.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.use
import dz.kay.sqlab.engine.BundledConnection
import dz.kay.sqlab.engine.Merise
import dz.kay.sqlab.engine.Session
import dz.kay.sqlab.ui.models.McdDiagram
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

class McdShotTest {
    @Test fun shot() {
        val out = System.getenv("SQLAB_MCD_PNG") ?: return
        val f = File.createTempFile("shot", ".db").also { it.delete() }
        val s = Session(BundledConnection(f.path))
        s.run(File(System.getenv("SQLAB_MUTUELLE")).readText())
        val mcd = Merise.mcd(s.schema())
        ImageComposeScene(1800, 1200, density = androidx.compose.ui.unit.Density(1f)) {
            MaterialTheme(darkColorScheme()) { McdDiagram(mcd, emptyMap(), "hint", Modifier.fillMaxSize()) }
        }.use { sc ->
            sc.render(); sc.render(500_000_000)
            // optional: drag the node under SQLAB_MCD_DRAG ("x,y") by 300,250 pixels, like a finger would
            System.getenv("SQLAB_MCD_DRAG")?.split(",")?.map { it.trim().toFloat() }?.let { (x, y) ->
                var t = 600_000_000L
                sc.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, androidx.compose.ui.geometry.Offset(x, y), timeMillis = t / 1_000_000)
                for (i in 1..20) {
                    t += 16_000_000
                    sc.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, androidx.compose.ui.geometry.Offset(x + i * 15f, y + i * 12.5f), timeMillis = t / 1_000_000)
                    sc.render(t)
                }
                sc.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, androidx.compose.ui.geometry.Offset(x + 300f, y + 250f), timeMillis = t / 1_000_000 + 16)
            }
            // optional: a tap at SQLAB_MCD_TAP ("x,y"), on the background it hides the legend and the hint
            System.getenv("SQLAB_MCD_TAP")?.split(",")?.map { it.trim().toFloat() }?.let { (x, y) ->
                val p = androidx.compose.ui.geometry.Offset(x, y)
                sc.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, p, timeMillis = 1_000)
                sc.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, p, timeMillis = 1_050)
                sc.render(1_500_000_000)
            }
            val img = sc.render(2_000_000_000)
            File(out).writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}
