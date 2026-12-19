package pt.launcher.tv

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.app.role.RoleManager
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.view.KeyEvent
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

class MainActivity : Activity() {

    private lateinit var web: WebView
    private val prefs by lazy { getSharedPreferences("usage", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.setBackgroundColor(0xFF06080C.toInt())
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        web.webViewClient = WebViewClient()
        web.addJavascriptInterface(Bridge(), "Android")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.hasCategory(Intent.CATEGORY_HOME) == true) js("window.press&&window.press('home')")
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        js("window.onResume&&window.onResume()")
    }

    override fun onPause() {
        super.onPause()
        web.onPause()
    }

    @Deprecated("Um launcher nunca sai com o botão Voltar")
    override fun onBackPressed() {
        js("window.press&&window.press('back')")
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val nav: String? = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> "up"
            KeyEvent.KEYCODE_DPAD_DOWN -> "down"
            KeyEvent.KEYCODE_DPAD_LEFT -> "left"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            else -> null
        }
        val act: String? = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "ok"
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> "back"
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> "menu"
            KeyEvent.KEYCODE_PROG_RED -> "red"
            KeyEvent.KEYCODE_PROG_GREEN -> "green"
            KeyEvent.KEYCODE_PROG_YELLOW -> "yellow"
            KeyEvent.KEYCODE_PROG_BLUE -> "blue"
            KeyEvent.KEYCODE_1 -> "1"
            KeyEvent.KEYCODE_2 -> "2"
            KeyEvent.KEYCODE_3 -> "3"
            KeyEvent.KEYCODE_4 -> "4"
            KeyEvent.KEYCODE_5 -> "5"
            else -> null
        }
        val k = nav ?: act ?: return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_DOWN && (nav != null || e.repeatCount == 0)) {
            js("window.press&&window.press('$k')")
        }
        return true
    }

    private fun js(code: String) {
        web.post { web.evaluateJavascript(code, null) }
    }

    private fun toB64(d: Drawable, size: Int): String {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, size, size)
        d.draw(c)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun bestController(): MediaController? {
        return try {
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val list = msm.getActiveSessions(ComponentName(this, NotifService::class.java))
            var best: MediaController? = null
            for (c in list) {
                val st = c.playbackState?.state
                if (st == PlaybackState.STATE_PLAYING) return c
                if (best == null && st == PlaybackState.STATE_PAUSED) best = c
            }
            best
        } catch (e: Exception) {
            null
        }
    }

    inner class Bridge {

        @JavascriptInterface
        fun apps(): String {
            val pm = packageManager
            val seen = LinkedHashMap<String, ResolveInfo>()
            val tv = HashSet<String>()
            for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
                val i = Intent(Intent.ACTION_MAIN).addCategory(cat)
                for (ri in pm.queryIntentActivities(i, 0)) {
                    val p = ri.activityInfo.packageName
                    if (p == packageName) continue
                    if (cat == Intent.CATEGORY_LEANBACK_LAUNCHER) tv.add(p)
                    if (!seen.containsKey(p)) seen[p] = ri
                }
            }
            val rows = seen.entries.map { it.key to it.value }
                .sortedBy { it.second.loadLabel(pm).toString().lowercase() }
            val arr = JSONArray()
            for ((p, ri) in rows) {
                val o = JSONObject()
                o.put("pkg", p)
                o.put("label", ri.loadLabel(pm).toString())
                o.put("tv", tv.contains(p))
                try {
                    o.put("icon", toB64(ri.loadIcon(pm), 96))
                } catch (e: Exception) {
                }
                arr.put(o)
            }
            return arr.toString()
        }

        @JavascriptInterface
        fun launch(pkg: String) {
            runOnUiThread {
                val pm = packageManager
                val i = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                    try {
                        startActivity(i)
                        prefs.edit()
                            .putLong("t_$pkg", System.currentTimeMillis())
                            .putInt("n_$pkg", prefs.getInt("n_$pkg", 0) + 1)
                            .apply()
                    } catch (e: Exception) {
                    }
                }
            }
        }

        @JavascriptInterface
        fun usage(): String {
            val o = JSONObject()
            for ((k, v) in prefs.all) {
                if (k.startsWith("t_") && v is Long) {
                    val p = k.substring(2)
                    val e = JSONObject()
                    e.put("t", v)
                    e.put("n", prefs.getInt("n_$p", 0))
                    o.put(p, e)
                }
            }
            return o.toString()
        }

        @JavascriptInterface
        fun openSettings(kind: String) {
            runOnUiThread {
                val action = when (kind) {
                    "wifi" -> Settings.ACTION_WIFI_SETTINGS
                    "notif" -> "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"
                    else -> Settings.ACTION_SETTINGS
                }
                try {
                    startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    try {
                        startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e2: Exception) {
                    }
                }
            }
        }

        @JavascriptInterface
        fun isDefault(): Boolean {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val ri = packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
            return ri?.activityInfo?.packageName == packageName
        }

        @JavascriptInterface
        fun setDefault() {
            runOnUiThread {
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        val rm = getSystemService(RoleManager::class.java)
                        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                            startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
                            return@runOnUiThread
                        }
                    }
                    startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    try {
                        startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e2: Exception) {
                    }
                }
            }
        }

        @JavascriptInterface
        fun notifAccess(): Boolean {
            val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
            return s.contains(packageName)
        }

        @JavascriptInterface
        fun nowPlaying(): String {
            val c = bestController() ?: return ""
            return try {
                val md = c.metadata
                val o = JSONObject()
                o.put("title", md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "")
                o.put("artist", md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "")
                o.put("playing", c.playbackState?.state == PlaybackState.STATE_PLAYING)
                o.put("pkg", c.packageName)
                o.toString()
            } catch (e: Exception) {
                ""
            }
        }

        @JavascriptInterface
        fun media(cmd: String) {
            val c = bestController() ?: return
            try {
                val tc = c.transportControls
                when (cmd) {
                    "playpause" -> if (c.playbackState?.state == PlaybackState.STATE_PLAYING) tc.pause() else tc.play()
                    "next" -> tc.skipToNext()
                    "prev" -> tc.skipToPrevious()
                }
            } catch (e: Exception) {
            }
        }
    }
}
