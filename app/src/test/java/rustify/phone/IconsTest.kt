package rustify.phone

import androidx.compose.ui.graphics.vector.ImageVector
import org.junit.Assert.assertTrue
import org.junit.Test

class IconsTest {
    /** A broken path is found only when the icon is drawn for the first time, and then the program falls. */
    @Test fun `every icon can be drawn`() {
        val all = Icons::class.java.methods.filter { it.returnType == ImageVector::class.java }
        assertTrue("${all.size}", all.size > 25)
        all.forEach { it.invoke(Icons) }
    }
}
