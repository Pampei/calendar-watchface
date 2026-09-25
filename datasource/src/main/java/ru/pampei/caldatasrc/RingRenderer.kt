package ru.pampei.caldatasrc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.sin

object RingRenderer {

    const val SIZE = 450
    private const val BAND_RADIUS_FRACTION = 212f / 450f
    private const val STROKE_FRACTION = 26f / 3f / 450f
    // dash gap must be wider than the round caps (stroke/2 each side) so the
    // gaps stay visible on pill-shaped dashes
    private val DASH = floatArrayOf(12f, 25f)

    // "Liquid Glass": wide soft glow + translucent body (radial gradient,
    // transparent light inner rim -> deep outer rim) + bright thin outer-rim
    // edge.
    private const val GLOW_COLOR = 0x2E6FD1FF.toInt()
    private const val BODY_INNER = 0x66A8E4FF.toInt()
    private const val BODY_MID = 0x996FC3FF.toInt()
    private const val BODY_OUTER = 0xB33F9FD8.toInt()
    private const val EDGE_COLOR = 0x88CDEBFF.toInt()

    fun render(events: List<TodayEvent>, dayStart: Long): Bitmap {
        val size = SIZE
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size / 2f
        val bandRadius = size * BAND_RADIUS_FRACTION
        val sw = size * STROKE_FRACTION
        val gradRadius = bandRadius + sw * 0.8f

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = sw * 1.7f
            color = GLOW_COLOR
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = sw
            shader = RadialGradient(
                cx, cy, gradRadius,
                intArrayOf(0, BODY_INNER, BODY_MID, BODY_OUTER, 0),
                floatArrayOf(
                    0f,
                    (bandRadius - sw / 2f) / gradRadius,
                    bandRadius / gradRadius,
                    (bandRadius + sw / 2f) / gradRadius,
                    1f,
                ),
                Shader.TileMode.CLAMP,
            )
        }
        val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = sw * 0.16f
            color = EDGE_COLOR
        }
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
            // split the event into solid/dashed segments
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
                val dashed = merged.any { m -> m.first < e && m.second > s }
                drawGlassSegment(s, e, dashed, dayStart, cx, cy, bandRadius, sw, glowPaint, bodyPaint, edgePaint, canvas)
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
        dashed: Boolean,
        dayStart: Long,
        cx: Float,
        cy: Float,
        bandRadius: Float,
        sw: Float,
        glowPaint: Paint,
        bodyPaint: Paint,
        edgePaint: Paint,
        canvas: Canvas,
    ) {
        val a0 = angle12(s, dayStart)
        var sweep = angle12(e, dayStart) - a0
        while (sweep < 0f) sweep += 360f
        val pe = if (dashed) DashPathEffect(DASH, 0f) else null
        val cap = Paint.Cap.ROUND
        // 1) soft glow
        glowPaint.pathEffect = pe
        glowPaint.strokeCap = cap
        canvas.drawArc(cx - bandRadius, cy - bandRadius, cx + bandRadius, cy + bandRadius, a0, sweep, false, glowPaint)
        // 2) translucent glass body
        bodyPaint.pathEffect = pe
        bodyPaint.strokeCap = cap
        canvas.drawArc(cx - bandRadius, cy - bandRadius, cx + bandRadius, cy + bandRadius, a0, sweep, false, bodyPaint)
        // 3) bright edge highlight on the outer rim
        val r = bandRadius + sw * 0.30f
        edgePaint.pathEffect = pe
        edgePaint.strokeCap = cap
        canvas.drawArc(cx - r, cy - r, cx + r, cy + r, a0, sweep, false, edgePaint)
    }

    // 12-hour dial mapping: 00:00/12:00 at the top, 06:00/18:00 at 3 o'clock,
    // so an event's arc lands exactly where a clock hand would point.
    private fun angle12(time: Long, dayStart: Long): Float {
        val hours12 = (time - dayStart) / 3600000.0 % 12.0
        return (hours12 / 12.0 * 360.0 - 90.0).toFloat()
    }
}
