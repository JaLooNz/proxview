package proxview.app.ui

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import proxview.core.trace.CardType
import proxview.core.trace.Phase
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import proxview.app.AppState
import proxview.core.live.Bar
import proxview.core.live.TimeSpan
import proxview.core.live.CaptureModel
import proxview.core.live.FieldChange
import proxview.core.live.Timeline
import proxview.core.timing.Standard

/** From the top: the reader's APDUs and frames, the card's frames and APDUs. */
private enum class Lane(val label: String, val apdu: Boolean, val response: Boolean) {
    READER_APDU("Reader APDU", true, false),
    READER("Reader", false, false),
    TIMES("Elapsed and gap", false, false),
    CARD("Card", false, true),
    CARD_APDU("Card APDU", true, true),
    FIELD("RF field", false, false),
}

private val ALL = Lane.entries
private val WITHOUT_FIELD = ALL - Lane.FIELD
private val APDUS = listOf(Lane.READER_APDU, Lane.TIMES, Lane.CARD_APDU)

/** Top and height of each lane, the one with the times is lower. */
private fun places(lanes: List<Lane>, top: Float, height: Float): List<Pair<Float, Float>> {
    fun part(l: Lane) = if (l == Lane.TIMES || l == Lane.FIELD) 0.55f else 1f
    val one = (height - top) / lanes.sumOf { part(it).toDouble() }.toFloat()
    var y = top
    return lanes.map { l -> (y to part(l) * one).also { y += it.second } }
}

/** Parts of the height of a lane. */
private const val BAR_TOP = 0.32f
private const val BAR_HEIGHT = 0.42f

/** How fast a held timeline moves. */
private const val FINE = 0.1
private const val LIVE_WINDOW = 2_000_000 * TimeSpan.PERIODS_PER_US

@Composable
fun TimelineScreen(state: AppState) {
    state.version       // more bars
    val model = state.model
    if (model.frames == 0) {
        Text("Nothing captured yet", Modifier.padding(16.dp))
        return
    }
    val span = shownSpan(state)
    var iso by remember { mutableStateOf(true) }
    var emv by remember { mutableStateOf(true) }
    var help by remember { mutableStateOf(false) }

    fun show(s: TimeSpan) = move(state, s)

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
            TextButton(onClick = { help = true }) { Text("Help") }
        }
        // in a row that can be moved: with large text it is wider than a phone
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(Timeline.length(span.length), style = MaterialTheme.typography.bodySmall)
            if (model.phases.isNotEmpty()) for (p in Phase.entries) PhaseMark(p)
            for (t in CardType.entries) TypeMark(t)
        }
        Chart(state, span, if (model.field.isEmpty()) WITHOUT_FIELD else ALL, iso, emv, ::show, Modifier.fillMaxWidth().weight(1f).testTag("chart"))
        Overview(state, span, ::show, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).height(30.dp).testTag("overview"))
    }
    if (help) Help { help = false }
}

@Composable
private fun Help(close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton(onClick = close) { Text("OK") } },
        title = { Text("Timeline") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (l in HELP) Text(l)
            }
        },
    )
}

private val HELP = listOf(
    "Drag to move, hold first to move slowly, pinch or turn the wheel to zoom.",
    "The strip is the whole capture, drag its window.",
    "Tap a bar to go to it.",
    "Its upper edge has the colour of its type, a line shows where the bit rate changes.",
    "The light grounds are the activation of a card and the protocol of part 4.",
    "The thin boxes show when a frame was allowed to start: ISO/IEC 14443 above the bars, EMV below, red where it came outside.",
    "Open on the right: no upper limit.",
)

/** What is on the screen: where the user went, the last seconds while a capture runs, or all of it. */
private fun shownSpan(state: AppState): TimeSpan {
    val model = state.model
    val chosen = state.span
    return when {
        chosen != null && !(state.follow && state.sniffing) -> chosen
        state.sniffing -> {
            val length = (chosen?.length ?: LIVE_WINDOW).coerceAtMost(maxOf(TimeSpan.SMALLEST, (model.end - model.start) * 1.05))
            TimeSpan(model.end - length * 0.97, model.end + length * 0.03)
        }
        else -> TimeSpan.around(model.start, model.end)
    }
}

