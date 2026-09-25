package ru.pampei.caldatasrc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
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
    // faint halo only — water, not a flashlight
    private const val GLOW_COLOR = 0x126FD1FF.toInt()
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

    fun render(events: List<TodayEvent>, dayStart: Long): Bitmap {
        val size = SIZE
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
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
                strokeWidth = sw * 1.4f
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
        for (ev in events) {
            // intervals where this event overlaps another one
            val overlaps = mutableListOf<Pair<Long, Long>>()
            for (o in events) {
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
                drawGlassSegment(s, e, dayStart, cx, cy, bandRadius, sw, if (overlapped) overlapPaints else normalPaints, canvas)
            }

            val a0 = angle12(ev.start, dayStart)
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
        s: Long,
        e: Long,
        dayStart: Long,
        cx: Float,
        cy: Float,
        bandRadius: Float,
        sw: Float,
        paints: GlassPaints,
        canvas: Canvas,
    ) {
        val a0 = angle12(s, dayStart)
        var sweep = angle12(e, dayStart) - a0
        while (sweep < 0f) sweep += 360f
        // 1) soft glow
        canvas.drawArc(cx - bandRadius, cy - bandRadius, cx + bandRadius, cy + bandRadius, a0, sweep, false, paints.glow)
        // 2) translucent glass body
        canvas.drawArc(cx - bandRadius, cy - bandRadius, cx + bandRadius, cy + bandRadius, a0, sweep, false, paints.body)
        // 3) bright edge highlight on the outer rim
        val r = bandRadius + sw * 0.30f
        canvas.drawArc(cx - r, cy - r, cx + r, cy + r, a0, sweep, false, paints.edge)
    }

    // 12-hour dial mapping: 00:00/12:00 at the top, 06:00/18:00 at 3 o'clock,
    // so an event's arc lands exactly where a clock hand would point.
    private fun angle12(time: Long, dayStart: Long): Float {
        val hours12 = (time - dayStart) / 3600000.0 % 12.0
        return (hours12 / 12.0 * 360.0 - 90.0).toFloat()
    }
}
