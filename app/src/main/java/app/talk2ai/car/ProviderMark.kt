package app.talk2ai.car

import android.graphics.*
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import app.talk2ai.assistant.Provider
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Render in local, 24-unit coordinates so shaders and artwork can be reused at any surface density. */
internal class ProviderMark {
    private val openAI = PathParser.createPathFromPathData(MarkPaths.OPENAI)
    private val claude = PathParser.createPathFromPathData(MarkPaths.CLAUDE)
    private val gemini = PathParser.createPathFromPathData(MarkPaths.GOOGLEGEMINI)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val geminiInk = LinearGradient(
        -10f, 9f, 8f, -9f, intArrayOf(0xFF67CDFF.toInt(), 0xFFA694FF.toInt(), 0xFFFF99B4.toInt()),
        null, Shader.TileMode.CLAMP,
    )
    private val halos = Provider.entries.associateWith { provider ->
        val color = accent(provider)
        RadialGradient(0f, 0f, 40f,
            intArrayOf(ColorUtils.setAlphaComponent(color, 80), ColorUtils.setAlphaComponent(color, 32),
                ColorUtils.setAlphaComponent(color, 0)), floatArrayOf(0f, 0.46f, 1f), Shader.TileMode.CLAMP)
    }
    private val discs = Provider.entries.associateWith { provider ->
        val color = accent(provider)
        LinearGradient(-10f, -18f, 12f, 18f, ColorUtils.blendARGB(0xFF111721.toInt(), color, 0.27f),
            ColorUtils.blendARGB(0xFF090F18.toInt(), color, 0.06f), Shader.TileMode.CLAMP)
    }

    fun accent(provider: Provider) = when (provider) {
        Provider.CHATGPT -> 0xFF68E3C0.toInt()
        Provider.CLAUDE -> 0xFFFFA47E.toInt()
        Provider.GEMINI -> 0xFF9BB7FF.toInt()
        Provider.DOT -> 0xFFC09BFF.toInt()
    }

    fun draw(canvas: Canvas, provider: Provider, cx: Float, cy: Float, radius: Float, motion: OrbMotion, time: Long) {
        val scale = radius / 20f
        canvas.withTranslation(cx, cy) {
            withScale(scale, scale) {
                val color = accent(provider)
                fill.shader = halos.getValue(provider)
                drawCircle(0f, 0f, 40f, fill)
                fill.shader = discs.getValue(provider)
                drawCircle(0f, 0f, 20f, fill)
                fill.shader = null
                line.color = color
                line.alpha = 115
                line.strokeWidth = 0.27f
                drawCircle(0f, 0f, 20f, line)
                motion.wave?.let { wave ->
                    line.alpha = ((1 - wave) * 195).toInt()
                    line.strokeWidth = 0.42f
                    drawCircle(0f, 0f, 20.5f + 6f * wave, line)
                }
                motion.arcStart?.let {
                    line.alpha = 235
                    line.strokeWidth = 0.68f
                    drawArc(-22f, -22f, 22f, 22f, it, 82f, false, line)
                }
                if (motion.speaking) drawVoice(this, time)
                // Keep the glyph upright while the perimeter moves.
                withScale(motion.scale, motion.scale) {
                    fill.color = if (provider == Provider.CHATGPT) Color.WHITE else color
                    if (provider == Provider.GEMINI) fill.shader = geminiInk
                    if (provider == Provider.DOT) {
                        drawCircle(0f, 0f, 7.7f, fill)
                        line.strokeWidth = 1.1f
                        line.alpha = 210
                        drawCircle(0f, 0f, 11.6f, line)
                    } else {
                        val shape = when (provider) {
                            Provider.CHATGPT -> openAI
                            Provider.CLAUDE -> claude
                            else -> gemini
                        }
                        withTranslation(-12f, -12f) { drawPath(shape, fill) }
                    }
                    fill.shader = null
                }
            }
        }
    }

    private fun drawVoice(canvas: Canvas, time: Long) {
        line.strokeWidth = 0.61f
        val t = (time % 3600) * 2 * PI / 3600
        repeat(96) { i ->
            val a = i * 2 * PI / 96
            val v = (0.5 + 0.29 * sin(5 * a + 3 * t) + 0.21 * cos(9 * a - 5 * t)).toFloat()
            val x = cos(a).toFloat()
            val y = sin(a).toFloat()
            val outer = 21.9f + 3.6f * v * v
            line.alpha = (85 + 160 * v).toInt()
            canvas.drawLine(21.3f * x, 21.3f * y, outer * x, outer * y, line)
        }
    }
}