private fun move(state: AppState, s: TimeSpan) {
    // some of the capture stays in sight
    val model = state.model
    val from = s.from.coerceIn(model.start - s.length * 0.9, maxOf(model.start.toDouble(), model.end - s.length * 0.1))
    state.span = TimeSpan(from, from + s.length)
}

/** Above the list of the APDUs. It follows the list, and the list follows it. */
@Composable
fun ApduTimeline(state: AppState) {
    state.version
    Chart(state, shownSpan(state), APDUS, iso = false, emv = false, { move(state, it) }, Modifier.fillMaxWidth().height(if (LocalLow.current) 100.dp else 150.dp).clipToBounds().testTag("apdu-timeline"))
    HorizontalDivider()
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
private fun Chart(state: AppState, span: TimeSpan, lanes: List<Lane>, iso: Boolean, emv: Boolean, show: (TimeSpan) -> Unit, modifier: Modifier) {
    val marks = LocalMarks.current
    val scheme = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val now by rememberUpdatedState(span)
    val showNow by rememberUpdatedState(show)
    val model = state.model
    val scope = rememberCoroutineScope()
    var fling by remember { mutableStateOf<Job?>(null) }
    var fine by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    Canvas(
        modifier.pointerInput(model) {
            // Several events can come before the next picture, so this counts on from what was set last
            fun current() = state.span ?: now
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                fling?.cancel()
                val velocity = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                var way = Offset.Zero
                var moving = false
                var fingers = 1
                var lastMove = down.uptimeMillis
                var end = lastMove
                var held = false
                while (true) {
                    val event = if (moving) awaitPointerEvent() else eventBefore(down, end)
                    // late: the time was up already, but a busy app hears of it with the next event only
                    val late = event != null && !moving && isLate(event, down)
                    if (event == null || late) {
                        // held still: from here on it moves slowly, and lifting the finger is no tap
                        held = true
                        moving = true
                        fine = true
                        state.span = now
                        state.follow = false
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        way = Offset.Zero
                        if (event == null) continue
                    }
                    end = event.changes.firstOrNull()?.uptimeMillis ?: end
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    fingers = maxOf(fingers, pressed.size)
                    var pan = event.calculatePan()
                    way += pan
                    if (!moving) {
                        if (pressed.size == 1 && abs(way.x) < viewConfiguration.touchSlop) continue
                        moving = true
                        // what it took to tell a drag from a tap counts as well
                        pan = way
                        state.span = now
                        state.follow = false
                    }
                    val s = current()
                    val perPixel = s.length / size.width
                    val zoom = event.calculateZoom()
                    val centre = event.calculateCentroid(useCurrent = false)
                    val z = if (zoom != 1f && zoom > 0f && centre.isSpecified) s.zoom(1.0 / zoom, s.from + centre.x * perPixel) else s
                    showNow(z.move(-pan.x * (if (held && pressed.size == 1) FINE else 1.0) * z.length / size.width))
                    if (pressed.size == 1 && pressed[0].positionChanged()) {
                        lastMove = pressed[0].uptimeMillis
                        velocity.addPosition(lastMove, pressed[0].position)
                    }
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
                fine = false
                if (!moving) {
                    tap(down.position, size.width.toFloat(), size.height.toFloat(), density, lanes, state, current())
                } else if (fingers == 1 && !held && end - lastMove < 50) {
                    // a finger that stood still before it went up is no flick
                    val speed = velocity.calculateVelocity().x
                    if (abs(speed) > 100f) fling = scope.launch {
                        var before = 0f
                        AnimationState(0f, speed).animateDecay(exponentialDecay(frictionMultiplier = 2f)) {
                            val s = current()
                            showNow(s.move(-(value - before) * s.length / size.width))
                            before = value
                        }
                    }
                }
            }
        }.pointerInput(model) {
            // the wheel of a mouse, sideways or with Shift it moves
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != PointerEventType.Scroll) continue
                    val change = event.changes.firstOrNull() ?: continue
                    fling?.cancel()
                    if (state.follow && state.sniffing || state.span == null) state.span = now
                    state.follow = false
                    val s = state.span ?: now
                    val side = change.scrollDelta.x + if (event.keyboardModifiers.isShiftPressed) change.scrollDelta.y else 0f
                    if (side != 0f) {
                        showNow(s.move(side * s.length * 0.05))
                    } else {
                        showNow(s.zoom(1.2.pow(change.scrollDelta.y.toDouble().coerceIn(-5.0, 5.0)), s.from + change.position.x * s.length / size.width))
                    }
                    change.consume()
                }
            }
        },
    ) {
        val axis = 28.dp.toPx()
        val places = places(lanes, axis, size.height)
        val x = { t: Double -> ((t - span.from) / span.length * size.width).toFloat() }
        val small = TextStyle(fontSize = 11.sp, color = scheme.onSurfaceVariant)

        // what they are doing, behind all of it
        for (p in model.phases) {
            if (p.to < span.from || p.from > span.to) continue
            val left = x(p.from.toDouble()).coerceIn(-4f, size.width + 4f)
            val right = x(p.to.toDouble()).coerceIn(-4f, size.width + 4f)
            drawRect(marks.phases.getValue(p.phase), Offset(left, axis), Size(maxOf(1f, right - left), size.height - axis))
        }

        for (t in Timeline.ticks(span, maxOf(2, (size.width / 90.dp.toPx()).toInt()))) {
            drawLine(scheme.surfaceVariant, Offset(x(t.at), axis), Offset(x(t.at), size.height))
            label(measurer, t.label, small, x(t.at) + 3.dp.toPx(), 6.dp.toPx(), Float.MAX_VALUE)
        }
        val least = 2.dp.toPx()
        // a line where each command starts, through all lanes: a command and what answers it stand between two
        lanes.firstOrNull { !it.response && it != Lane.TIMES && it != Lane.FIELD }?.let { lane ->
            val all = if (lane.apdu) model.apduBars else model.frameBars
            var last = Float.NEGATIVE_INFINITY
            for (b in Timeline.visible(all, span, size.width.toInt())) {
                if (b.response) continue
                val at = x(b.start.toDouble())
                if (at < 0 || at > size.width || at - last < SEPARATOR_ROOM.dp.toPx()) continue
                drawLine(scheme.outlineVariant, Offset(at, axis), Offset(at, size.height), 1.dp.toPx())
                last = at
            }
        }
        lanes.forEachIndexed { i, lane ->
            val (top, laneHeight) = places[i]
            drawLine(scheme.outlineVariant, Offset(0f, top), Offset(size.width, top))
            if (lane == Lane.FIELD) {
                field(model.field, model.end, span, top, laneHeight, x, marks.field, small, measurer)
                fieldTimes(model.fieldTimes, iso, emv, span, top, laneHeight, x, marks, measurer)
                return@forEachIndexed
            }
            if (lane == Lane.TIMES) {
                val apdu = lanes.none { it == Lane.READER }
                times(if (apdu) model.apduBars else model.frameBars, if (apdu) state.selectedApdu else state.selectedFrame, span, top, laneHeight, x, marks, scheme.onSurfaceVariant, measurer)
                return@forEachIndexed
            }
            val all = if (lane.apdu) model.apduBars else model.frameBars
            val bars = Timeline.visible(all, span, size.width.toInt()).filter { it.response == lane.response }
            // the allowed times lie behind the bars
            for (b in bars) for (w in b.limits) {
                if (w.standard == Standard.ISO && !iso || w.standard == Standard.EMV && !emv) continue
                val to = w.to
                val left = x(w.from.toDouble())
                val end = if (to != null) x(to.toDouble()) else maxOf(left, x(w.start.toDouble())) + 8.dp.toPx()
                if (end < 0 || left > size.width) continue
                val color = if (!w.met) marks.bad else if (w.standard == Standard.ISO) marks.iso else marks.emv
                // thin, close to the bar: above it for ISO, below it for EMV
                val height = minOf(7.dp.toPx(), laneHeight * 0.14f)
                val gap = minOf(3.dp.toPx(), laneHeight * 0.05f)
                val y = if (w.standard == Standard.ISO) top + laneHeight * BAR_TOP - gap - height else top + laneHeight * (BAR_TOP + BAR_HEIGHT) + gap + 2.dp.toPx()
                limit(color, left, maxOf(end, left + least), y, height, open = to == null)
            }
            for (b in bars) {
                bar(b, top, laneHeight, x, least, if (lane.response) marks.card else marks.reader, marks.types.getValue(b.type), marks.bad, scheme.background, measurer, named = lane.response)
            }
            if (!lane.response) commandNames(bars, span, top, laneHeight, x, scheme.onSurface, scheme.background, measurer)
            // the one that is open in the list, whatever is drawn together with it
            val key = if (lane.apdu) state.selectedApdu else state.selectedFrame
            if (key != null) all.firstOrNull { it.key == key && it.response == lane.response }?.let { b ->
                val left = x(b.start.toDouble()).coerceIn(-9f, size.width + 9f)
                val right = maxOf(x(b.end.toDouble()), left + least).coerceIn(-9f, size.width + 9f)
                val room = 3.dp.toPx()
                drawRect(scheme.onBackground, Offset(left - room, top + laneHeight * BAR_TOP - room), Size(right - left + 2 * room, laneHeight * BAR_HEIGHT + 2 * room), style = Stroke(2.dp.toPx()))
            }
            label(measurer, lane.label, small, 4.dp.toPx(), top + 1.dp.toPx(), size.width)
            // the bit rates where single frames can be told apart, else where the type changes: there are fewer of those
            if (!lane.apdu) {
                if (span.length <= RATES_SPAN) rates(model.rateChanges, lane.response, span, top, laneHeight, x, marks, measurer)
                else typeChanges(bars, top, laneHeight, x, marks, measurer)
            }
        }
        if (fine) fineMark(measurer, scheme.primary, scheme.onPrimary)
    }
}

