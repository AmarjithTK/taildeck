package dev.taildeck.taildeck

import android.app.Activity
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Environment
import android.os.Message
import android.provider.MediaStore
import android.view.KeyEvent
import android.webkit.ClientCertRequest
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugins.webviewflutter.WebViewFlutterAndroidExternalApi
import java.io.File
/**
 * The only native code in the app.
 *
 *  - `isVpnActive`: is a VPN transport up right now? Combined with the
 *    reachability probes this distinguishes "your services are down" from
 *    "you forgot to turn Tailscale on", which is by far the most likely
 *    failure. TailDeck never starts or configures the tunnel itself.
 *
 *  - `openExternal`: hand a non-tailnet URL to the system browser, so private
 *    services stay in the app and the public web stays in Brave.
 *
 *  - `guardRenderProcess`: keeps the app alive when a WebView renderer is
 *    killed. See the note on [RenderGuardClient].
 */
class MainActivity : FlutterActivity() {
    private companion object {
        const val CHANNEL = "dev.taildeck.app/platform"
        const val FILE_PICKER_REQUEST_CODE = 1001
    }

    private var channel: MethodChannel? = null
    private var engine: FlutterEngine? = null
    private var pendingFilePickerResult: MethodChannel.Result? = null
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        engine = flutterEngine

