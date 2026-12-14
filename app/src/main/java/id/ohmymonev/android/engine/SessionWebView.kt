package id.ohmymonev.android.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import androidx.core.content.ContextCompat
import android.webkit.WebView
import id.ohmymonev.core.siteprofile.DEFAULT_SITE_PROFILE
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import id.ohmymonev.android.data.SessionRepository
import org.json.JSONObject
import org.json.JSONTokener

internal class PageSession(val token: String?)

internal object SessionWebView {
    private val origin = DEFAULT_SITE_PROFILE.urls.baseUrl

    fun trusted(url: String?): Boolean {
        val uri = url?.let { Uri.parse(it) } ?: return false
        return uri.scheme == "https" && uri.host == Uri.parse(origin).host && uri.port in listOf(-1, 443)
    }

    internal fun isKemnakerHost(host: String?): Boolean {
        val normalized = host?.lowercase(Locale.ROOT) ?: return false
        return normalized == "kemnaker.go.id" || normalized.endsWith(".kemnaker.go.id")
    }

    internal fun upgradeKemnakerHttp(uri: Uri?): String? {
        if (uri == null || !uri.scheme.equals("http", ignoreCase = true) || !isKemnakerHost(uri.host)) return null
        val builder = uri.buildUpon().scheme("https")
        if (uri.port == 80) builder.encodedAuthority(uri.host)
        return builder.build().toString()
    }

    internal fun isSsoLogout(uri: Uri?): Boolean =
        uri?.scheme.equals("https", ignoreCase = true) &&
            uri?.host.equals("account.kemnaker.go.id", ignoreCase = true) &&
            uri?.port in listOf(-1, 443) &&
            uri?.path == "/auth/logout"

    internal fun isSsoHost(uri: Uri?): Boolean =
        uri?.scheme?.lowercase(Locale.ROOT) in setOf("http", "https") &&
            uri?.host.equals("account.kemnaker.go.id", ignoreCase = true) &&
            !isSsoLogout(uri)

    internal fun isSsoLoginForm(uri: Uri?): Boolean =
        isSsoHost(uri) && uri?.path == "/auth/login"

    internal fun isLoginCallback(uri: Uri?): Boolean {
        if (uri == null || !uri.scheme.equals("https", ignoreCase = true) || uri.port !in listOf(-1, 443)) return false
        val path = uri.path.orEmpty()
        return (trusted(uri.toString()) && (path == "/sso/callback" || path == "/authenticate/login/callback")) ||
            (uri.host.equals("monev-api.maganghub.kemnaker.go.id", ignoreCase = true) && path == "/api/v1/auth/login/callback")
    }

    internal fun isDashboardUrl(uri: Uri?): Boolean {
        if (uri == null || !trusted(uri.toString())) return false
        val path = uri.path.orEmpty()
        return path == "/dashboard" || path.startsWith("/dashboard/")
    }

    internal fun isRecoverableLoginError(uri: Uri?): Boolean =
        uri != null &&
            trusted(uri.toString()) &&
            uri.path == "/login-error" &&
            uri.getQueryParameter("reason") != "sso_rejected"

    internal fun isUnsupportedMainFrameScheme(uri: Uri?): Boolean {
        val scheme = uri?.scheme?.lowercase(Locale.ROOT) ?: return false
        return scheme !in setOf("http", "https", "about", "data")
    }

    internal fun shouldRecoverAfterLoginError(
        errorCode: Int,
        requestUri: Uri?,
        sawSsoLogin: Boolean,
        alreadyAttempted: Boolean,
    ): Boolean {
        if (alreadyAttempted || errorCode == WebViewClient.ERROR_HOST_LOOKUP) return false
        return sawSsoLogin || isLoginCallback(requestUri) || upgradeKemnakerHttp(requestUri) != null
    }

    internal fun shouldReloadCurrentPage(url: String?, hasPageError: Boolean): Boolean {
        if (hasPageError || url.isNullOrBlank() || !trusted(url)) return false
        val path = Uri.parse(url).path.orEmpty()
        return path != "/sso/callback" && path != "/authenticate/login/callback" && path != "/login-error"
    }

    fun locationClient(context: Context) = object : WebChromeClient() {
        override fun onGeolocationPermissionsShowPrompt(
            origin: String?,
            callback: GeolocationPermissions.Callback?,
        ) {
            val allowed = trusted(origin) &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            id.ohmymonev.android.data.ActionLog.record(context, "web.location.permission",
                "trusted=${trusted(origin)} allowed=$allowed")
            callback?.invoke(origin, allowed, false)
        }
    }

    /** Seed only the app-owned page at Monev's HTTPS origin before opening the real SPA. */
    fun load(view: WebView, token: String?, destination: String) {
        if (token == null || !trusted(destination)) { view.loadUrl(destination); return }
        view.loadDataWithBaseURL("$origin/", restoreHtml(token, destination), "text/html", "UTF-8", null)
    }

    internal fun restoreHtml(token: String, destination: String): String {
        require(trusted(destination))
        val value = JSONObject.quote(token).replace("<", "\\u003c")
        val target = JSONObject.quote(destination).replace("<", "\\u003c")
        return "<html><head><meta charset='UTF-8'><style>html,body{margin:0;background:transparent}</style></head><body><script>" +
            "sessionStorage.setItem('monev_access_token',$value);location.replace($target);" +
            "</script></body></html>"
    }

    suspend fun inspect(view: WebView): PageSession? {
        if (!trusted(view.url)) return null
        return withTimeoutOrNull(2_000) { suspendCancellableCoroutine { continuation ->
            view.evaluateJavascript("""
                (function(){return JSON.stringify({origin:location.origin,
                  token:sessionStorage.getItem('monev_access_token')});})()
            """.trimIndent()) { raw ->
                if (!continuation.isActive) return@evaluateJavascript
                val result = runCatching {
                    val json = JSONObject(JSONTokener(raw).nextValue().toString())
                    if (json.optString("origin") != origin || !trusted(view.url)) null
                    else PageSession(json.optString("token").takeUnless { it.isBlank() || it == "null" })
                }.getOrNull()
                continuation.resume(result)
            }
        } }
    }

    fun release(
        view: WebView,
        session: SessionRepository,
        expectedVersion: Long,
        afterLogin: Boolean = false,
        inspectToken: Boolean = true,
    ) {
        if (!inspectToken) {
            view.stopLoading()
            view.destroy()
            return
        }
        CoroutineScope(Dispatchers.Main).launch {
            try {
                inspect(view)?.token?.let {
                    val snapshot = session.state.value
                    val version = if (snapshot.hasToken || snapshot.signedOut) expectedVersion else snapshot.version
                    session.capture(it, version, afterLogin = afterLogin)
                }
            } finally {
                view.stopLoading()
                view.destroy()
            }
        }
    }
}