/** The next event, or null if the pointer was held long enough where it went down. */
private suspend fun AwaitPointerEventScope.eventBefore(down: PointerInputChange, last: Long): PointerEvent? {
    val left = viewConfiguration.longPressTimeoutMillis - (last - down.uptimeMillis)
    return if (left <= 0) null else withTimeoutOrNull(left) { awaitPointerEvent() }
}

private fun AwaitPointerEventScope.isLate(event: PointerEvent, down: PointerInputChange) =
    event.changes.all { it.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis }

private fun DrawScope.fineMark(measurer: TextMeasurer, back: Color, text: Color) {
    val layout = measurer.measure("Fine, 1/10", TextStyle(fontSize = 11.sp, color = text))
    val room = 5.dp.toPx()
    val at = Offset((size.width - layout.size.width) / 2 - room, 0f)
    drawRect(back, at, Size(layout.size.width + 2 * room, layout.size.height + room))
    drawText(layout, topLeft = at + Offset(room, room / 2))
}

private fun tap(p: Offset, width: Float, height: Float, density: Float, lanes: List<Lane>, state: AppState, s: TimeSpan) {
    val axis = 28 * density
    val lane = lanes.getOrNull(places(lanes, axis, height).indexOfFirst { (top, h) -> p.y >= top && p.y < top + h }) ?: return
    if (lane == Lane.TIMES || lane == Lane.FIELD) return
    val perPixel = s.length / width
    val bars = if (lane.apdu) state.model.apduBars else state.model.frameBars
    val hit = Timeline.hit(bars, s.from + p.x * perPixel, lane.response, 16.0 * density * perPixel) ?: return
    if (lane.apdu) state.goToApdu(hit.key) else state.goToFrame(hit.key)
}

