package app.takt.logic

import app.takt.domain.model.Usage

/** Pure helpers for [Usage]: what to count and the numbers shown to the person. */
object UsageLog {
    private const val KEEP_DAYS = 400

    fun opened(u: Usage, epochDay: Int, nowSeconds: Long): Usage = u.copy(
        firstAt = if (u.firstAt == 0L) nowSeconds else u.firstAt,
        days = if (epochDay in u.days) u.days else (u.days + epochDay).takeLast(KEEP_DAYS),
    )

    fun planSaved(u: Usage, nowSeconds: Long): Usage = u.copy(
        plansSaved = u.plansSaved + 1,
        firstPlanSeconds = u.firstPlanSeconds ?: (nowSeconds - u.firstAt).takeIf { u.firstAt > 0 && it >= 0 },
    )

    /**
     * Came back on day N after the first day: true or false once day N has come, null before (not yet known).
     * The classic D1/D7/D30: opened on exactly that day.
     */
    fun returned(u: Usage, n: Int, today: Int): Boolean? {
        val first = u.days.minOrNull() ?: return null
        if (today < first + n) return null
        return (first + n) in u.days
    }

    /** Share of saved plans that needed no correction, in percent; null with too few plans to say. */
    fun cleanShare(u: Usage): Int? {
        if (u.plansSaved < 5) return null
        return ((u.plansSaved - u.corrections.coerceAtMost(u.plansSaved)) * 100 / u.plansSaved)
    }
}
