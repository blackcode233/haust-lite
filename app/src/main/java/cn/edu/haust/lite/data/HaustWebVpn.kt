package cn.edu.haust.lite.data

import android.net.Uri
import android.util.Log
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Automatic background WebVPN session manager for HAUST's Sangfor aTrust gateway (`vpn.haust.edu.cn`).
 *
 * Flow on app launch:
 * 1. Probes whether campus intranet (`jwyd.haust.edu.cn`) is directly reachable (on campus Wi-Fi).
 * 2. If off-campus (e.g. 5G cellular), silently performs CAS SSO to `vpn.haust.edu.cn` using the
 *    user's existing `idToken` (zero extra login prompt) and syncs all `.vpn.haust.edu.cn` cookies
 *    into Android's `CookieManager`.
 * 3. Fetches aTrust's published WebVPN resource mappings so intranet URLs are transparently
 *    rewritten to their WebVPN proxy URLs whenever opened in `WebViewActivity`.
 */
object HaustWebVpn {
    private const val VPN_HOST = "vpn.haust.edu.cn"
    private const val VPN_CAS_CALLBACK =
        "https://cas.haust.edu.cn/cas/login?service=https%3A%2F%2Fvpn.haust.edu.cn%3A443%2Fpassport%2Fv1%2Fauth%2Fcas%3FsfDomain%3Dxkp"

    // Public HAUST hosts that never need WebVPN proxying
    private val PUBLIC_HOSTS = setOf(
        "i.haust.edu.cn",
        "cas.haust.edu.cn",
        "authx-service.haust.edu.cn",
        "message-service.haust.edu.cn",
        "transaction.haust.edu.cn",
        "formflow.haust.edu.cn",
        "isuperapp.haust.edu.cn",
        "cwpay.haust.edu.cn",
        "vpn.haust.edu.cn"
    )

    @Volatile
    var isIntranetDirect: Boolean = false
        private set

    @Volatile
    var isWebVpnReady: Boolean = false
        private set

    @Volatile
    var statusLabel: String = ""
        private set

    // Captured cookies for vpn.haust.edu.cn -> synced to WebView CookieManager
    private val vpnCookies = ConcurrentHashMap<String, String>()

    // Discovered intranet host -> WebVPN proxy origin (e.g. "jwyd.haust.edu.cn" -> "https://jwyd-haust-edu-cn.vpn.haust.edu.cn")
    private val hostProxyMap = ConcurrentHashMap<String, String>()

    private class MemoryCookieJar : CookieJar {
        private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val host = url.host
            val list = store.getOrPut(host) { mutableListOf() }
            synchronized(list) {
                for (c in cookies) {
                    list.removeAll { it.name == c.name }
                    list.add(c)
                    if (host.endsWith(VPN_HOST) || c.domain.endsWith(VPN_HOST)) {
                        vpnCookies[c.name] = c.value
                    }
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val out = mutableListOf<Cookie>()
            store.forEach { (domain, cookies) ->
                if (url.host == domain || url.host.endsWith(".$domain")) {
                    synchronized(cookies) { out.addAll(cookies) }
                }
            }
            return out
        }
    }

    /**
     * Automatically detects network environment and silently authenticates to HAUST WebVPN if off-campus.
     */
    suspend fun autoConnect(idToken: String): String = withContext(Dispatchers.IO) {
        if (idToken.isBlank()) {
            statusLabel = ""
            return@withContext statusLabel
        }

        // 1) Quick 1.5s TCP probe to campus intranet host (jwyd.haust.edu.cn:80)
        isIntranetDirect = probeIntranet()
        if (isIntranetDirect) {
            statusLabel = "校园网直连"
            HaustApi.lastDiagnostics["webvpn_auto"] = "Intranet direct reachable (jwyd.haust.edu.cn:80 OK)"
            return@withContext statusLabel
        }

        // 2) Off-campus: silently authenticate to vpn.haust.edu.cn via CAS SSO with existing idToken
        statusLabel = "WebVPN 连接中…"
        val jar = MemoryCookieJar()
        val client = OkHttpClient.Builder()
            .cookieJar(jar)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        try {
            val ssoUrl = "$VPN_CAS_CALLBACK&idToken=$idToken"
            val req = Request.Builder()
                .url(ssoUrl)
                .get()
                .header("X-Id-Token", idToken)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
                .build()

            var finalUrl = ""
            var finalCode = 0
            client.newCall(req).execute().use { resp ->
                finalCode = resp.code
                finalUrl = resp.request.url.toString()
                resp.body?.string()
            }

            // 3) Query aTrust WebVPN resource list to learn exact proxy host mappings
            val resourceEndpoints = listOf(
                "https://$VPN_HOST/portal/service/v1/resource/list",
                "https://$VPN_HOST/portal/v1/resource/list",
                "https://$VPN_HOST/api/v1/resource/list"
            )
            var resDiag = ""
            for (ep in resourceEndpoints) {
                runCatching {
                    val rReq = Request.Builder()
                        .url(ep)
                        .get()
                        .header("Accept", "application/json")
                        .build()
                    client.newCall(rReq).execute().use { rResp ->
                        val body = rResp.body?.string().orEmpty()
                        if (rResp.isSuccessful && body.contains("http")) {
                            parseResourceMappings(body)
                            resDiag = "$ep -> HTTP ${rResp.code} (${hostProxyMap.size} hosts)"
                        } else if (resDiag.isBlank()) {
                            resDiag = "$ep -> HTTP ${rResp.code} | ${body.take(120)}"
                        }
                    }
                }
                if (hostProxyMap.isNotEmpty()) break
            }

            syncCookiesToWebView()
            isWebVpnReady = vpnCookies.isNotEmpty() && finalUrl.contains(VPN_HOST)
            statusLabel = if (isWebVpnReady) "WebVPN 已自动连接" else "外网模式 (WebVPN 待认证)"

            val diag = "SSO HTTP $finalCode -> $finalUrl | cookies=${vpnCookies.keys} | $resDiag"
            Log.d("HaustWebVpn", diag)
            HaustApi.lastDiagnostics["webvpn_auto"] = diag
        } catch (e: Exception) {
            isWebVpnReady = false
            statusLabel = "外网模式"
            val err = "WebVPN autoConnect error: ${e.message}"
            Log.e("HaustWebVpn", err)
            HaustApi.lastDiagnostics["webvpn_auto"] = err
        }
        statusLabel
    }