/** The whole capture, with the window that the chart shows. Tap or drag to move it. */
@Composable
private fun Overview(state: AppState, span: TimeSpan, show: (TimeSpan) -> Unit, modifier: Modifier) {
    val marks = LocalMarks.current
    val scheme = MaterialTheme.colorScheme
    val model = state.model
    val whole = TimeSpan.around(model.start, model.end)
    val wholeNow by rememberUpdatedState(whole)
    val now by rememberUpdatedState(span)
    val showNow by rememberUpdatedState(show)
    val measurer = rememberTextMeasurer()
    var fine by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    Canvas(
        modifier.pointerInput(model) {
            awaitEachGesture {
                val down = awaitFirstDown()
                state.follow = false
                val length = now.length
                fun at(x: Float) = wholeNow.from + x / size.width * wholeNow.length
                // inside the window it is taken where the finger is, elsewhere it comes there
                val grip = (at(down.position.x) - now.from).takeIf { it in 0.0..length } ?: (length / 2)
                fun go(x: Float) = showNow(TimeSpan(at(x) - grip, at(x) - grip + length))
                go(down.position.x)
                var end = down.uptimeMillis
                var x = down.position.x
                var moving = false
                while (true) {
                    val event = if (moving) awaitPointerEvent() else eventBefore(down, end)
                    if (event == null || !moving && isLate(event, down)) {
                        moving = true
                        fine = true
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (event == null) continue
                    }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    end = change.uptimeMillis
                    if (!change.pressed) break
                    if (!moving && abs(change.position.x - down.position.x) < viewConfiguration.touchSlop) continue
                    moving = true
                    if (fine) {
                        // over a long capture a tenth is still too much, never more than the chart itself would move
                        val s = state.span ?: now
                        showNow(s.move((change.position.x - x) / size.width * minOf(wholeNow.length * FINE, s.length)))
                    } else {
                        go(change.position.x)
                    }
                    x = change.position.x
                    if (change.positionChanged()) change.consume()
                }
                fine = false
            }
        },
    ) {
        drawRect(scheme.surfaceVariant)
        val x = { t: Double -> ((t - whole.from) / whole.length * size.width).toFloat() }
        for (b in Timeline.visible(model.frameBars, whole, size.width.toInt())) {
            val left = x(b.start.toDouble())
            drawRect(
                if (b.bad) marks.bad else if (b.response) marks.card else marks.reader,
                Offset(left, if (b.response) size.height / 2 else 3f),
                Size(maxOf(1f, x(b.end.toDouble()) - left), size.height / 2 - 3f),
            )
        }
        val left = x(span.from).coerceIn(0f, size.width)
        val right = x(span.to).coerceIn(0f, size.width)
        val least = 8.dp.toPx()
        val wide = maxOf(right - left, least)
        val from = left.coerceAtMost(size.width - wide)
        drawRect(scheme.primary.copy(alpha = 0.18f), Offset(from, 0f), Size(wide, size.height))
        drawRect(scheme.primary, Offset(from, 0f), Size(wide, size.height), style = Stroke(2.dp.toPx()))
        if (fine) fineMark(measurer, scheme.primary, scheme.onPrimary)
    }
}

