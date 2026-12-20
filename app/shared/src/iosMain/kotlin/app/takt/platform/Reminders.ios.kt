package app.takt.platform

import app.takt.data.toNSData
import app.takt.logic.Reminder
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSLibraryDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNTimeIntervalNotificationTrigger
import platform.UserNotifications.UNUserNotificationCenter
import kotlin.coroutines.resume

/**
 * Local notifications through UNUserNotificationCenter. The sound is Takt's own soft chime, written once to
 * Library/Sounds, where the system looks for custom notification sounds.
 */
@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal object IosReminders : Reminders {
    private const val SOUND = "takt-remind.wav"
    private val center get() = UNUserNotificationCenter.currentNotificationCenter()
    private var soundReady = false

    override suspend fun allow(): Boolean = suspendCancellableCoroutine { c ->
        center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { granted, _ ->
            if (c.isActive) c.resume(granted)
        }
    }

    override suspend fun allowed(): Boolean = suspendCancellableCoroutine { c ->
        center.getNotificationSettingsWithCompletionHandler { s ->
            val st = s?.authorizationStatus
            if (c.isActive) c.resume(st == UNAuthorizationStatusAuthorized || st == UNAuthorizationStatusProvisional)
        }
    }

    private fun prepareSound(): Boolean {
        if (soundReady) return true
        val lib = NSSearchPathForDirectoriesInDomains(NSLibraryDirectory, NSUserDomainMask, true).firstOrNull() as? String ?: return false
        val dir = "$lib/Sounds"
        NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
        soundReady = SoundSynth.wav(Sound.Remind).toNSData().writeToFile("$dir/$SOUND", atomically = true)
        return soundReady
    }

    override fun replace(items: List<Reminder>) {
        center.removeAllPendingNotificationRequests()
        val sound = if (prepareSound()) UNNotificationSound.soundNamed(SOUND) else UNNotificationSound.defaultSound
        val now = NSDate().timeIntervalSince1970
        for (r in items) {
            val wait = r.atEpochSec - now
            if (wait < 1) continue
            val content = UNMutableNotificationContent()
            content.setTitle(r.title)
            content.setBody(r.body)
            content.setSound(sound)
            content.setThreadIdentifier("takt")
            if (r.target.isNotEmpty()) content.setUserInfo(mapOf<Any?, Any?>("target" to r.target))
            val trigger = UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(wait, repeats = false)
            center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(r.id, content, trigger), withCompletionHandler = null)
        }
    }
}
