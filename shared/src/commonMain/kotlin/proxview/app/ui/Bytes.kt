package proxview.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import proxview.core.live.Timeline
import proxview.core.trace.ByteRole
import proxview.core.trace.CardType
import proxview.core.trace.Modulation
import proxview.core.trace.Phase
import proxview.core.trace.Segment
import proxview.core.trace.hex

/** Bytes on the ground of their role, those of the framing in grey without one. */
@Composable
fun BytesText(data: ByteArray, segments: List<Segment>, hidden: List<IntRange> = emptyList(), maxLines: Int = Int.MAX_VALUE) {
    val roles = LocalRoles.current
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    val normal = MaterialTheme.colorScheme.onSurface
    val text = remember(data, segments, hidden, roles, grey) {
        buildAnnotatedString {
            for (s in segments) {
                val framing = s.role == ByteRole.FRAMING
                withStyle(SpanStyle(color = if (framing) grey else normal, background = roles[s.role] ?: Color.Unspecified)) { append(hex(data, s.from, s.to, hidden)) }
                if (s.to < data.size) append(' ')
            }
        }
    }
    Text(text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

private fun hex(data: ByteArray, from: Int, to: Int, hidden: List<IntRange>): String {
    if (hidden.isEmpty()) return data.hex(" ", from, to)
    return (from until to).joinToString(" ") { i -> if (hidden.any { i in it }) "\u2022\u2022" else data.hex("", i, i + 1) }
}

/** The parts by name: CLA 00, INS A4. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BytesLegend(data: ByteArray, segments: List<Segment>, hidden: List<IntRange> = emptyList()) {
    val roles = LocalRoles.current
    FlowRow(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (s in segments) {
            Row(Modifier.clip(RoundedCornerShape(4.dp)).background(roles[s.role] ?: Color.Transparent).padding(horizontal = 5.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(s.label, fontSize = 11.sp, color = if (s.role == ByteRole.FRAMING) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                val n = s.to - s.from
                Text(if (n <= 4) hex(data, s.from, s.to, hidden) else "$n bytes", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

/** Type A, B or FeliCa, by letter and colour. */
@Composable
fun TypeMark(type: CardType) {
    val color = LocalMarks.current.types.getValue(type)
    Text(
        type.short,
        Modifier.clip(RoundedCornerShape(4.dp)).background(color).padding(horizontal = 5.dp),
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = LocalMarks.current.ground,
    )
}

/** What the light grounds of the list and the timeline mean. */
@Composable
fun PhaseMark(phase: Phase) {
    Text(
        phase.label,
        Modifier.clip(RoundedCornerShape(4.dp)).background(LocalMarks.current.phases.getValue(phase)).padding(horizontal = 6.dp, vertical = 1.dp),
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

/** How long it took, and how long nothing was sent before it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Times(elapsed: Long, gap: Long?, response: Boolean, modulation: Modulation? = null) {
    val marks = LocalMarks.current
    val side = if (response) marks.card else marks.reader
    FlowRow(Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (gap != null) TimeMark("gap", gap, marks.warning)
        TimeMark("elapsed", elapsed, side)
        if (modulation != null) Mark(modulation.short, marks.types.getValue(modulation.type), strong = modulation.change != null)
    }
}

@Composable
private fun TimeMark(label: String, periods: Long, color: Color) = Mark("$label ${Timeline.length(periods.toDouble())}", color)

@Composable
internal fun Mark(text: String, color: Color, strong: Boolean = false) {
    Text(
        text,
        Modifier.clip(RoundedCornerShape(4.dp)).background(if (strong) color else color.copy(alpha = 0.14f)).padding(horizontal = 5.dp, vertical = 1.dp),
        fontSize = 11.sp,
        color = if (strong) LocalMarks.current.ground else color,
        fontWeight = if (strong) FontWeight.Bold else null,
    )
}
