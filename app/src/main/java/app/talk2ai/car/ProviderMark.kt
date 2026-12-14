package app.talk2ai.car

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.withRotation
import androidx.core.graphics.withTranslation
import app.talk2ai.assistant.Provider
import app.talk2ai.car.OrbMotion.Companion.FULL_TURN
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Each assistant's mark, drawn in code in its brand colours so the driver sees at a glance who
 * is answering. These are simple look-alikes, not the companies' logo files. Not thread-safe.
 */
internal class ProviderMark {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private val oval = RectF()
    private var gradientRadius = 0f
    private var gradient: LinearGradient? = null

    /** Draws [provider]'s mark centred on (cx, cy), fitting in [r], with [alpha] (0-255). */
    fun draw(canvas: Canvas, provider: Provider, cx: Float, cy: Float, r: Float, alpha: Int) {
        when (provider) {
            Provider.CLAUDE -> burst(canvas, cx, cy, r, alpha)
            Provider.CHATGPT -> knot(canvas, cx, cy, r, alpha)
            Provider.GEMINI -> sparkle(canvas, cx, cy, r, alpha)
            Provider.DOT -> dot(canvas, cx, cy, r, alpha)
        }
    }

    /** Claude: a terracotta starburst of tapered rays. */
    private fun burst(canvas: Canvas, cx: Float, cy: Float, r: Float, alpha: Int) {
        stroke.shader = null
        stroke.color = CLAUDE
        stroke.alpha = alpha
        for (i in 0 until BURST_RAYS) {
            val angle = 2 * PI * i / BURST_RAYS
            // Alternate long and short rays, like a hand-drawn asterisk.
            val outer = r * if (i % 2 == 0) 1f else BURST_SHORT
            stroke.strokeWidth = r * BURST_WIDTH
            canvas.drawLine(
                cx + (r * BURST_INNER * cos(angle)).toFloat(), cy + (r * BURST_INNER * sin(angle)).toFloat(),
                cx + (outer * cos(angle)).toFloat(), cy + (outer * sin(angle)).toFloat(),
                stroke,
            )
        }
    }

    /** ChatGPT: six interlocking loops in a hexagonal rosette, white on green. */
    private fun knot(canvas: Canvas, cx: Float, cy: Float, r: Float, alpha: Int) {
        fill.shader = null
        fill.color = CHATGPT
        fill.alpha = alpha
        canvas.drawCircle(cx, cy, r, fill)
        stroke.shader = null
        stroke.color = Color.WHITE
        stroke.alpha = alpha
        stroke.strokeWidth = r * KNOT_WIDTH
        val loop = r * KNOT_LOOP
        for (i in 0 until KNOT_LOOPS) {
            canvas.withRotation(i * FULL_TURN / KNOT_LOOPS, cx, cy) {
                oval.set(cx - loop * KNOT_ASPECT, cy - r * KNOT_REACH, cx + loop * KNOT_ASPECT, cy - r * KNOT_REACH + 2 * loop)
                drawRoundRect(oval, loop, loop, stroke)
            }
        }
    }

    /** Gemini: a four-pointed sparkle with concave sides, blue to violet to rose. */
    private fun sparkle(canvas: Canvas, cx: Float, cy: Float, r: Float, alpha: Int) {
        if (gradient == null || gradientRadius != r) {
            gradientRadius = r
            gradient = LinearGradient(-r, r, r, -r, GEMINI, null, Shader.TileMode.CLAMP)
        }
        path.reset()
        val k = r * SPARKLE_WAIST
        path.moveTo(0f, -r)
        path.quadTo(k, -k, r, 0f)
        path.quadTo(k, k, 0f, r)
        path.quadTo(-k, k, -r, 0f)
        path.quadTo(-k, -k, 0f, -r)
        path.close()
        fill.shader = gradient
        fill.alpha = alpha
        canvas.withTranslation(cx, cy) { drawPath(path, fill) }
        fill.shader = null
    }

    /** Dot: a bright dot inside a ring. */
    private fun dot(canvas: Canvas, cx: Float, cy: Float, r: Float, alpha: Int) {
        fill.shader = null
        fill.color = DOT
        fill.alpha = alpha
        canvas.drawCircle(cx, cy, r * DOT_CORE, fill)
        stroke.shader = null
        stroke.color = DOT
        stroke.alpha = alpha
        stroke.strokeWidth = r * DOT_RING_WIDTH
        canvas.drawCircle(cx, cy, r * DOT_RING, stroke)
    }

    private companion object {
        const val BURST_RAYS = 12
        const val BURST_INNER = 0.18f
        const val BURST_SHORT = 0.72f
        const val BURST_WIDTH = 0.16f
        const val KNOT_LOOPS = 6
        const val KNOT_WIDTH = 0.08f
        const val KNOT_LOOP = 0.3f
        const val KNOT_ASPECT = 0.55f
        const val KNOT_REACH = 0.72f
        const val SPARKLE_WAIST = 0.16f
        const val DOT_CORE = 0.45f
        const val DOT_RING = 0.85f
        const val DOT_RING_WIDTH = 0.12f
        val CLAUDE = Color.rgb(0xD9, 0x77, 0x57)
        val CHATGPT = Color.rgb(0x10, 0xA3, 0x7F)
        val GEMINI = intArrayOf(Color.rgb(0x42, 0x85, 0xF4), Color.rgb(0x9B, 0x72, 0xCB), Color.rgb(0xD9, 0x65, 0x70))
        val DOT = Color.rgb(0xA9, 0x70, 0xFF)
    }
}