/** One after the other: how long each took, on its colour, and the gaps between them. The ones of the open row are stronger. */
private fun DrawScope.times(bars: List<Bar>, selected: Int?, span: TimeSpan, top: Float, height: Float, x: (Double) -> Float, marks: Marks, grey: Color, measurer: TextMeasurer) {
    val small = 10.sp
    val near = Timeline.touching(bars, span, 400)
    if (near == null) {
        label(measurer, "Zoom in for elapsed and gap times", TextStyle(fontSize = small, color = grey), 4.dp.toPx(), top + height * 0.25f, size.width)
        return
    }
    val y = top + height * 0.2f
    val h = height * 0.6f
    fun piece(from: Long, to: Long, color: Color, strong: Boolean, gap: Boolean) {
        if (to <= from) return
        val left = x(from.toDouble()).coerceIn(-4f, size.width + 4f)
        val right = x(to.toDouble()).coerceIn(-4f, size.width + 4f)
        if (right - left < 1f) return
        drawRect(color.copy(alpha = if (strong) 0.4f else 0.14f), Offset(left, y), Size(right - left, h))
        if (gap) {
            // a line with ends: nobody sends
            val m = y + h / 2
            drawLine(color.copy(alpha = 0.6f), Offset(left, m), Offset(right, m), 1f)
            for (e in listOf(left, right)) drawLine(color, Offset(e, y), Offset(e, y + h), 1f)
        }
        val layout = measurer.measure(Timeline.length((to - from).toDouble()), TextStyle(fontSize = small, color = color), maxLines = 1)
        val seen = maxOf(left, 0f)
        val room = minOf(right, size.width) - seen
        if (layout.size.width + 6.dp.toPx() > room) return
        val at = Offset(seen + (room - layout.size.width) / 2, y + (h - layout.size.height) / 2)
        if (gap) drawRect(marks.ground, at - Offset(2.dp.toPx(), 0f), Size(layout.size.width + 4.dp.toPx(), layout.size.height.toFloat()))
        drawText(layout, topLeft = at)
    }
    var before: Bar? = null
    for (b in near) {
        val strong = b.key == selected
        before?.let { piece(it.end, b.start, marks.warning, strong, gap = true) }
        piece(b.start, b.end, if (b.response) marks.card else marks.reader, strong, gap = false)
        before = b
    }
}

