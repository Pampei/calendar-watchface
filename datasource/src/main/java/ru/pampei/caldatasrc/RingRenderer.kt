package ru.pampei.caldatasrc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.SweepGradient
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

object RingRenderer {

    const val SIZE = 450
    private const val BAND_RADIUS_FRACTION = 212f / 450f
    private const val STROKE_FRACTION = 11f / 450f

    // "Sapphire Gradient" design:
    // Each event fades smoothly from a crisp bright sapphire start to a calm tail,
    // marked by a thin icy start bar so back-to-back transitions read instantly.
    // Overlaps (coverage >= 2) are highlighted by a slightly denser sapphire body
    // and a warm amber-gold inner rim along the overlapping span.
    private const val GLOW_COLOR = 0x2258BCF4.toInt()
    private const val OUTER_RIM_COLOR = 0x4CB8E6FF.toInt()
    private const val START_BAR_COLOR = 0xF2E8F8FF.toInt()
    private const val AMBER_GLOW_COLOR = 0x48F5BE5F.toInt()
    private const val AMBER_RIM_COLOR = 0xF5F6C468.toInt()

    // Small angular breathing room before a new event's start bar when events touch.
    private const val START_GAP_DEGREES = 0.45f

    private data class ClippedEvent(
        val start: Long,
        val end: Long,
        val origStart: Long,
        val origEnd: Long,
        val drawStartMarker: Boolean,
    )

    internal data class ArcSegment(
        val start: Long,
        val end: Long,
        val overlapped: Boolean,
        val capStart: Boolean,
        val capEnd: Boolean,
    )

    private data class ElementarySpan(
        val start: Long,
        val end: Long,
        val overlapped: Boolean,
        val leadEvent: ClippedEvent,
    )

    /**
     * Flattens overlapping intervals into disjoint elementary segments, merges
     * adjacent segments with the same overlap state, and marks which ends are
     * free outer endpoints vs internal junctions.
     */
    internal fun buildSegments(
        intervals: List<Pair<Long, Long>>,
        windowStart: Long,
        windowEnd: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): List<ArcSegment> {
        if (intervals.isEmpty()) return emptyList()
        val points = sortedSetOf<Long>()
        for ((s, e) in intervals) {
            if (e > s) {
                points += s
                points += e
            }
        }
        val pts = points.toList()
        if (pts.size < 2) return emptyList()

        data class RawSeg(val start: Long, val end: Long, val overlapped: Boolean)
        val merged = mutableListOf<RawSeg>()
        for (i in 0 until pts.size - 1) {
            val s = pts[i]
            val e = pts[i + 1]
            if (e <= s) continue
            val coverage = intervals.count { (evS, evE) -> evS < e && evE > s }
            if (coverage == 0) continue
            val overlapped = coverage >= 2
            val last = merged.lastOrNull()
            if (last != null && last.end == s && last.overlapped == overlapped) {
                merged[merged.size - 1] = last.copy(end = e)
            } else {
                merged += RawSeg(s, e, overlapped)
            }
        }
        if (merged.isEmpty()) return emptyList()

        val boundaryDiff = abs(angle12(windowStart, timeZone) - angle12(windowEnd, timeZone))
        val boundaryGap = minOf(boundaryDiff, 360f - boundaryDiff)
        val wrapsAtBoundary = merged.size > 1 &&
            merged.first().start == windowStart &&
            merged.last().end == windowEnd &&
            boundaryGap < 0.05f

        return merged.mapIndexed { idx, seg ->
            val fullCircle = sweepDegrees(seg.start, seg.end, timeZone) >= 359.95f
            if (fullCircle) {
                ArcSegment(seg.start, seg.end, seg.overlapped, capStart = false, capEnd = false)
            } else {
                val touchesPrev = (idx > 0 && merged[idx - 1].end == seg.start) ||
                    (idx == 0 && wrapsAtBoundary)
                val touchesNext = (idx + 1 < merged.size && merged[idx + 1].start == seg.end) ||
                    (idx == merged.lastIndex && wrapsAtBoundary)
                ArcSegment(
                    start = seg.start,
                    end = seg.end,
                    overlapped = seg.overlapped,
                    capStart = !touchesPrev,
                    capEnd = !touchesNext,
                )
            }
        }
    }

