package app.talk2ai.car

import android.graphics.*
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import app.talk2ai.assistant.Provider
import app.talk2ai.assistant.Turn
import app.talk2ai.talk.TalkState
import app.talk2ai.talk.TalkState.Phase
import kotlin.math.min

/** The surface renders on one thread. Text is laid out only when its content or bounds change. */
class TalkRenderer {
    private val mark = ProviderMark()
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private data class Copy(val status: String, val title: String, val detail: String?, val warning: Boolean)
    private data class Key(val text: Copy, val width: Int, val height: Int, val dpi: Int, val color: Int)
    private data class Line(val layout: StaticLayout, val gap: Float)
    private var last: Key? = null
    private var lines = emptyList<Line>()
    var orbArea: RectF? = null
        private set

    internal fun draw(canvas: Canvas, bounds: Rect, state: TalkState, dpi: Int, provider: Provider, timeMs: Long, car: CarStatus = CarStatus()) {
        canvas.drawColor(0xFF080D14.toInt())
        if (bounds.isEmpty) return
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val stacked = w < h * 1.08f
        val left = bounds.left + w * if (stacked) 0.07f else 0.378f
        val width = (w * (if (stacked) 0.86f else 0.57f)).toInt().coerceAtLeast(1)
        val top = bounds.top + if (stacked) h * 0.48f else 0f
        val height = (bounds.bottom - top).toInt()
        val area = if (stacked) RectF(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), top)
            else RectF(bounds.left.toFloat(), bounds.top.toFloat(), left, bounds.bottom.toFloat())
        orbArea = area
        val color = mark.accent(provider)
        val key = Key(copy(state, provider, car), width, height, dpi, color)
        if (last != key) {
            lines = layout(key)
            last = key
        }
        canvas.withClip(bounds) {
            val radius = min(area.width(), area.height()) * 0.304f
            mark.draw(this, provider, area.centerX(), area.centerY(), radius, OrbMotion.at(state.phase, timeMs), timeMs)
            val total = lines.sumOf { it.layout.height + it.gap.toDouble() }.toFloat()
            var y = top + (height - total).coerceAtLeast(0f) / 2
            lines.forEach { line ->
                y += line.gap
                withTranslation(left, y) { line.layout.draw(this) }
                y += line.layout.height
            }
        }
    }

    private fun copy(state: TalkState, provider: Provider, car: CarStatus): Copy {
        paneDetail(state, car)?.let { return Copy(provider.label, it, null, false) }
        val prompt = state.transcript.lastOrNull { it.role == Turn.Role.USER }?.text
        val reply = state.transcript.lastOrNull()?.takeIf { it.role == Turn.Role.ASSISTANT }?.text
        val status = when (state.phase) {
            Phase.IDLE -> car.wakeLabel
            Phase.CONNECTING -> "Connecting"
            Phase.LISTENING -> "Listening"
            Phase.THINKING -> "Thinking"
            Phase.SPEAKING -> "Speaking"
        }
        val label = provider.label + "   ·   " + status
        car.download(state)?.let {
            val ready = it.stage == app.talk2ai.voice.SpeechPack.Stage.READY
            return Copy(label, it.label, if (ready) "Tap to try again" else "Check your phone when parked", !ready)
        }
        state.message?.let { return Copy(label, it, "Tap to try again", true) }
        return when (state.phase) {
            Phase.CONNECTING -> Copy(label, "One moment…", null, false)
            Phase.LISTENING -> Copy(label, state.partial ?: if (state.followUp) "Anything else?" else "Go ahead…", null, false)
            Phase.THINKING -> Copy(label, state.partial ?: prompt ?: "One moment…", null, false)
            Phase.IDLE, Phase.SPEAKING -> when {
                reply != null -> Copy(label, reply, prompt, false)
                state.active -> Copy(label, "Speaking…", null, false)
                car.drive -> Copy(label, "Wait for the tone", "Or tap the circle to talk", false)
                else -> Copy(label, "Tap to talk", "Enable Drive mode on your phone when parked.", false)
            }
        }
    }

    private fun layout(key: Key): List<Line> {
        val h = key.height.toFloat()
        val w = key.width.toFloat()
        val base = min(w / 15.7f, h / 8.6f).coerceAtMost(42f * key.dpi.coerceAtLeast(160) / 160f)
        val gap = base * 0.43f
        fun block(text: String, size: Float, color: Int, weight: Boolean, maxLines: Int): StaticLayout {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                textSize = size
                typeface = if (weight) medium else Typeface.DEFAULT
            }
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, key.width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false)
                .setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
                .setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END)
                .setLineSpacing(0f, 1.07f).build()
        }
        val text = key.text
        val titleSize = base * when {
            text.title.length <= 18 -> 1.25f
            text.title.length <= 68 -> 1f
            else -> 0.87f
        }
        val header = block(text.status, base * 0.64f, if (text.warning) 0xFFFFB295.toInt() else key.color, true, 1)
        val detail = text.detail?.let { block(it, base * 0.68f, 0xFFB3C1D0.toInt(), false, 2) }
        val room = h * 0.91f - header.height - gap - (detail?.let { it.height + gap } ?: 0f)
        var count = 4
        var title = block(text.title, titleSize, Color.WHITE, true, count)
        while (title.height > room && count > 1) title = block(text.title, titleSize, Color.WHITE, true, --count)
        return buildList {
            add(Line(header, 0f))
            add(Line(title, gap))
            if (detail != null) add(Line(detail, gap))
        }
    }
}
