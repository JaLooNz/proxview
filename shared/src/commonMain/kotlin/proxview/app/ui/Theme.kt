package proxview.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider

/** Colours with a meaning. Reader and card differ in more than colour: arrows in the lists, lanes in the timeline. */
class Marks(val reader: Color, val card: Color, val iso: Color, val emv: Color, val bad: Color, val warning: Color)

private val lightMarks = Marks(Color(0xFF1D5FA8), Color(0xFF0B6E4F), Color(0xFF7A4FB5), Color(0xFFB25E00), Color(0xFFB3261E), Color(0xFF8A5A00))
private val darkMarks = Marks(Color(0xFF8DBDFF), Color(0xFF6FD6AE), Color(0xFFC6A6F2), Color(0xFFFFB366), Color(0xFFFF8A80), Color(0xFFFFCC66))

val LocalMarks = staticCompositionLocalOf { lightMarks }

@Composable
fun ProxViewTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = if (dark) {
        darkColorScheme(primary = Color(0xFF6FD6AE), onPrimary = Color(0xFF00382A), secondary = Color(0xFF8DBDFF), background = Color(0xFF101413), surface = Color(0xFF101413))
    } else {
        lightColorScheme(primary = Color(0xFF0B6E4F), secondary = Color(0xFF1D5FA8), background = Color(0xFFFAFCFB), surface = Color(0xFFFAFCFB))
    }
    CompositionLocalProvider(LocalMarks provides if (dark) darkMarks else lightMarks) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}