        val methodChannel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL)
        channel = methodChannel
        methodChannel.setMethodCallHandler { call, result ->
            when (call.method) {
                "isVpnActive" -> result.success(isVpnActive())
                "openExternal" -> {
                    val url = call.argument<String>("url")
                    if (url.isNullOrEmpty()) {
                        result.success(false)
                    } else {
                        result.success(openExternal(url))
                    }
                }
                "guardRenderProcess" -> {
                    val identifier = call.argument<Number>("identifier")?.toLong()
                    result.success(identifier != null && guardRenderProcess(identifier))
                }
                "showFilePicker" -> {
                    val acceptTypes = call.argument<List<String>>("acceptTypes")
                    val allowMultiple = call.argument<Boolean>("allowMultiple") ?: false
                    showFilePicker(acceptTypes, allowMultiple, result)
                }
                "downloadFile" -> {
                    val url = call.argument<String>("url")
                    val userAgent = call.argument<String>("userAgent")
                    val contentDisposition = call.argument<String>("contentDisposition")
                    val mimeType = call.argument<String>("mimeType")
                    val cookies = call.argument<String>("cookies")
                    if (url.isNullOrEmpty()) {
                        result.success(false)
                    } else {
                        result.success(downloadFile(url, userAgent, contentDisposition, mimeType, cookies))
                    }
                }
                "saveDownloadedBytes" -> {
                    val filename = call.argument<String>("filename") ?: "download_${System.currentTimeMillis()}"
                    val mimeType = call.argument<String>("mimeType") ?: "application/octet-stream"
                    val bytes = call.argument<ByteArray>("bytes")
                    if (bytes == null || bytes.isEmpty()) {
                        result.success(false)
                    } else {
                        result.success(saveDownloadedBytes(filename, mimeType, bytes))
                    }
                }
                else -> result.notImplemented()
            }
        }
    }

    /**
     * Scans every network rather than only the active one: Tailscale's VPN is
     * not always the default route, so `activeNetwork` alone would report false
     * negatives.
     */
    private fun isVpnActive(): Boolean {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        for (network in manager.allNetworks) {
            val capabilities = manager.getNetworkCapabilities(network) ?: continue
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true
        }
        return false
    }

    private fun openExternal(url: String): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            true
        } catch (error: Exception) {
            // No browser installed, or the scheme has no handler.
            false
        }
    }

    private fun showFilePicker(
        acceptTypes: List<String>?,
        allowMultiple: Boolean,
        result: MethodChannel.Result
    ) {
        pendingFilePickerResult?.success(emptyList<String>())
        pendingFilePickerResult = result

        try {
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                val validTypes = acceptTypes?.filter { it.isNotBlank() && it != "*/*" } ?: emptyList()
                if (validTypes.isNotEmpty()) {
                    if (validTypes.size == 1) {
                        type = validTypes[0]
                    } else {
                        type = "*/*"
                        putExtra(Intent.EXTRA_MIME_TYPES, validTypes.toTypedArray())
                    }
                } else {
                    type = "*/*"
                }
                if (allowMultiple) {
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            }
            startActivityForResult(Intent.createChooser(intent, "Select File"), FILE_PICKER_REQUEST_CODE)
        } catch (e: Exception) {
            pendingFilePickerResult = null
            result.success(emptyList<String>())
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_PICKER_REQUEST_CODE) {
            val result = pendingFilePickerResult ?: return
            pendingFilePickerResult = null
            if (resultCode == Activity.RESULT_OK && data != null) {
                val uris = mutableListOf<String>()
                val clipData = data.clipData
                if (clipData != null) {
                    for (i in 0 until clipData.itemCount) {
                        clipData.getItemAt(i)?.uri?.let { uris.add(it.toString()) }
                    }
                } else {
                    data.data?.let { uris.add(it.toString()) }
                }
                result.success(uris)
            } else {
                result.success(emptyList<String>())
            }
        }
    }

    private fun downloadFile(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        cookies: String?
    ): Boolean {
        return try {
            val uri = Uri.parse(url)
            val filename = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(uri).apply {
                if (!mimeType.isNullOrEmpty()) setMimeType(mimeType)
                if (!cookies.isNullOrEmpty()) addRequestHeader("Cookie", cookies)
                if (!userAgent.isNullOrEmpty()) addRequestHeader("User-Agent", userAgent)
                setDescription("Downloading $filename")
                setTitle(filename)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
            }
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            manager?.enqueue(request)
            runOnUiThread {
                Toast.makeText(applicationContext, "Downloading $filename...", Toast.LENGTH_SHORT).show()
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun saveDownloadedBytes(filename: String, mimeType: String, bytes: ByteArray): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val resolver = contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { os ->
                        os.write(bytes)
                    }
                    runOnUiThread {
                        Toast.makeText(applicationContext, "Saved to Downloads: $filename", Toast.LENGTH_SHORT).show()
                    }
                    true
                } else {
                    false
                }
            } else {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val file = File(downloadsDir, filename)
                file.outputStream().use { os ->
                    os.write(bytes)
                }
                runOnUiThread {
                    Toast.makeText(applicationContext, "Saved to Downloads: $filename", Toast.LENGTH_SHORT).show()
                }
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Installs a [RenderGuardClient] around the WebView's existing client.
     *
     * `webview_flutter` does not implement `onRenderProcessGone`, and Android's
     * default is to **kill the whole application** when a renderer dies. That
     * happens under ordinary memory pressure — a heavy dashboard or chat SPA on
     * a busy phone is enough — so without this the launcher can vanish while the
     * user is looking at it.
     */
    private fun guardRenderProcess(identifier: Long): Boolean {
        val flutterEngine = engine ?: return false
        @Suppress("DEPRECATION")
        val webView = WebViewFlutterAndroidExternalApi.getWebView(flutterEngine, identifier)
            ?: return false
        // Set native download listener for automatic file downloads
        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            val cookie = CookieManager.getInstance().getCookie(url)
            downloadFile(url, userAgent, contentDisposition, mimetype, cookie)
        }

        // Re-registering would stack wrappers.
        if (webView.webViewClient is RenderGuardClient) return true
        webView.webViewClient = RenderGuardClient(webView.webViewClient, identifier)
        return true
    }

    /**
     * Forwards every callback the `webview_flutter` client implements, and
     * claims ownership of renderer death so Android does not tear down the app.
     *
     * **Maintenance note.** The forwarded list mirrors
     * `WebViewClientProxyApi.WebViewClientImpl` in `webview_flutter_android`
     * 4.14.1. A method that plugin starts overriding later, and that is not
     * forwarded here, would silently stop reaching Dart. The plugin's client is
     * reachable only through `WebView.getWebViewClient()`, which is why this is
     * a hand-written delegate rather than a subclass.
     */
    private inner class RenderGuardClient(
        private val delegate: WebViewClient,
        private val identifier: Long,
    ) : WebViewClient() {

        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            // Tell Dart which session died so it can drop the dead WebView and
            // say so, rather than leaving a frozen page on screen.
            channel?.invokeMethod("renderProcessGone", identifier)
            return true
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            delegate.onPageStarted(view, url, favicon)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            delegate.onPageFinished(view, url)
        }

        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
        ): Boolean = delegate.shouldOverrideUrlLoading(view, request)

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?,
        ) {
            delegate.onReceivedError(view, request, error)
        }

        override fun onReceivedHttpError(
            view: WebView?,
            request: WebResourceRequest?,
            errorResponse: WebResourceResponse?,
        ) {
            delegate.onReceivedHttpError(view, request, errorResponse)
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            delegate.doUpdateVisitedHistory(view, url, isReload)
        }

        override fun onReceivedHttpAuthRequest(
            view: WebView?,
            handler: HttpAuthHandler?,
            host: String?,
            realm: String?,
        ) {
            delegate.onReceivedHttpAuthRequest(view, handler, host, realm)
        }

        override fun onFormResubmission(view: WebView?, dontResend: Message?, resend: Message?) {
            delegate.onFormResubmission(view, dontResend, resend)
        }

        override fun onLoadResource(view: WebView?, url: String?) {
            delegate.onLoadResource(view, url)
        }

        override fun onPageCommitVisible(view: WebView?, url: String?) {
            delegate.onPageCommitVisible(view, url)
        }

        override fun onReceivedClientCertRequest(view: WebView?, request: ClientCertRequest?) {
            delegate.onReceivedClientCertRequest(view, request)
        }

        override fun onReceivedLoginRequest(
            view: WebView?,
            realm: String?,
            account: String?,
            args: String?,
        ) {
            delegate.onReceivedLoginRequest(view, realm, account, args)
        }

        override fun onReceivedSslError(
            view: WebView?,
            handler: SslErrorHandler?,
            error: SslError?,
        ) {
            delegate.onReceivedSslError(view, handler, error)
        }

        override fun onScaleChanged(view: WebView?, oldScale: Float, newScale: Float) {
            delegate.onScaleChanged(view, oldScale, newScale)
        }

        @Suppress("DEPRECATION")
        override fun onUnhandledKeyEvent(view: WebView?, event: KeyEvent?) {
            delegate.onUnhandledKeyEvent(view, event)
        }
    }
}
