package proxview.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import proxview.app.AppState
import proxview.core.live.Bar
import proxview.core.live.TimeSpan
import proxview.core.live.Timeline
import proxview.core.timing.Standard

/** From the top: the reader's APDUs and frames, the card's frames and APDUs. */
private val LANES = listOf("Reader APDU", "Reader", "Card", "Card APDU")
private const val LIVE_WINDOW = 2_000_000 * TimeSpan.PERIODS_PER_US

@Composable
fun TimelineScreen(state: AppState) {
    state.version       // more bars
    val model = state.model
    if (model.frames == 0) {
        Text("Nothing captured yet", Modifier.padding(16.dp))
        return
    }
    val chosen = state.span
    val span = when {
        chosen != null && !(state.follow && state.sniffing) -> chosen
        state.sniffing -> {
            val length = (chosen?.length ?: LIVE_WINDOW).coerceAtMost(maxOf(TimeSpan.SMALLEST, (model.end - model.start) * 1.05))
            TimeSpan(model.end - length * 0.97, model.end + length * 0.03)
        }
        else -> TimeSpan.around(model.start, model.end)
    }
    var iso by remember { mutableStateOf(true) }
    var emv by remember { mutableStateOf(true) }

    fun show(s: TimeSpan) {
        // some of the capture stays in sight
        val from = s.from.coerceIn(model.start - s.length * 0.9, maxOf(model.start.toDouble(), model.end - s.length * 0.1))
        state.span = TimeSpan(from, from + s.length)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val middle = (span.from + span.to) / 2
            OutlinedButton(onClick = { state.follow = false; show(span.zoom(0.5, middle)) }) { Text("+") }
            OutlinedButton(onClick = { state.follow = false; show(span.zoom(2.0, middle)) }) { Text("\u2212") }
            OutlinedButton(onClick = { state.follow = false; state.span = TimeSpan.around(model.start, model.end) }) { Text("All") }
            OutlinedButton(onClick = { neighbour(model.apduBars, middle, -1)?.let { state.follow = false; state.span = centred(it, span) } }) { Text("\u25C0 APDU") }
            OutlinedButton(onClick = { neighbour(model.apduBars, middle, 1)?.let { state.follow = false; state.span = centred(it, span) } }) { Text("APDU \u25B6") }
            if (state.sniffing) CheckRow("Follow", state.follow) { state.follow = it }
            CheckRow("ISO limits", iso) { iso = it }
            CheckRow("EMV limits", emv) { emv = it }
        }
        Text("Window ${Timeline.length(span.length)}", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
        Chart(state, span, iso, emv, ::show, Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 240.dp, max = 460.dp))
        Text(
            "Tap a bar to go to it. Boxes show when the next frame was allowed to start: ISO/IEC 14443 in the upper half of a lane, EMV in the lower half, red where the frame came outside. A box that is open on the right has no upper limit.",
            Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun neighbour(bars: List<Bar>, at: Double, step: Int): Bar? {
    fun middle(b: Bar) = (b.start + b.end) / 2.0
    return if (step > 0) bars.firstOrNull { middle(it) > at + 1 } else bars.lastOrNull { middle(it) < at - 1 }
}

private fun centred(b: Bar, span: TimeSpan): TimeSpan {
    val half = maxOf(span.length, (b.end - b.start) * 1.2) / 2
    val m = (b.start + b.end) / 2.0
    return TimeSpan(m - half, m + half)
}

@Composable
private fun Chart(state: AppState, span: TimeSpan, iso: Boolean, emv: Boolean, show: (TimeSpan) -> Unit, modifier: Modifier) {
    val marks = LocalMarks.current
    val scheme = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val now by rememberUpdatedState(span)
    val showNow by rememberUpdatedState(show)
    val model = state.model

    Canvas(
        modifier.pointerInput(model) {
            detectTransformGestures { centroid, pan, zoom, _ ->
                state.follow = false
                val s = now
                val perPixel = s.length / size.width
                val at = s.from + centroid.x * perPixel
                val z = if (zoom != 1f) s.zoom(1.0 / zoom, at) else s
                showNow(z.move(-pan.x * (z.length / size.width)))
            }
        }.pointerInput(model) {
            // the wheel of a mouse
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != PointerEventType.Scroll) continue
                    val change = event.changes.firstOrNull() ?: continue
                    val s = now
                    state.follow = false
                    if (change.scrollDelta.x != 0f) {
                        showNow(s.move(change.scrollDelta.x * s.length * 0.05))
                    } else {
                        showNow(s.zoom(if (change.scrollDelta.y > 0) 1.25 else 0.8, s.from + change.position.x * s.length / size.width))
                    }
                    change.consume()
                }
            }
        }.pointerInput(model) {
            detectTapGestures { p ->
                val s = now
                val axis = 28.dp.toPx()
                val lane = ((p.y - axis) / ((size.height - axis) / LANES.size)).toInt()
                if (p.y < axis || lane !in LANES.indices) return@detectTapGestures
                val perPixel = s.length / size.width
                val at = s.from + p.x * perPixel
                val apdu = lane == 0 || lane == 3
                val hit = Timeline.hit(if (apdu) model.apduBars else model.frameBars, at, lane >= 2, 16.dp.toPx() * perPixel) ?: return@detectTapGestures
                if (apdu) state.goToApdu(hit.key) else state.goToFrame(hit.key)
            }
        },
    ) {
        val axis = 28.dp.toPx()
        val laneHeight = (size.height - axis) / LANES.size
        val x = { t: Double -> ((t - span.from) / span.length * size.width).toFloat() }
        val small = TextStyle(fontSize = 11.sp, color = scheme.onSurfaceVariant)

        for (t in Timeline.ticks(span, maxOf(2, (size.width / 90.dp.toPx()).toInt()))) {
            drawLine(scheme.surfaceVariant, Offset(x(t.at), axis), Offset(x(t.at), size.height))
            label(measurer, t.label, small, x(t.at) + 3.dp.toPx(), 6.dp.toPx(), Float.MAX_VALUE)
        }
        val frames = Timeline.visible(model.frameBars, span, size.width.toInt())
        val apdus = Timeline.visible(model.apduBars, span, size.width.toInt())
        val least = 2.dp.toPx()

        // the allowed times lie behind the bars
        for (b in frames) {
            val top = axis + (if (b.response) 2 else 1) * laneHeight
            for (w in b.limits) {
                if (w.standard == Standard.ISO && !iso || w.standard == Standard.EMV && !emv) continue
                val to = w.to
                val left = x(w.from.toDouble())
                val end = if (to != null) x(to.toDouble()) else maxOf(left, x(w.start.toDouble())) + 14.dp.toPx()
                if (end < 0 || left > size.width) continue
                val color = if (!w.met) marks.bad else if (w.standard == Standard.ISO) marks.iso else marks.emv
                val y = top + laneHeight * (if (w.standard == Standard.ISO) 0.06f else 0.52f)
                limit(color, left, maxOf(end, left + least), y, laneHeight * 0.42f, open = to == null)
            }
        }
        for (b in frames) bar(b, axis + (if (b.response) 2 else 1) * laneHeight, laneHeight, x, least, if (b.response) marks.card else marks.reader, marks.bad, scheme.background, measurer)
        for (b in apdus) bar(b, axis + (if (b.response) 3 else 0) * laneHeight, laneHeight, x, least, if (b.response) marks.card else marks.reader, marks.bad, scheme.background, measurer)

        LANES.forEachIndexed { i, name ->
            val y = axis + i * laneHeight
            drawLine(scheme.outlineVariant, Offset(0f, y), Offset(size.width, y))
            label(measurer, name, small, 4.dp.toPx(), y + 1.dp.toPx(), size.width)
        }
    }
}

