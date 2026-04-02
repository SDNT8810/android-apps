package com.sdnt.balenotifier

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var textSessionStatus: TextView
    private lateinit var textMonitorStatus: TextView
    private lateinit var textLastEvent: TextView
    private lateinit var webView: WebView

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            toast(getString(R.string.toast_notifications_denied))
        }
        startMonitorService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        textSessionStatus = findViewById(R.id.textSessionStatus)
        textMonitorStatus = findViewById(R.id.textMonitorStatus)
        textLastEvent = findViewById(R.id.textLastEvent)
        webView = findViewById(R.id.webBale)

        configureWebView()

        findViewById<Button>(R.id.buttonOpenLogin).setOnClickListener {
            openBaleLogin()
        }
        findViewById<Button>(R.id.buttonReloadBale).setOnClickListener {
            webView.reload()
        }
        findViewById<Button>(R.id.buttonSaveSession).setOnClickListener {
            captureAccessTokenFromCookies(showToast = true)
        }
        findViewById<Button>(R.id.buttonStartMonitoring).setOnClickListener {
            requestNotificationPermissionAndStart()
        }
        findViewById<Button>(R.id.buttonStopMonitoring).setOnClickListener {
            stopMonitorService()
        }

        openBaleLogin()
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        captureAccessTokenFromCookies(showToast = false)
        refreshUi()
    }

    @Suppress("SetJavaScriptEnabled")
    private fun configureWebView() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            builtInZoomControls = false
            displayZoomControls = false
            loadsImagesAutomatically = true
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                captureAccessTokenFromCookies(showToast = false)
            }
        }
    }

    private fun openBaleLogin() {
        webView.loadUrl("https://web.bale.ai/")
    }

    private fun captureAccessTokenFromCookies(showToast: Boolean): String? {
        val cookieManager = CookieManager.getInstance()
        val rawCookies = listOf(
            "https://web.bale.ai/",
            "https://next-ws.bale.ai/",
            "https://bale.ai/"
        ).mapNotNull { cookieManager.getCookie(it) }
            .joinToString("; ")

        val token = BaleApi.extractAccessTokenFromCookieHeader(rawCookies)
        if (token.isNullOrBlank()) {
            if (showToast) toast(getString(R.string.toast_session_missing))
            refreshUi()
            return null
        }

        BaleSessionStore.saveAccessToken(this, token)
        if (showToast) toast(getString(R.string.toast_session_saved))
        refreshUi()
        return token
    }

    private fun requestNotificationPermissionAndStart() {
        val token = BaleSessionStore.getAccessToken(this) ?: captureAccessTokenFromCookies(showToast = false)
        if (token.isNullOrBlank()) {
            toast(getString(R.string.toast_login_first))
            openBaleLogin()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }

        startMonitorService()
    }

    private fun startMonitorService() {
        BaleSessionStore.setMonitoringEnabled(this, true)
        val intent = BaleMonitorService.buildStartIntent(this)
        ContextCompat.startForegroundService(this, intent)
        toast(getString(R.string.toast_monitor_started))
        refreshUi()
    }

    private fun stopMonitorService() {
        BaleSessionStore.setMonitoringEnabled(this, false)
        startService(BaleMonitorService.buildStopIntent(this))
        toast(getString(R.string.toast_monitor_stopped))
        refreshUi()
    }

    private fun refreshUi() {
        val tokenReady = !BaleSessionStore.getAccessToken(this).isNullOrBlank()
        textSessionStatus.text = if (tokenReady) {
            getString(R.string.session_ready)
        } else {
            getString(R.string.session_missing)
        }

        textMonitorStatus.text = if (BaleSessionStore.isMonitoringEnabled(this)) {
            getString(R.string.monitor_running)
        } else {
            getString(R.string.monitor_stopped)
        }

        val lastEvent = BaleSessionStore.getLastEvent(this)
        textLastEvent.text = if (lastEvent.isNullOrBlank()) {
            getString(R.string.no_events_yet)
        } else {
            getString(R.string.last_event_fmt, lastEvent)
        }
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }
}