/** The steps of the field, against the highest one of the capture. There is no scale, the device cannot measure one. */
private fun DrawScope.field(changes: List<FieldChange>, end: Long, span: TimeSpan, top: Float, height: Float, x: (Double) -> Float, color: Color, small: TextStyle, measurer: TextMeasurer) {
    label(measurer, Lane.FIELD.label, small, 4.dp.toPx(), top + 1.dp.toPx(), size.width)
    val floor = top + height - 2.dp.toPx()
    val room = height * 0.6f
    val most = changes.maxOf { if (it.on) it.level else 0 }.coerceAtLeast(1)
    var last = Float.NEGATIVE_INFINITY
    // the one that holds at the left edge
    var i = changes.binarySearchBy(span.from.toLong()) { it.at }.let { if (it < 0) maxOf(0, -it - 2) else it }
    while (i < changes.size && changes[i].at <= span.to) {
        val c = changes[i]
        val to = changes.getOrNull(i + 1)?.at ?: maxOf(end, c.at)
        i++
        val left = x(c.at.toDouble()).coerceIn(-4f, size.width + 4f)
        val right = x(to.toDouble()).coerceIn(-4f, size.width + 4f)
        // many on one pixel: the first of them stands for all
        if (right - last < 0.5f) continue
        last = right
        if (c.on) {
            val h = room * c.level / most
            drawRect(color.copy(alpha = 0.25f), Offset(left, floor - h), Size(right - left, h))
            drawLine(color, Offset(left, floor - h), Offset(right, floor - h), 2.dp.toPx())
        } else {
            drawLine(color, Offset(left, floor), Offset(right, floor), 1.dp.toPx())
        }
        drawLine(color, Offset(left, floor - room), Offset(left, floor), 1f)
    }
}