private fun DrawScope.limit(color: Color, from: Float, to: Float, y: Float, height: Float, open: Boolean) {
    val left = from.coerceIn(-4f, size.width + 4f)
    val right = to.coerceIn(-4f, size.width + 4f)
    drawRect(color.copy(alpha = 0.18f), Offset(left, y), Size(right - left, height))
    if (open) {
        // no line on the right
        drawLine(color, Offset(left, y), Offset(left, y + height), 1.5f)
        drawLine(color, Offset(left, y), Offset(right, y), 1.5f)
        drawLine(color, Offset(left, y + height), Offset(right, y + height), 1.5f)
    } else {
        drawRect(color, Offset(left, y), Size(right - left, height), style = Stroke(1.5f))
    }
}

private fun DrawScope.bar(b: Bar, top: Float, height: Float, x: (Double) -> Float, least: Float, color: Color, bad: Color, text: Color, measurer: TextMeasurer) {
    val left = x(b.start.toDouble()).coerceIn(-4f, size.width + 4f)
    val right = maxOf(x(b.end.toDouble()), left + least).coerceIn(-4f, size.width + 8f)
    val y = top + height * 0.3f
    val h = height * 0.44f
    drawRect(color, Offset(left, y), Size(right - left, h))
    if (b.bad) drawRect(bad, Offset(left, y + h), Size(right - left, 3.dp.toPx()))
    val visible = maxOf(left, 0f)
    if (right - visible > 26.dp.toPx() && b.label.isNotEmpty()) {
        clipRect(visible, y, minOf(right, size.width), y + h) {
            label(measurer, b.label, TextStyle(fontSize = 11.sp, color = text), visible + 3.dp.toPx(), y + 2.dp.toPx(), Float.MAX_VALUE)
        }
    }
}

private fun DrawScope.label(measurer: TextMeasurer, text: String, style: TextStyle, x: Float, y: Float, limit: Float) {
    if (x > size.width || x > limit) return
    val layout = measurer.measure(text, style, softWrap = false, maxLines = 1)
    drawText(layout, topLeft = Offset(x, y))
}
