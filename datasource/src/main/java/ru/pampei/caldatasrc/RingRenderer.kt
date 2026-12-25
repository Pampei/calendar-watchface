package ru.pampei.caldatasrc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import java.util.TimeZone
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
        fun glassPaints(alpha: Float): GlassPaints = GlassPaints(
            glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = sw * 1.7f
                color = scaled(GLOW_COLOR, alpha)
            },
            body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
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
                strokeCap = Paint.Cap.ROUND
                strokeWidth = sw * 0.16f
                color = scaled(EDGE_COLOR, alpha)
            },
        )
        val normalPaints = glassPaints(NORMAL_ALPHA)
        val overlapPaints = glassPaints(OVERLAP_ALPHA)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0x99FFFFFF.toInt()
        }
        for (ev in clipped) {
            // intervals where this event overlaps another one inside the window
            val overlaps = mutableListOf<Pair<Long, Long>>()
            for (o in clipped) {
                if (o === ev) continue
                val s = maxOf(ev.start, o.start)
                val e = minOf(ev.end, o.end)
                if (e > s) overlaps += s to e
            }
            overlaps.sortBy { it.first }
            val merged = mutableListOf<Pair<Long, Long>>()
            for ((s, e) in overlaps) {
                val last = merged.lastOrNull()
                if (last != null && s <= last.second) {
                    merged[merged.size - 1] = last.first to maxOf(last.second, e)
                } else {
                    merged += s to e
                }
            }
            // split the event into plain/overlap segments
            val points = sortedSetOf(ev.start, ev.end)
            for ((s, e) in merged) {
                if (s > ev.start) points += s
                if (e < ev.end) points += e
            }
            val pts = points.toList()
            for (i in 0 until pts.size - 1) {
                val s = pts[i]
                val e = pts[i + 1]
                if (e <= s) continue
                val overlapped = merged.any { m -> m.first < e && m.second > s }
                drawGlassSegment(s, e, timeZone, cx, cy, bandRadius, sw, if (overlapped) overlapPaints else normalPaints, canvas)
            }

            if (ev.drawStartDot) {
                val a0 = angle12(ev.start, timeZone)
                val rad = Math.toRadians(a0.toDouble())
                canvas.drawCircle(
                    cx + bandRadius * cos(rad).toFloat(),
                    cy + bandRadius * sin(rad).toFloat(),
                    sw * 0.30f,
                    dotPaint,
                )
            }
        }
        return bitmap
    }

    private fun drawGlassSegment(
        s: Long,
        e: Long,
        timeZone: TimeZone,
        cx: Float,
        cy: Float,
        bandRadius: Float,
        sw: Float,
        paints: GlassPaints,
        canvas: Canvas,
    ) {
        val a0 = angle12(s, timeZone)
        val sweep = sweepDegrees(s, e, timeZone)
        if (sweep <= 0f) return
        // 1) soft glow
        canvas.drawArc(cx - bandRadius, cy - bandRadius, cx + bandRadius, cy + bandRadius, a0, sweep, false, paints.glow)
        // 2) translucent glass body
        canvas.drawArc(cx - bandRadius, cy - bandRadius, cx + bandRadius, cy + bandRadius, a0, sweep, false, paints.body)
        // 3) bright edge highlight on the outer rim
        val r = bandRadius + sw * 0.30f
        canvas.drawArc(cx - r, cy - r, cx + r, cy + r, a0, sweep, false, paints.edge)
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