/** How long the field was on and off, red where that is outside a limit, and the limits: when it may come again. */
private fun DrawScope.fieldTimes(times: List<CaptureModel.FieldTime>, iso: Boolean, emv: Boolean, span: TimeSpan, top: Float, height: Float, x: (Double) -> Float, marks: Marks, measurer: TextMeasurer) {
    val floor = top + height - 2.dp.toPx()
    var last = Float.NEGATIVE_INFINITY
    for (t in times) {
        if (t.to < span.from || t.from > span.to) continue
        val left = x(t.from.toDouble()).coerceIn(-4f, size.width + 4f)
        val right = x(t.to.toDouble()).coerceIn(-4f, size.width + 4f)
        if (right - last < 1f) continue
        last = right
        val shown = t.limits.filter { if (it.standard == Standard.ISO) iso else emv }
        val bad = shown.any { !it.met }
        if (!t.on) drawRect((if (bad) marks.bad else marks.field).copy(alpha = if (bad) 0.3f else 0.08f), Offset(left, floor - height * 0.6f), Size(maxOf(1f, right - left), height * 0.6f))
        for (w in shown) {
            val from = x(w.from.toDouble())
            val to = w.to?.let { x(it.toDouble()) } ?: (maxOf(from, right) + 8.dp.toPx())
            if (to - from < 2f) continue
            val h = 4.dp.toPx()
            val y = if (w.standard == Standard.ISO) floor - height * 0.6f - h - 1.dp.toPx() else floor - h
            limit(if (!w.met) marks.bad else if (w.standard == Standard.ISO) marks.iso else marks.emv, from, to, y, h, open = w.to == null)
        }
        val layout = measurer.measure("${if (t.on) "on" else "off"} ${Timeline.length((t.to - t.from).toDouble())}", TextStyle(fontSize = 10.sp, color = if (bad) marks.bad else marks.field), softWrap = false, maxLines = 1)
        val seen = maxOf(left, 0f)
        val room = minOf(right, size.width) - seen
        if (layout.size.width + 4.dp.toPx() < room) drawText(layout, topLeft = Offset(seen + (room - layout.size.width) / 2, floor - height * 0.3f - layout.size.height / 2))
    }
}

/** A line where a side goes on at another bit rate, with both rates if there is room. */
/** Up to this much on the screen the bit rates of single frames are shown: 50 ms */
private const val RATES_SPAN = 50_000 * TimeSpan.PERIODS_PER_US

private fun DrawScope.rates(changes: List<CaptureModel.RateChange>, response: Boolean, span: TimeSpan, top: Float, height: Float, x: (Double) -> Float, marks: Marks, measurer: TextMeasurer) {
    var free = 0f
    for (c in changes) {
        val m = c.modulation
        if (m.response != response || c.at < span.from || c.at > span.to) continue
        free = change(x(c.at.toDouble()), m.shortChange.orEmpty(), marks.types.getValue(m.type), free, top, height, marks, measurer)
    }
}

/** Where one side goes on with another type, A to FeliCa for one. The bars of one lane, in their order */
private fun DrawScope.typeChanges(bars: List<Bar>, top: Float, height: Float, x: (Double) -> Float, marks: Marks, measurer: TextMeasurer) {
    var free = 0f
    var last: CardType? = null
    for (b in bars) {
        val was = last
        last = b.type
        if (was == null || was == b.type) continue
        free = change(x(b.start.toDouble()), "${was.short} → ${b.type.short}", marks.types.getValue(b.type), free, top, height, marks, measurer)
    }
}

/** A line through the lane and a label at its top, only where the one before leaves room. Where the next may begin */
private fun DrawScope.change(at: Float, text: String, color: Color, free: Float, top: Float, height: Float, marks: Marks, measurer: TextMeasurer): Float {
    drawLine(color, Offset(at, top), Offset(at, top + height), 2.dp.toPx())
    val layout = measurer.measure(text, TextStyle(fontSize = 10.sp, color = marks.ground), softWrap = false, maxLines = 1)
    val room = 3.dp.toPx()
    val wide = layout.size.width + 2 * room
    // to the left of the line at the right end of the screen
    val left = if (at + wide > size.width) at - wide else at
    if (left < free) return free
    drawRect(color, Offset(left, top), Size(wide, layout.size.height.toFloat()))
    drawText(layout, topLeft = Offset(left + room, top))
    return left + wide
}

