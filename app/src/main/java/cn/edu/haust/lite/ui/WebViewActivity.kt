package cn.edu.haust.lite.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.edu.haust.lite.data.HaustApi
import cn.edu.haust.lite.data.HaustWebVpn
import cn.edu.haust.lite.data.SessionStore
import cn.edu.haust.lite.ui.theme.HaustLiteTheme

/**
 * Lightweight native WebView host for:
 * 1) Opening any HAUST campus H5 service with automatic CAS SSO (`idToken` + `X-Id-Token`).
 * 2) Official CAS WebView login mode that captures `idToken` after user signs in.
 */
class WebViewActivity : ComponentActivity() {

    private var webViewRef: WebView? = null
    private var pageTitle by mutableStateOf("校园服务")
    private var loadProgress by mutableIntStateOf(0)
    private var loadErrorMsg by mutableStateOf<String?>(null)

    @OptIn(ExperimentalMaterial3Api::class)
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val session = SessionStore(this)
        val rawUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        val initialTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "校园服务" }
        val captureToken = intent.getBooleanExtra(EXTRA_CAPTURE_TOKEN, false)
        val useCasSso = intent.getBooleanExtra(EXTRA_USE_CAS_SSO, true)
        val tokenAccept = intent.getStringExtra(EXTRA_TOKEN_ACCEPT).orEmpty()
        pageTitle = initialTitle

        val prepared = if (captureToken || !useCasSso) {
            HaustApi.PreparedServiceRequest(
                url = rawUrl.ifBlank { HaustApi.SUPERAPP_H5 },
                headers = emptyMap(),
                cookies = emptyMap()
            )
        } else {
            val baseReq = HaustApi.prepareServiceRequest(rawUrl, session.idToken, tokenAccept)
            val routedUrl = HaustWebVpn.rewriteUrlIfNeeded(baseReq.url)
            baseReq.copy(
                url = routedUrl,
                cookies = baseReq.cookies + HaustWebVpn.getVpnCookies()
            )
        }
        val targetUrl = prepared.url
        Log.d("HaustWebView", "Opening title=$initialTitle rawUrl=$rawUrl tokenAccept=$tokenAccept -> targetUrl=$targetUrl headers=${prepared.headers.keys} cookies=${prepared.cookies.keys}")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val wv = webViewRef
                if (wv != null && wv.canGoBack()) {
                    wv.goBack()
                } else {
                    finish()
                }
            }
        })

        setContent {
            HaustLiteTheme(darkTheme = session.darkTheme) {
                Scaffold(
                    topBar = {
                        Column {
                            TopAppBar(
                                title = {
                                    Text(
                                        text = pageTitle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                navigationIcon = {
                                    IconButton(onClick = { finish() }) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                                    }
                                },
                                actions = {
                                    IconButton(onClick = { webViewRef?.reload() }) {
                                        Icon(Icons.Default.Refresh, contentDescription = "刷新")
                                    }
                                    IconButton(onClick = {
                                        val current = webViewRef?.url ?: targetUrl
                                        runCatching {
                                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(current)))
                                        }
                                    }) {
                                        Icon(Icons.Default.OpenInBrowser, contentDescription = "浏览器打开")
                                    }
                                }
                            )
                            if (loadProgress in 1..99) {
                                LinearProgressIndicator(
                                    progress = { loadProgress / 100f },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            loadErrorMsg?.let { err ->
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = err,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    AndroidView(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        factory = { ctx ->
                            WebView.setWebContentsDebuggingEnabled(true)
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                webViewRef = this
                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)
                                // Inject required SSO & WebVPN cookies before loading
                                HaustWebVpn.syncCookiesToWebView()
                                prepared.cookies.forEach { (k, v) ->
                                    cm.setCookie(targetUrl, "$k=$v; Path=/")
                                    cm.setCookie("https://i.haust.edu.cn", "$k=$v; Path=/")
                                    cm.setCookie("https://cas.haust.edu.cn", "$k=$v; Path=/")
                                    cm.setCookie("https://vpn.haust.edu.cn", "$k=$v; Domain=.vpn.haust.edu.cn; Path=/")
                                }
                                cm.flush()
                                settings.apply {
                                    javaScriptEnabled = true
                                    javaScriptCanOpenWindowsAutomatically = true
                                    domStorageEnabled = true
                                    databaseEnabled = true
                                    allowFileAccess = true
                                    allowContentAccess = true
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                    userAgentString = "${userAgentString} uni-app SuperApp"
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                    }

                                    override fun onReceivedTitle(view: WebView?, title: String?) {
                                        if (!title.isNullOrBlank()) pageTitle = title
                                    }

                                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                        Log.d("HaustWebView", "CONSOLE[${consoleMessage?.messageLevel()}]: ${consoleMessage?.message()}")
                                        return super.onConsoleMessage(consoleMessage)
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val u = request?.url?.toString().orEmpty()
                                        if (captureToken) {
                                            tryCaptureTokenFromUrl(u, session)
                                        }
                                        if (u.startsWith("http://") || u.startsWith("https://")) {
                                            return false
                                        }
                                        runCatching {
                                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                                        }
                                        return true
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        loadErrorMsg = null
                                        Log.d("HaustWebView", "onPageStarted: $url")
                                        if (captureToken && !url.isNullOrBlank()) {
                                            tryCaptureTokenFromUrl(url, session)
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        Log.e("HaustWebView", "onReceivedError main=${request?.isForMainFrame} code=${error?.errorCode} desc=${error?.description} url=${request?.url}")
                                        if (request?.isForMainFrame == true) {
                                            val desc = error?.description?.toString().orEmpty()
                                            loadErrorMsg = "页面加载失败 ($desc)。若为校内服务，请确认已连接校园网或 VPN，或点右上角在系统浏览器打开。\n地址: ${request.url}"
                                        }
                                    }

                                    override fun onReceivedHttpError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        errorResponse: WebResourceResponse?
                                    ) {
                                        Log.e("HaustWebView", "onReceivedHttpError main=${request?.isForMainFrame} status=${errorResponse?.statusCode} url=${request?.url}")
                                        if (request?.isForMainFrame == true) {
                                            loadErrorMsg = "HTTP ${errorResponse?.statusCode} (${errorResponse?.reasonPhrase})\n地址: ${request.url}"
                                        }
                                    }

                                    override fun onReceivedSslError(
                                        view: WebView?,
                                        handler: SslErrorHandler?,
                                        error: SslError?
                                    ) {
                                        Log.e("HaustWebView", "onReceivedSslError primaryError=${error?.primaryError} url=${error?.url}")
                                        loadErrorMsg = "HTTPS 证书校验异常 (code=${error?.primaryError})：${error?.url}"
                                        handler?.cancel()
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        Log.d("HaustWebView", "onPageFinished: $url")
                                        Handler(Looper.getMainLooper()).postDelayed({
                                            view?.evaluateJavascript(
                                                "(function(){return 'H=' + document.documentElement.scrollHeight + ' | ' + (document.title||'') + ' | ' + (document.body ? document.body.innerText.replace(/\\s+/g,' ').slice(0,220) : '');})()"
                                            ) { snippet ->
                                                Log.d("HaustWebView", "DOM_2S: $snippet")
                                            }
                                        }, 2000)
                                        if (captureToken && view != null) {
                                            // Also inspect localStorage / cookies for idToken after CAS redirect
                                            view.evaluateJavascript(
                                                "(function(){return localStorage.getItem('idToken') || '';})()"
                                            ) { raw ->
                                                val cleaned = raw?.trim()?.trim('"').orEmpty()
                                                if (cleaned.length > 20 && cleaned != "null") {
                                                    completeTokenCapture(cleaned, session)
                                                }
                                            }
                                        }
                                    }
                                }

                                val headers = prepared.headers.ifEmpty {
                                    if (session.idToken.isNotBlank()) mapOf("X-Id-Token" to session.idToken) else emptyMap()
                                }
                                loadUrl(targetUrl, headers)
                            }
                        }
                    )
                }
            }
        }
    }

    private fun tryCaptureTokenFromUrl(url: String, session: SessionStore) {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val token = uri.getQueryParameter("idToken").orEmpty()
        if (token.length > 20) {
            completeTokenCapture(token, session)
        }
    }

    private fun completeTokenCapture(token: String, session: SessionStore) {
        session.idToken = token
        session.isDemoMode = false
        setResult(RESULT_OK, Intent().putExtra(RESULT_ID_TOKEN, token))
        finish()
    }

    companion object {
        const val EXTRA_URL = "extra_url"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_CAPTURE_TOKEN = "extra_capture_token"
        const val EXTRA_USE_CAS_SSO = "extra_use_cas_sso"
        const val EXTRA_TOKEN_ACCEPT = "extra_token_accept"
        const val RESULT_ID_TOKEN = "result_id_token"

        fun openService(
            context: Context,
            title: String,
            url: String,
            useCasSso: Boolean = true,
            tokenAccept: String = ""
        ) {
            val intent = Intent(context, WebViewActivity::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_USE_CAS_SSO, useCasSso)
                putExtra(EXTRA_TOKEN_ACCEPT, tokenAccept)
                putExtra(EXTRA_CAPTURE_TOKEN, false)
            }
            context.startActivity(intent)
        }

        fun createCasLoginIntent(context: Context): Intent {
            val loginUrl = "${HaustApi.CAS_URL}login?service=${Uri.encode(HaustApi.SUPERAPP_H5)}"
            return Intent(context, WebViewActivity::class.java).apply {
                putExtra(EXTRA_TITLE, "河南科技大学统一身份认证")
                putExtra(EXTRA_URL, loginUrl)
                putExtra(EXTRA_USE_CAS_SSO, false)
                putExtra(EXTRA_CAPTURE_TOKEN, true)
            }
        }
    }
}