    fun render(
        events: List<TodayEvent>,
        windowStart: Long,
        windowEnd: Long? = null,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Bitmap {
        val size = SIZE
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val resolvedWindowEnd = windowEnd ?: CalendarData.windowEndFor(windowStart, timeZone)
        if (resolvedWindowEnd <= windowStart) return bitmap

        val clipped = events.mapNotNull { ev ->
            val s = maxOf(ev.start, windowStart)
            val e = minOf(ev.end, resolvedWindowEnd)
            if (e <= s) {
                null
            } else {
                ClippedEvent(
                    start = s,
                    end = e,
                    origStart = ev.start,
                    origEnd = ev.end,
                    drawStartMarker = ev.start in windowStart until resolvedWindowEnd,
                )
            }
        }
        if (clipped.isEmpty()) return bitmap

        val segments = buildSegments(
            intervals = clipped.map { it.start to it.end },
            windowStart = windowStart,
            windowEnd = resolvedWindowEnd,
            timeZone = timeZone,
        )
        if (segments.isEmpty()) return bitmap

        val spans = buildElementarySpans(clipped)
        if (spans.isEmpty()) return bitmap

        val markerStarts = LinkedHashSet<Long>()
        for (ev in clipped) {
            if (ev.drawStartMarker) markerStarts += ev.start
        }

        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size / 2f
        val bandRadius = size * BAND_RADIUS_FRACTION
        val sw = size * STROKE_FRACTION

        // 1) Subtle ambient sapphire glow along occupied segments (single-pass).
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
            strokeWidth = sw * 1.45f
            color = GLOW_COLOR
        }
        for (seg in segments) {
            val a0 = angle12(seg.start, timeZone)
            val sweep = sweepDegrees(seg.start, seg.end, timeZone)
            if (sweep <= 0f) continue
            canvas.drawArc(
                cx - bandRadius, cy - bandRadius, cx + bandRadius, cy + bandRadius,
                a0, sweep, false, glowPaint,
            )
        }

        // 2) Single-pass sapphire gradient body for each elementary span.
        // Every pixel is painted once using the phase of the most recently started
        // active event so 2-way and 3-way overlaps never compound alpha.
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
            strokeWidth = sw
        }
        for (span in spans) {
            val a0 = angle12(span.start, timeZone)
            val rawSweep = sweepDegrees(span.start, span.end, timeZone)
            if (rawSweep <= 0f) continue

            val trimEnd = if (span.end in markerStarts && rawSweep > START_GAP_DEGREES * 2f) {
                START_GAP_DEGREES
            } else {
                0f
            }
            val sweep = rawSweep - trimEnd
            if (sweep <= 0f) continue

            val ev = span.leadEvent
            val origDur = (ev.origEnd - ev.origStart).coerceAtLeast(1L).toDouble()
            val pStart = ((span.start - ev.origStart).toDouble() / origDur).toFloat().coerceIn(0f, 1f)
            val pEnd = ((span.end - ev.origStart).toDouble() / origDur).toFloat().coerceIn(0f, 1f)

            bodyPaint.shader = buildSapphireSweepGradient(
                cx = cx,
                cy = cy,
                startAngle = a0,
                sweepAngle = sweep,
                pStart = pStart,
                pEnd = pEnd,
                overlapped = span.overlapped,
            )
            canvas.drawArc(
                cx - bandRadius, cy - bandRadius, cx + bandRadius, cy + bandRadius,
                a0, sweep, false, bodyPaint,
            )
        }