private fun DrawScope.limit(color: Color, from: Float, to: Float, y: Float, height: Float, open: Boolean) {
    val left = from.coerceIn(-4f, size.width + 4f)
    val right = to.coerceIn(-4f, size.width + 4f)
    drawRect(color.copy(alpha = 0.18f), Offset(left, y), Size(right - left, height))
    if (open) {
        // no line on the right
        drawLine(color, Offset(left, y), Offset(left, y + height), 1f)
        drawLine(color, Offset(left, y), Offset(right, y), 1f)
        drawLine(color, Offset(left, y + height), Offset(right, y + height), 1f)
    } else {
        drawRect(color, Offset(left, y), Size(right - left, height), style = Stroke(1f))
    }
}

/** Room between two separators of commands, closer ones are left out */
private const val SEPARATOR_ROOM = 8

/** Room a command's name needs, less and it is left out */
private const val NAME_ROOM = 24

/**
 * The name of each command over all of its time, from it to the next command, larger than in a bar. In the bar when it
 * fits there, else in the free time behind it, at the height of the bars: the limits are above and below them
 */
private fun DrawScope.commandNames(bars: List<Bar>, span: TimeSpan, top: Float, height: Float, x: (Double) -> Float, color: Color, onBar: Color, measurer: TextMeasurer) {
    val style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium)
    val y = top + height * BAR_TOP
    val h = height * BAR_HEIGHT
    val room = 3.dp.toPx()
    for ((i, b) in bars.withIndex()) {
        if (b.label.isEmpty()) continue
        val start = x(b.start.toDouble())
        val until = minOf(x(bars.getOrNull(i + 1)?.start?.toDouble() ?: span.to), size.width)
        if (until < 0 || start > size.width) continue
        val end = x(b.end.toDouble())
        val layout = measurer.measure(b.label, style.copy(color = color), softWrap = false, maxLines = 1)
        val inBar = end - maxOf(start, 0f) > layout.size.width + 2 * room
        val from = if (inBar) maxOf(start, 0f) + room else maxOf(end, 0f) + room
        if (until - from < NAME_ROOM.dp.toPx()) continue
        val at = Offset(from, y + (h - layout.size.height) / 2)
        clipRect(from, y, until - room, y + h) {
            if (inBar) drawText(measurer.measure(b.label, style.copy(color = onBar), softWrap = false, maxLines = 1), topLeft = at) else drawText(layout, topLeft = at)
        }
    }
}

/** `named`: with its name in it when it fits. Not for commands, [commandNames] has theirs */
private fun DrawScope.bar(b: Bar, top: Float, height: Float, x: (Double) -> Float, least: Float, color: Color, type: Color, bad: Color, text: Color, measurer: TextMeasurer, named: Boolean = true) {
    val left = x(b.start.toDouble()).coerceIn(-4f, size.width + 4f)
    val right = maxOf(x(b.end.toDouble()), left + least).coerceIn(-4f, size.width + 8f)
    val y = top + height * BAR_TOP
    val h = height * BAR_HEIGHT
    drawRect(color, Offset(left, y), Size(right - left, h))
    // the type along the top, with a line between so that it stands out from the bar
    val strip = 4.dp.toPx()
    drawRect(type, Offset(left, y), Size(right - left, strip))
    drawRect(text, Offset(left, y + strip), Size(right - left, 1f))
    if (b.bad) drawRect(bad, Offset(left, y + h), Size(right - left, 2.dp.toPx()))
    val visible = maxOf(left, 0f)
    if (named && right - visible > 26.dp.toPx() && b.label.isNotEmpty()) {
        clipRect(visible, y, minOf(right, size.width), y + h) {
            label(measurer, b.label, TextStyle(fontSize = 11.sp, color = text), visible + 3.dp.toPx(), y + strip + 1.dp.toPx(), Float.MAX_VALUE)
        }
    }
}

private fun DrawScope.label(measurer: TextMeasurer, text: String, style: TextStyle, x: Float, y: Float, limit: Float) {
    if (x > size.width || x > limit) return
    val layout = measurer.measure(text, style, softWrap = false, maxLines = 1)
    drawText(layout, topLeft = Offset(x, y))
}
