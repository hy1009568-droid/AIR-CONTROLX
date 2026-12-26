package com.aircontrolx.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import android.webkit.JavascriptInterface

class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private var pendingWebPermission: PermissionRequest? = null
    private var pendingNativeStart = false
    private val cameraRequestCode = 410
    private lateinit var assetLoader: WebViewAssetLoader

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView = WebView(this)
        setContentView(webView)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.mediaPlaybackRequiresUserGesture = true
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = false
        webView.addJavascriptInterface(AirControlBridge(), "AndroidBridge")
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean =
                request.url.host != "appassets.androidplatform.net"
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    if (request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE) &&
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                    } else {
                        pendingWebPermission = request
                        ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.CAMERA), cameraRequestCode)
                    }
                }
            }
        }
        webView.loadUrl("https://appassets.androidplatform.net/assets/public/index.html")
    }

    inner class AirControlBridge {
        @JavascriptInterface fun isAccessibilityEnabled(): Boolean =
            GestureAccessibilityService.instance != null

        @JavascriptInterface fun requestAccessibilitySettings() {
            runOnUiThread {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(this@MainActivity, "Enable AIR CONTROL X gesture scrolling, then return to the app.", Toast.LENGTH_LONG).show()
            }
        }

        @JavascriptInterface fun startBackgroundGestureMode(): Boolean {
            runOnUiThread {
                if (GestureAccessibilityService.instance == null) {
                    Toast.makeText(this@MainActivity, "First enable AIR CONTROL X in Accessibility settings.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    pendingNativeStart = true
                    ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.CAMERA), cameraRequestCode)
                } else {
                    startGestureService()
                }
            }
            return true
        }

        @JavascriptInterface fun stopBackgroundGestureMode() {
            runOnUiThread { stopService(Intent(this@MainActivity, BackgroundGestureService::class.java)) }
        }

        @JavascriptInterface fun scroll(direction: String): Boolean =
            GestureAccessibilityService.instance?.scroll(direction) ?: false

        @JavascriptInterface fun isCursorEnabled(): Boolean =
            getSharedPreferences("air_control_x_settings", MODE_PRIVATE)
                .getBoolean("cursor_enabled", true)

        @JavascriptInterface fun setCursorEnabled(enabled: Boolean): Boolean {
            getSharedPreferences("air_control_x_settings", MODE_PRIVATE)
                .edit().putBoolean("cursor_enabled", enabled).apply()
            if (!enabled) runOnUiThread { GestureAccessibilityService.instance?.showCursor(false) }
            return true
        }
    }

    private fun startGestureService() {
        ContextCompat.startForegroundService(this, Intent(this, BackgroundGestureService::class.java))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == cameraRequestCode) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            val request = pendingWebPermission
            pendingWebPermission = null
            if (granted) {
                request?.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                if (pendingNativeStart) startGestureService()
            } else {
                request?.deny()
                Toast.makeText(this, "Camera permission is required for hand tracking.", Toast.LENGTH_LONG).show()
            }
            pendingNativeStart = false
        }
    }

    override fun onDestroy() {
        pendingWebPermission?.deny()
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }
}