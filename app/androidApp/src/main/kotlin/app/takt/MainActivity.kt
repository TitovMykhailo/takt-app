package app.takt

import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.takt.data.AndroidContext

class MainActivity : ComponentActivity() {
    private lateinit var platform: AndroidPlatform

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AndroidContext.app = applicationContext
        platform = AndroidPlatform(this)
        val services = platform.services()
        // «Remove animations» in the system accessibility settings turns animator scale to 0.
        val reduceMotion = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        setContent { TaktApp(services, appearance = Appearance(reduceMotion = reduceMotion)) }
        platform.receive(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        platform.receive(intent)
    }
}
