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
            sc.render(); val img = sc.render(1_000_000_000)
            File(out).writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}
