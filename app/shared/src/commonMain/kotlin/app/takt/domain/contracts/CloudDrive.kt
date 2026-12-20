package app.takt.domain.contracts

/**
 * A private folder of the app in the person's cloud (iCloud on Apple devices): the calendar as one file and
 * every attachment as a file of its own. Nobody but the person, not even Takt, can read it.
 */
interface CloudDrive {
    /** Null when it can be used; otherwise why not, in words for the person. */
    fun unavailableReason(): String?
    suspend fun read(name: String): ByteArray?
    suspend fun write(name: String, bytes: ByteArray): Boolean
    /** Every file in the folder, also those not downloaded yet; null while the cloud cannot say (then nothing is written). */
    suspend fun names(): Set<String>?
    /** Another device changed something; called on any thread. */
    fun listenChanges(onCloudChange: () -> Unit)
}
