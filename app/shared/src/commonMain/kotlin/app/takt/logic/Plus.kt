package app.takt.logic

/**
 * «Такт Плюс»: the products and whether Plus is on. See PRODUCT.md §3.1 for what Plus brings.
 *
 * Until the products exist in App Store Connect (a paid Apple Developer Program is needed), [ENFORCED] stays false:
 * every feature is open to everyone and the Plus screen only shows what is coming.
 */
object Plus {
    const val YEAR = "app.takt.plus.year"
    const val MONTH = "app.takt.plus.month"
    const val LIFETIME = "app.takt.plus.lifetime"
    val ids = listOf(YEAR, MONTH, LIFETIME)

    const val ENFORCED = false

    fun owns(owned: Set<String>): Boolean = owned.any { it in ids }

    /** Plus features are open: bought, or not enforced yet. */
    fun open(owned: Set<String>): Boolean = !ENFORCED || owns(owned)

    /** The order on the screen: the year first (the main offer), then the month, then «forever». */
    fun <T> sorted(items: List<T>, id: (T) -> String): List<T> = items.sortedBy { ids.indexOf(id(it)).let { i -> if (i < 0) 99 else i } }
}
