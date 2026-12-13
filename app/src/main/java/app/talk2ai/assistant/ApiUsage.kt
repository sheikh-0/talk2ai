package app.talk2ai.assistant

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import java.time.YearMonth
import java.util.Locale
import kotlin.math.roundToLong

/**
 * What the assistants have cost, all providers together. The answer and token totals run since the last reset;
 * [monthCostMicros] is the spend in [month] ("2026-12"), which the monthly limit is checked
 * against and which a reset leaves alone. Costs are in millionths of a dollar, priced per
 * model when each answer is added.
 */
data class ApiUsage(
    val answers: Long = 0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val searches: Long = 0,
    val costMicros: Long = 0,
    val month: String = "",
    val monthCostMicros: Long = 0,
) {
    /** Adds one answer given in [currentMonth]; a new month starts its spend from zero. */
    fun plus(usage: TokenUsage, currentMonth: String): ApiUsage {
        val micros = (usage.costUsd * MICROS_PER_USD).roundToLong()
        return copy(
            answers = answers + 1,
            inputTokens = inputTokens + usage.inputTokens,
            outputTokens = outputTokens + usage.outputTokens,
            searches = searches + usage.searches,
            costMicros = costMicros + micros,
            month = currentMonth,
            monthCostMicros = spentMicrosIn(currentMonth) + micros,
        )
    }

    /** Zeroes the running totals; this month's spend stays, so a reset doesn't lift the limit. */
    fun resetTotals(): ApiUsage = copy(answers = 0, inputTokens = 0, outputTokens = 0, searches = 0, costMicros = 0)

    val costUsd: Double get() = costMicros / MICROS_PER_USD

    fun spentUsdIn(currentMonth: String): Double = spentMicrosIn(currentMonth) / MICROS_PER_USD

    /** Why no assistant may be asked now, or null when it may: [limitUsd] (null = no limit) is spent. */
    fun limitMessage(limitUsd: Int?, currentMonth: String): String? {
        if (limitUsd == null || spentMicrosIn(currentMonth) < limitUsd * MICROS_PER_USD) return null
        return "This month's limit of $limitUsd dollars is reached"
    }

    private fun spentMicrosIn(currentMonth: String): Long = if (month == currentMonth) monthCostMicros else 0

    companion object {
        const val MICROS_PER_USD = 1_000_000.0

        fun formatUsd(usd: Double): String = String.format(Locale.US, "$%.2f", usd)
    }
}

/** Persists [ApiUsage] in app preferences so the totals survive restarts. */
class ApiUsageStore(context: Context, private val currentMonth: () -> String = { YearMonth.now().toString() }) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _usage = MutableStateFlow(load())
    val usage: StateFlow<ApiUsage> = _usage.asStateFlow()

    fun month(): String = currentMonth()

    /** Synchronized with [reset] so the saved totals are written in the order they were made. */
    @Synchronized
    fun add(tokens: TokenUsage) = save(_usage.updateAndGet { it.plus(tokens, currentMonth()) })

    @Synchronized
    fun reset() = save(_usage.updateAndGet(ApiUsage::resetTotals))

    private fun load() = ApiUsage(
        answers = prefs.getLong(KEY_ANSWERS, 0),
        inputTokens = prefs.getLong(KEY_INPUT, 0),
        outputTokens = prefs.getLong(KEY_OUTPUT, 0),
        searches = prefs.getLong(KEY_SEARCHES, 0),
        costMicros = prefs.getLong(KEY_COST, 0),
        month = prefs.getString(KEY_MONTH, null).orEmpty(),
        monthCostMicros = prefs.getLong(KEY_MONTH_COST, 0),
    )

    private fun save(usage: ApiUsage) = prefs.edit {
        putLong(KEY_ANSWERS, usage.answers)
        putLong(KEY_INPUT, usage.inputTokens)
        putLong(KEY_OUTPUT, usage.outputTokens)
        putLong(KEY_SEARCHES, usage.searches)
        putLong(KEY_COST, usage.costMicros)
        putString(KEY_MONTH, usage.month)
        putLong(KEY_MONTH_COST, usage.monthCostMicros)
    }

    private companion object {
        const val PREFS = "api_usage"
        const val KEY_ANSWERS = "answers"
        const val KEY_INPUT = "input_tokens"
        const val KEY_OUTPUT = "output_tokens"
        const val KEY_SEARCHES = "searches"
        const val KEY_COST = "cost_micros"
        const val KEY_MONTH = "month"
        const val KEY_MONTH_COST = "month_cost_micros"
    }
}