    private fun probeIntranet(): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("jwyd.haust.edu.cn", 80), 1500)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun parseResourceMappings(rawJson: String) {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
        val data = root.opt("data")
        val arr: JSONArray? = when (data) {
            is JSONArray -> data
            is JSONObject -> data.optJSONArray("list")
                ?: data.optJSONArray("items")
                ?: data.optJSONArray("resources")
                ?: data.optJSONArray("records")
            else -> null
        }
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val proxyUrl = o.optString("url")
                .ifBlank { o.optString("redirectUrl") }
                .ifBlank { o.optString("webUrl") }
            val origHost = o.optString("host")
                .ifBlank { o.optString("domain") }
                .ifBlank { o.optString("originHost") }
            if (proxyUrl.contains(VPN_HOST) && origHost.isNotBlank()) {
                val parsed = runCatching { Uri.parse(proxyUrl) }.getOrNull()
                if (parsed?.host != null) {
                    val portPart = if (parsed.port > 0 && parsed.port != 443) ":${parsed.port}" else ""
                    hostProxyMap[origHost.lowercase()] = "${parsed.scheme}://${parsed.host}$portPart"
                }
            }
        }
    }

    /**
     * Syncs captured WebVPN cookies to Android's CookieManager so WebView requests to
     * `*.vpn.haust.edu.cn` are seamlessly authenticated.
     */
    fun syncCookiesToWebView() {
        if (vpnCookies.isEmpty()) return
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            vpnCookies.forEach { (k, v) ->
                cm.setCookie("https://$VPN_HOST", "$k=$v; Domain=.$VPN_HOST; Path=/")
                cm.setCookie("https://.$VPN_HOST", "$k=$v; Path=/")
            }
            cm.flush()
        }
    }

    /**
     * Rewrites an intranet campus URL to its HAUST WebVPN proxy URL when off-campus.
     * Leaves public URLs untouched.
     */
    fun rewriteUrlIfNeeded(rawUrl: String): String {
        if (isIntranetDirect || rawUrl.isBlank()) return rawUrl
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return rawUrl
        val host = uri.host?.lowercase() ?: return rawUrl
        if (host in PUBLIC_HOSTS || host.endsWith(".$VPN_HOST") || host == VPN_HOST) {
            return rawUrl
        }
        val isCampusIntranet = host.endsWith(".haust.edu.cn") ||
            host.startsWith("10.") ||
            host.startsWith("172.") ||
            host.startsWith("192.168.")
        if (!isCampusIntranet) return rawUrl

        val scheme = uri.scheme?.lowercase() ?: "http"
        val pathAndQuery = buildString {
            append(uri.encodedPath.orEmpty().ifBlank { "/" })
            if (!uri.encodedQuery.isNullOrBlank()) append("?${uri.encodedQuery}")
            if (!uri.encodedFragment.isNullOrBlank()) append("#${uri.encodedFragment}")
        }

        // 1) Prefer exact discovered proxy origin from aTrust resource list
        hostProxyMap[host]?.let { proxyOrigin ->
            return "$proxyOrigin$pathAndQuery"
        }

        // 2) Standard Sangfor aTrust wildcard WebVPN rule
        val encodedHost = host.replace('.', '-')
        val suffix = if (scheme == "https") "-s" else ""
        val portSuffix = if (uri.port > 0 && uri.port != 80 && uri.port != 443) "-${uri.port}" else ""
        return "https://$encodedHost$suffix$portSuffix.$VPN_HOST$pathAndQuery"
    }

    fun getVpnCookies(): Map<String, String> = vpnCookies.toMap()
}
