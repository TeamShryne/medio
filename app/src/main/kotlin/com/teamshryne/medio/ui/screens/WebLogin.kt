package com.teamshryne.medio.ui.screens

import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.teamshryne.medio.core.cache.SyncRepository
import com.teamshryne.medio.core.prefs.AppPrefs
import com.teamshryne.medio.core.session.MedioSession
import dagger.hilt.android.EntryPointAccessors
import com.teamshryne.medio.di.AppEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * WebView login: loads music.youtube.com, the user signs in with
 * Google, we poll the CookieManager for SAPISID-family cookies and
 * hand them to the Go session. Falls back to manual paste in the
 * parent Login screen if the WebView flow is blocked by Google.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebLoginScreen(onDone: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableFloatStateOf(0f) }
    var status by remember { mutableStateOf("Sign in with your Google account") }
    var saving by remember { mutableStateOf(false) }

    val entry = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, AppEntryPoint::class.java)
    }
    val session: MedioSession = entry.medioSession()
    val prefs: AppPrefs = entry.prefs()
    val sync: SyncRepository = entry.syncRepository()

    fun capturedCookie(): String? {
        val cm = CookieManager.getInstance()
        val cookies = listOf(
            cm.getCookie("https://music.youtube.com"),
            cm.getCookie(".youtube.com"),
            cm.getCookie("https://www.youtube.com"),
            cm.getCookie("https://accounts.google.com"),
        ).filterNotNull().joinToString("; ")
        if (!cookies.contains("SAPISID")) return null
        return cookies
    }

    suspend fun finishLogin(cookie: String) {
        if (saving) return
        saving = true
        status = "Connected — syncing your library…"
        withContext(Dispatchers.IO) {
            runCatching { session.setCookieHeader(cookie) }
            session.backupCookie(cookie)
            prefs.put("auth_cookie", cookie)
            runCatching { sync.syncAfterLogin(pushLocalLikes = false, uploadLocalPlaylists = false) }
        }
        status = "Connected"
        onDone()
    }

    LaunchedEffect(Unit) {
        // Poll for the SAPISID-family cookies appearing after sign-in.
        var done = false
        while (!done) {
            delay(2000)
            val cookie = capturedCookie()
            if (cookie != null) {
                done = true
                finishLogin(cookie)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Sign in to YouTube Music") },
            navigationIcon = {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
            },
        )
        if (progress < 1f) {
            LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth())
        }
        Text(status, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress / 100f
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            progress = 1f
                            CookieManager.getInstance().flush()
                            capturedCookie()?.let { cookie ->
                                scope.launch { finishLogin(cookie) }
                            }
                        }
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                    }
                    loadUrl("https://music.youtube.com/")
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}
