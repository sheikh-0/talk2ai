package app.talk2ai.car

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.withRotation
import app.talk2ai.assistant.Provider
import app.talk2ai.assistant.Turn
import app.talk2ai.talk.TalkState
import kotlin.math.max
import kotlin.math.min

/**
 * Draws one frame for the car: a circle with the assistant's mark, moving and ringed in a colour
 * for what it's doing, its label, and on the right the last thing the user said and the answer.
 * Not thread-safe.
 */
class TalkRenderer {

    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DISC }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val mark = ProviderMark()
    private val arc = RectF()
    private val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    // The text layouts of the last frame, reused while the text and size stay the same.
    private var laidOut: List<Block>? = null
    private var laidOutSize = 0L
    private var layouts: List<StaticLayout> = emptyList()
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DIM
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val userPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = DIM }
    private val replyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val messagePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = WARNING }

    /** The status circle's column in the last frame: tapping anywhere in it talks or stops. */
    var orbArea: RectF? = null
        private set

    /** Draws a frame; [provider] is shown in the circle, which moves with [timeMs] while active. */
    fun draw(canvas: Canvas, bounds: Rect, state: TalkState, dpi: Int, provider: Provider, timeMs: Long) {
        canvas.drawColor(Color.BLACK)
        val scale = (if (dpi > 0) dpi else DEFAULT_DPI) / DEFAULT_DPI.toFloat()
        val pad = PAD_DP * scale
        val orbColumn = bounds.width() * ORB_COLUMN_FRACTION
        orbArea = RectF(bounds.left.toFloat(), bounds.top.toFloat(), bounds.left + orbColumn, bounds.bottom.toFloat())
        drawOrb(canvas, bounds, orbColumn, state, scale, provider, OrbMotion.at(state.phase, timeMs))

        val textLeft = bounds.left + orbColumn
        val textWidth = (bounds.right - pad - textLeft).toInt()
        if (textWidth <= 0) return
        val blocks = blocksFor(state, scale)
        val size = textWidth.toLong() shl Int.SIZE_BITS or bounds.height().toLong()
        if (blocks != laidOut || size != laidOutSize) {
            layouts = layOut(blocks, textWidth, bounds.height() - 2 * pad, scale)
            laidOut = blocks
            laidOutSize = size
        }
        val total = layouts.sumOf { it.height } + (layouts.size - 1).coerceAtLeast(0) * (GAP_DP * scale).toInt()
        var y = bounds.top + max(pad, (bounds.height() - total) / 2f)
        layouts.forEach { layout ->
            canvas.save()
            canvas.translate(textLeft, y)
            layout.draw(canvas)
            canvas.restore()
            y += layout.height + GAP_DP * scale
        }
    }

    private fun drawOrb(
        canvas: Canvas,
        bounds: Rect,
        column: Float,
        state: TalkState,
        scale: Float,
        provider: Provider,
        motion: OrbMotion,
    ) {
        val cx = bounds.left + column / 2
        val labelSize = LABEL_SP * scale
        val radius = min(column * ORB_FRACTION, bounds.height() * ORB_HEIGHT_FRACTION)
        val cy = bounds.exactCenterY() - labelSize
        val idle = state.phase == TalkState.Phase.IDLE
        val color = colorFor(state.phase)
        canvas.drawCircle(cx, cy, radius, orbPaint)

        // The ring: what the assistant is doing.
        ringPaint.color = color
        ringPaint.strokeWidth = RING_DP * scale * if (state.phase == TalkState.Phase.SPEAKING) motion.scale * 2 else 1f
        ringPaint.alpha = if (idle) IDLE_ALPHA else FULL_ALPHA
        canvas.drawCircle(cx, cy, radius, ringPaint)
        motion.wave?.let { wave ->
            ringPaint.strokeWidth = RING_DP * scale
            ringPaint.alpha = (RING_ALPHA * (1 - wave)).toInt()
            canvas.drawCircle(cx, cy, radius + RING_GAP_DP * scale * (1 + WAVE_REACH * wave), ringPaint)
        }
        motion.arcStart?.let { start ->
            val r = radius + RING_GAP_DP * scale
            arc.set(cx - r, cy - r, cx + r, cy + r)
            ringPaint.strokeWidth = RING_DP * scale * 2
            ringPaint.alpha = FULL_ALPHA
            canvas.drawArc(arc, start, ARC_SWEEP, false, ringPaint)
        }

        // The mark: who is answering.
        canvas.withRotation(motion.rotation, cx, cy) {
            mark.draw(this, provider, cx, cy, radius * MARK_FRACTION * motion.scale, if (idle) MARK_IDLE_ALPHA else FULL_ALPHA)
        }

        labelPaint.textSize = labelSize
        namePaint.textSize = labelSize
        val nameY = cy + radius + labelSize * LABEL_OFFSET + RING_GAP_DP * scale
        canvas.drawText(provider.label, cx, nameY, namePaint)
        canvas.drawText(labelFor(state), cx, nameY + labelSize * LINE_SPACING, labelPaint)
    }

    private data class Block(val text: String, val paint: TextPaint, val maxLines: Int)

    private fun blocksFor(state: TalkState, scale: Float): List<Block> {
        userPaint.textSize = USER_SP * scale
        replyPaint.textSize = REPLY_SP * scale
        messagePaint.textSize = USER_SP * scale
        val lastUser = state.transcript.lastOrNull { it.role == Turn.Role.USER }?.text
        val lastReply = state.transcript.lastOrNull()?.takeIf { it.role == Turn.Role.ASSISTANT }?.text
        val blocks = mutableListOf<Block>()
        when (state.phase) {
            TalkState.Phase.LISTENING -> when {
                state.partial != null -> blocks += Block(state.partial, replyPaint, PARTIAL_LINES)
                !state.followUp -> blocks += Block(HINT_LISTENING, userPaint, HINT_LINES)
            }
            TalkState.Phase.THINKING -> lastUser?.let { blocks += Block(it, replyPaint, PARTIAL_LINES) }
            TalkState.Phase.SPEAKING, TalkState.Phase.IDLE -> {
                if (lastReply != null) {
                    lastUser?.let { blocks += Block(it, userPaint, USER_LINES) }
                    blocks += Block(lastReply, replyPaint, FILL)
                } else if (state.message == null && state.phase == TalkState.Phase.IDLE) {
                    blocks += Block(HINT_IDLE, userPaint, HINT_LINES)
                }
            }
        }
        state.message?.let { blocks += Block(it, messagePaint, MESSAGE_LINES) }
        return blocks
    }

    /** Lays the blocks out top to bottom; the answer gets whatever lines are left. */
    private fun layOut(blocks: List<Block>, width: Int, height: Float, scale: Float): List<StaticLayout> {
        val fixed = blocks.map { if (it.maxLines == FILL) null else layout(it, width, it.maxLines) }
        val used = fixed.sumOf { it?.height ?: 0 } + blocks.size * GAP_DP * scale
        return blocks.mapIndexed { i, block ->
            fixed[i] ?: layout(block, width, ((height - used) / block.paint.fontSpacing).toInt().coerceAtLeast(1))
        }
    }

    private fun layout(block: Block, width: Int, maxLines: Int): StaticLayout =
        StaticLayout.Builder.obtain(block.text, 0, block.text.length, block.paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()

    private fun colorFor(phase: TalkState.Phase): Int = when (phase) {
        TalkState.Phase.IDLE -> DIM
        TalkState.Phase.LISTENING -> LISTENING
        TalkState.Phase.THINKING -> THINKING
        TalkState.Phase.SPEAKING -> SPEAKING
    }

    private fun labelFor(state: TalkState): String = when (state.phase) {
        TalkState.Phase.IDLE -> "Tap to talk"
        TalkState.Phase.LISTENING -> if (state.followUp) "Anything else?" else "Listening"
        TalkState.Phase.THINKING -> "Thinking"
        TalkState.Phase.SPEAKING -> "Speaking"
    }

    private companion object {
        const val DEFAULT_DPI = 160
        const val PAD_DP = 24f
        const val GAP_DP = 14f
        const val ORB_COLUMN_FRACTION = 0.32f
        const val ORB_FRACTION = 0.3f
        const val ORB_HEIGHT_FRACTION = 0.2f
        const val RING_DP = 3f
        const val RING_GAP_DP = 10f
        const val LABEL_SP = 22f
        const val LABEL_OFFSET = 1.8f
        const val USER_SP = 22f
        const val REPLY_SP = 30f
        const val PARTIAL_LINES = 4
        const val USER_LINES = 2
        const val HINT_LINES = 3
        const val MESSAGE_LINES = 3
        const val FILL = Int.MAX_VALUE
        const val FULL_ALPHA = 255
        const val IDLE_ALPHA = 110
        const val RING_ALPHA = 160
        const val MARK_IDLE_ALPHA = 170
        const val MARK_FRACTION = 0.62f
        const val WAVE_REACH = 2.5f
        const val ARC_SWEEP = 90f
        const val LINE_SPACING = 1.3f
        val DISC = Color.rgb(0x1E, 0x1F, 0x22)
        val DIM = Color.rgb(0x9A, 0xA0, 0xA6)
        val LISTENING = Color.rgb(0x7C, 0xD4, 0xFF)
        val THINKING = Color.rgb(0xFF, 0xC8, 0x57)
        val SPEAKING = Color.rgb(0x7D, 0xDB, 0x8E)
        val WARNING = Color.rgb(0xFF, 0x9E, 0x80)
        const val HINT_IDLE = "Ask anything. Tap the circle, speak, and the answer is read aloud."
        const val HINT_LISTENING = "Go ahead, I'm listening."
    }
}
