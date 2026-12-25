package ru.pampei.caldatasrc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

object RingRenderer {

    const val SIZE = 450
    private const val BAND_RADIUS_FRACTION = 212f / 450f
    private const val STROKE_FRACTION = 26f / 3f / 450f
    // "Liquid Glass": wide soft glow + translucent body (radial gradient,
    // transparent light inner rim -> deep outer rim) + bright thin outer-rim
    // edge. Overlaps are expressed by opacity, not dashes: plain events are
    // more transparent, overlapping segments denser.
    // soft halo — liquid glass
    private const val GLOW_COLOR = 0x2E6FD1FF.toInt()
    private const val BODY_INNER = 0x4DA8E4FF.toInt()
    private const val BODY_MID = 0xA66FC3FF.toInt()
    private const val BODY_OUTER = 0xCC3F9FD8.toInt()
    private const val EDGE_COLOR = 0x99CDEBFF.toInt()

    private const val NORMAL_ALPHA = 0.55f
    private const val OVERLAP_ALPHA = 1.0f

    private fun scaled(color: Int, factor: Float): Int {
        val a = ((color ushr 24) * factor).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    private class GlassPaints(val glow: Paint, val body: Paint, val edge: Paint)

    private data class ClippedEvent(
        val start: Long,
        val end: Long,
        val drawStartDot: Boolean,
    )

    internal data class ArcSegment(
        val start: Long,
        val end: Long,
        val overlapped: Boolean,
        val capStart: Boolean,
        val capEnd: Boolean,
    )

    /**
     * Flattens overlapping intervals into disjoint elementary segments, merges
     * adjacent segments with the same overlap state, and marks which ends are
     * free outer endpoints (needing rounded caps) vs internal junctions.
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
                    drawStartDot = ev.start in windowStart until resolvedWindowEnd,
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

        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size / 2f
        val bandRadius = size * BAND_RADIUS_FRACTION
        val sw = size * STROKE_FRACTION
        val gradRadius = bandRadius + sw * 0.8f

        val stops = floatArrayOf(
            0f,
            (bandRadius - sw / 2f) / gradRadius,
            bandRadius / gradRadius,
            (bandRadius + sw / 2f) / gradRadius,
            1f,
        )
        fun glassPaints(alpha: Float, cap: Paint.Cap): GlassPaints = GlassPaints(
            glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = cap
                strokeWidth = sw * 1.7f
                color = scaled(GLOW_COLOR, alpha)
            },
            body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = cap
                strokeWidth = sw
                shader = RadialGradient(
                    cx, cy, gradRadius,
                    intArrayOf(0, scaled(BODY_INNER, alpha), scaled(BODY_MID, alpha), scaled(BODY_OUTER, alpha), 0),
                    stops,
                    Shader.TileMode.CLAMP,
                )
            },
            edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = cap
                strokeWidth = sw * 0.16f
                color = scaled(EDGE_COLOR, alpha)
            },
        )
        val normalRound = glassPaints(NORMAL_ALPHA, Paint.Cap.ROUND)
        val overlapRound = glassPaints(OVERLAP_ALPHA, Paint.Cap.ROUND)
        val normalButt = glassPaints(NORMAL_ALPHA, Paint.Cap.BUTT)
        val overlapButt = glassPaints(OVERLAP_ALPHA, Paint.Cap.BUTT)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0x99FFFFFF.toInt()
        }

        for (seg in segments) {
            val roundPaints = if (seg.overlapped) overlapRound else normalRound
            val buttPaints = if (seg.overlapped) overlapButt else normalButt
            drawGlassSegment(seg, timeZone, size, cx, cy, bandRadius, sw, roundPaints, buttPaints, canvas)
        }

        val dotStarts = LinkedHashSet<Long>()
        for (ev in clipped) {
            if (!ev.drawStartDot || !dotStarts.add(ev.start)) continue
            val a0 = angle12(ev.start, timeZone)
            val rad = Math.toRadians(a0.toDouble())
            canvas.drawCircle(
                cx + bandRadius * cos(rad).toFloat(),
                cy + bandRadius * sin(rad).toFloat(),
                sw * 0.30f,
                dotPaint,
            )
        }
        return bitmap
    }

    private fun drawGlassSegment(
        seg: ArcSegment,
        timeZone: TimeZone,
        size: Int,
        cx: Float,
        cy: Float,
        bandRadius: Float,
        sw: Float,
        roundPaints: GlassPaints,
        buttPaints: GlassPaints,
        canvas: Canvas,
    ) {
        val a0 = angle12(seg.start, timeZone)
        val sweep = sweepDegrees(seg.start, seg.end, timeZone)
        if (sweep <= 0f) return

        // Standalone segment with both outer ends free: draw in a single ROUND pass.
        if (seg.capStart && seg.capEnd && sweep < 359.95f) {
            drawArcLayers(a0, sweep, cx, cy, bandRadius, sw, roundPaints, canvas)
            return
        }

        // Segment touches a neighbor on at least one side (or forms a full 360° ring):
        // draw the arc body with BUTT caps so adjacent segments never double-blend at junctions,
        // and clip rounded half-caps strictly outside any free outer end.
        drawArcLayers(a0, sweep, cx, cy, bandRadius, sw, buttPaints, canvas)

        if (seg.capStart) {
            canvas.save()
            canvas.rotate(a0, cx, cy)
            canvas.clipRect(cx, 0f, size.toFloat(), cy)
            // Body lies in y > cy (clipped out); only the outer semicircle in y <= cy draws.
            drawArcLayers(0f, 1f, cx, cy, bandRadius, sw, roundPaints, canvas)
            canvas.restore()
        }
        if (seg.capEnd) {
            canvas.save()
            canvas.rotate(a0 + sweep, cx, cy)
            canvas.clipRect(cx, cy, size.toFloat(), size.toFloat())
            // Body lies in y < cy (clipped out); only the outer semicircle in y >= cy draws.
            drawArcLayers(-1f, 1f, cx, cy, bandRadius, sw, roundPaints, canvas)
            canvas.restore()
        }
    }

    private fun drawArcLayers(
        startAngle: Float,
        sweepAngle: Float,
        cx: Float,
        cy: Float,
        bandRadius: Float,
        sw: Float,
        paints: GlassPaints,
        canvas: Canvas,
    ) {
        // 1) soft glow
        canvas.drawArc(cx - bandRadius, cy - bandRadius, cx + bandRadius, cy + bandRadius, startAngle, sweepAngle, false, paints.glow)
        // 2) translucent glass body
        canvas.drawArc(cx - bandRadius, cy - bandRadius, cx + bandRadius, cy + bandRadius, startAngle, sweepAngle, false, paints.body)
        // 3) bright edge highlight on the outer rim
        val r = bandRadius + sw * 0.30f
        canvas.drawArc(cx - r, cy - r, cx + r, cy + r, startAngle, sweepAngle, false, paints.edge)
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