        // 3) Crisp thin outer highlight along each occupied segment.
        val outerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
            strokeWidth = sw * 0.11f
            color = OUTER_RIM_COLOR
        }
        val outerR = bandRadius + sw * 0.44f
        for (span in spans) {
            val a0 = angle12(span.start, timeZone)
            val rawSweep = sweepDegrees(span.start, span.end, timeZone)
            if (rawSweep <= 0f) continue
            val trimEnd = if (span.end in markerStarts && rawSweep > START_GAP_DEGREES * 2f) {
                START_GAP_DEGREES
            } else {
                0f
            }
            val sweep = rawSweep - trimEnd
            if (sweep <= 0f) continue
            canvas.drawArc(
                cx - outerR, cy - outerR, cx + outerR, cy + outerR,
                a0, sweep, false, outerRimPaint,
            )
        }

        // 4) Warm amber-gold inner rim strictly along overlap segments (coverage >= 2).
        val amberR = bandRadius - sw * 0.44f
        val amberGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
            strokeWidth = sw * 0.48f
            color = AMBER_GLOW_COLOR
        }
        val amberRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
            strokeWidth = sw * 0.24f
            color = AMBER_RIM_COLOR
        }
        for (seg in segments) {
            if (!seg.overlapped) continue
            val a0 = angle12(seg.start, timeZone)
            val sweep = sweepDegrees(seg.start, seg.end, timeZone)
            if (sweep <= 0f) continue
            canvas.drawArc(
                cx - amberR, cy - amberR, cx + amberR, cy + amberR,
                a0, sweep, false, amberGlowPaint,
            )
            canvas.drawArc(
                cx - amberR, cy - amberR, cx + amberR, cy + amberR,
                a0, sweep, false, amberRimPaint,
            )
        }

        // 5) Crisp icy radial start bar at the beginning of each event inside the window.
        if (markerStarts.isNotEmpty()) {
            val startBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.BUTT
                strokeWidth = sw * 0.22f
                color = START_BAR_COLOR
            }
            val rIn = bandRadius - sw * 0.50f
            val rOut = bandRadius + sw * 0.50f
            for (t in markerStarts) {
                val rad = Math.toRadians(angle12(t, timeZone).toDouble())
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                canvas.drawLine(
                    cx + rIn * cosA,
                    cy + rIn * sinA,
                    cx + rOut * cosA,
                    cy + rOut * sinA,
                    startBarPaint,
                )
            }
        }

        return bitmap
    }

    private fun buildElementarySpans(clipped: List<ClippedEvent>): List<ElementarySpan> {
        val points = sortedSetOf<Long>()
        for (ev in clipped) {
            if (ev.end > ev.start) {
                points += ev.start
                points += ev.end
            }
        }
        val pts = points.toList()
        if (pts.size < 2) return emptyList()

        val result = mutableListOf<ElementarySpan>()
        for (i in 0 until pts.size - 1) {
            val s = pts[i]
            val e = pts[i + 1]
            if (e <= s) continue
            val active = clipped.filter { it.start < e && it.end > s }
            if (active.isEmpty()) continue
            // Pick the most recently started active event (tie-break by shortest end)
            // so each new event introduces a fresh bright sapphire edge while keeping
            // deterministic single-pass rendering regardless of input order or 3-way overlap.
            val lead = active.maxWith(
                compareBy<ClippedEvent> { it.origStart }.thenByDescending { it.origEnd },
            )
            result += ElementarySpan(
                start = s,
                end = e,
                overlapped = active.size >= 2,
                leadEvent = lead,
            )
        }
        return result
    }

    private fun sapphireColor(progress: Float, overlapped: Boolean): Int {
        val p = progress.coerceIn(0f, 1f)
        val curve = (1.0 - p).pow(if (overlapped) 1.25 else 1.40).toFloat()
        val alphaFrac = if (overlapped) {
            0.66f * curve + 0.24f
        } else {
            0.64f * curve + 0.14f
        }
        val a = (alphaFrac * 255f).toInt().coerceIn(0, 255)
        // Subtle cool-to-deep sapphire tint shift along the event duration.
        val r = (74f + 44f * curve).toInt().coerceIn(0, 255)
        val g = (166f + 44f * curve).toInt().coerceIn(0, 255)
        val b = (224f + 30f * curve).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    private fun buildSapphireSweepGradient(
        cx: Float,
        cy: Float,
        startAngle: Float,
        sweepAngle: Float,
        pStart: Float,
        pEnd: Float,
        overlapped: Boolean,
    ): SweepGradient {
        val samples = 8
        val padDeg = if (sweepAngle < 354f) 2f else 0f
        val startCol = sapphireColor(pStart, overlapped)
        val endCol = sapphireColor(pEnd, overlapped)

        val colors = ArrayList<Int>(samples + 4)
        val positions = ArrayList<Float>(samples + 4)

        if (padDeg > 0f) {
            colors += startCol
            positions += 0f
        }
        for (i in 0..samples) {
            val t = i.toFloat() / samples
            val p = pStart + (pEnd - pStart) * t
            val deg = padDeg + sweepAngle * t
            colors += sapphireColor(p, overlapped)
            positions += (deg / 360f).coerceIn(0f, 1f)
        }
        val lastPos = positions.last()
        if (lastPos < 0.999f) {
            val tailPos = ((padDeg + sweepAngle + 1f) / 360f).coerceAtMost(0.999f)
            if (tailPos > lastPos) {
                colors += endCol
                positions += tailPos
            }
            // Match pos 1f to pos 0f so Skia never bleeds endCol across the 0° seam.
            colors += startCol
            positions += 1f
        }

        val gradient = SweepGradient(cx, cy, colors.toIntArray(), positions.toFloatArray())
        val matrix = Matrix().apply { setRotate(startAngle - padDeg, cx, cy) }
        gradient.setLocalMatrix(matrix)
        return gradient
    }

    /**
     * 12-hour dial mapping using local wall-clock time (DST-safe):
     * 00:00/12:00 at -90° (top), 03:00/15:00 at 0° (3 o'clock),
     * so an event's arc lands exactly where the hour hand points.
     */
    internal fun angle12(time: Long, timeZone: TimeZone = TimeZone.getDefault()): Float {
        val localMs = time + timeZone.getOffset(time)
        val mod12Ms = Math.floorMod(localMs, WINDOW_MS)
        return (mod12Ms.toDouble() / WINDOW_MS.toDouble() * 360.0 - 90.0).toFloat()
    }

    internal fun sweepDegrees(
        start: Long,
        end: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Float {
        if (end <= start) return 0f
        val localDeltaMs = (end + timeZone.getOffset(end)) - (start + timeZone.getOffset(start))
        // If wall-clock time stepped backwards during a fall-back repeated hour,
        // fall back to elapsed real duration so the arc stays positive.
        val spanMs = if (localDeltaMs > 0L) localDeltaMs else (end - start)
        return (spanMs.toDouble() / WINDOW_MS.toDouble() * 360.0)
            .toFloat()
            .coerceIn(0f, 360f)
    }
}
