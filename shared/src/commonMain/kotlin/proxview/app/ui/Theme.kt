package proxview.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import proxview.core.trace.ByteRole
import proxview.core.trace.CardType
import proxview.core.trace.Phase

/** Colours with a meaning. Reader and card differ in more than colour: arrows in the lists, lanes in the timeline. */
class Marks(val reader: Color, val card: Color, val iso: Color, val emv: Color, val bad: Color, val warning: Color, val ground: Color, val field: Color, val types: Map<CardType, Color>, val phases: Map<Phase, Color>)

private val lightMarks = Marks(Color(0xFF1D5FA8), Color(0xFF0B6E4F), Color(0xFF7A4FB5), Color(0xFFB25E00), Color(0xFFB3261E), Color(0xFF8A5A00), Color(0xFFFAFCFB), Color(0xFFB3450B), mapOf(CardType.A to Color(0xFF00838F), CardType.B to Color(0xFFB0307A), CardType.F to Color(0xFF6D6A00)), mapOf(Phase.ACTIVATION to Color(0xFFFFF4CC), Phase.PROTOCOL to Color(0xFFE0F2FF)))
private val darkMarks = Marks(Color(0xFF8DBDFF), Color(0xFF6FD6AE), Color(0xFFC6A6F2), Color(0xFFFFB366), Color(0xFFFF8A80), Color(0xFFFFCC66), Color(0xFF101413), Color(0xFFFFA071), mapOf(CardType.A to Color(0xFF5FD9E6), CardType.B to Color(0xFFFF93CB), CardType.F to Color(0xFFDDD75A)), mapOf(Phase.ACTIVATION to Color(0xFF332C10), Phase.PROTOCOL to Color(0xFF12293A)))

/** Little height, a phone on its side: things stand next to each other */
val LocalLow = staticCompositionLocalOf { false }

val LocalMarks = staticCompositionLocalOf { lightMarks }

/** Light grounds for the parts of a frame or an APDU. The labels next to the bytes say the same without colour. */
private val lightRoles = mapOf(
    ByteRole.PAYLOAD to Color(0xFFE9EEEC), ByteRole.CLA to Color(0xFFF8D9D6), ByteRole.INS to Color(0xFFFBDFC0), ByteRole.P1 to Color(0xFFF7EDB2),
    ByteRole.P2 to Color(0xFFE4F0B8), ByteRole.LC to Color(0xFFCFE6FA), ByteRole.DATA to Color(0xFFCDEFDD), ByteRole.LE to Color(0xFFDDD8F8),
    ByteRole.STATUS to Color(0xFFF6D3EC),
)
private val darkRoles = mapOf(
    ByteRole.PAYLOAD to Color(0xFF27302D), ByteRole.CLA to Color(0xFF5A2B28), ByteRole.INS to Color(0xFF5C3D17), ByteRole.P1 to Color(0xFF514812),
    ByteRole.P2 to Color(0xFF3B4A15), ByteRole.LC to Color(0xFF1D405E), ByteRole.DATA to Color(0xFF1B4A34), ByteRole.LE to Color(0xFF3B3468),
    ByteRole.STATUS to Color(0xFF572B4C),
)

val LocalRoles = staticCompositionLocalOf { lightRoles }

@Composable
fun ProxViewTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) {
        darkColorScheme(
            primary = Color(0xFF6FD6AE), onPrimary = Color(0xFF00382A), secondary = Color(0xFF8DBDFF), background = Color(0xFF101413), surface = Color(0xFF101413),
            secondaryContainer = Color(0xFF1E4D3E), onSecondaryContainer = Color(0xFFC8F2E0),
            surfaceVariant = Color(0xFF26302D), onSurfaceVariant = Color(0xFFB4C2BD), surfaceContainerHigh = Color(0xFF1D2523), surfaceContainerHighest = Color(0xFF1D2523),
            outline = Color(0xFF7E8D88), outlineVariant = Color(0xFF3C4A46),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF0B6E4F), secondary = Color(0xFF1D5FA8), background = Color(0xFFFAFCFB), surface = Color(0xFFFAFCFB),
            secondaryContainer = Color(0xFFC3E8D8), onSecondaryContainer = Color(0xFF07382A),
            surfaceVariant = Color(0xFFE2EBE7), onSurfaceVariant = Color(0xFF4A5853), surfaceContainerHigh = Color(0xFFEDF3F0), surfaceContainerHighest = Color(0xFFEDF3F0),
            outline = Color(0xFF6F7E79), outlineVariant = Color(0xFFC3CFCA),
        )
    }
    CompositionLocalProvider(LocalMarks provides if (dark) darkMarks else lightMarks, LocalRoles provides if (dark) darkRoles else lightRoles) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}
