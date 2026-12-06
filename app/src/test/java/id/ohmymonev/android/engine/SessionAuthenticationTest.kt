package id.ohmymonev.android.engine

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.webkit.WebViewClient
import androidx.test.core.app.ApplicationProvider
import id.ohmymonev.android.data.AppStore
import id.ohmymonev.android.data.SessionRecord
import id.ohmymonev.android.data.SessionRepository
import id.ohmymonev.android.data.SessionTokenStore
import id.ohmymonev.core.enginecore.SessionState
import java.io.File
import java.net.SocketTimeoutException
import java.util.UUID
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SessionAuthenticationTest {
    private val base = ApplicationProvider.getApplicationContext<Context>()
    private val directory = File(base.cacheDir, UUID.randomUUID().toString()).apply { mkdirs() }
    private val context = object : ContextWrapper(base) {
        override fun getFilesDir(): File = directory
        override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("$name-${directory.name}", mode)
    }
    private val key = SecretKeySpec(ByteArray(16) { (it + 1).toByte() }, "AES")
    private val vault = SessionTokenStore(context) { key }

    private suspend fun active(): SessionRepository = SessionRepository(context, vault).also {
        it.credentials()
        assertTrue(it.capture("synthetic-token-a", it.state.value.version))
        it.confirm(requireNotNull(it.credentials()))
    }

    @Test fun oldSessionMetadataCanBeReadAndClearedWithoutResurrectingIt() {
        File(directory, "session.json").writeText("""{"active":true,"checkedAtISO":"2020-01-01T00:00:00Z"}""")
        val store = AppStore(context)
        assertEquals(true, store.sessionStatus()?.active)
        store.clearSessionStatus()
        assertNull(AppStore(context).sessionStatus())
        store.saveSessionStatus(SessionRecord(false, "2026-11-07T00:00:00Z"))
        assertEquals(false, AppStore(context).sessionStatus()?.active)
    }

    @Test fun encryptedLoginSurvivesRepositoryRecreationWithoutNinetyMinuteExpiry() = runBlocking {
        vault.save("synthetic-token-a")
        AppStore(context).saveSessionStatus(SessionRecord(true, "2020-01-01T00:00:00Z"))
        val restarted = SessionRepository(context, SessionTokenStore(context) { key })
        assertEquals("synthetic-token-a", restarted.credentials()?.token)
        assertTrue(restarted.state.value.usable)
        assertFalse(context.getSharedPreferences("monev_session", Context.MODE_PRIVATE).getString("credential", "")!!.contains("synthetic-token-a"))
    }

    @Test fun timeoutPreservesConfirmedLoginAndSavedCredential() = runBlocking {
        val repository = active()
        val api = MonevApiClient(context, repository) { _, _, _ -> throw SocketTimeoutException() }
        assertNull(api.objectData("/users/me"))
        assertTrue(repository.state.value.usable)
        assertEquals(true, AppStore(context).sessionStatus()?.active)
        assertEquals("synthetic-token-a", vault.read())
        assertEquals(SessionState.UNKNOWN, api.failureState)
    }

    @Test fun serverErrorAndMalformedJsonDoNotLogTheUserOut() = runBlocking {
        val repository = active()
        val server = MonevApiClient(context, repository) { _, _, _ -> ApiResponse(503, "unavailable") }
        assertNull(server.objectData("/users/me"))
        val html = MonevApiClient(context, repository) { _, _, _ -> ApiResponse(200, "<html>loading</html>") }
        assertNull(html.objectData("/users/me"))
        assertTrue(repository.state.value.usable)
        assertEquals(true, AppStore(context).sessionStatus()?.active)
    }

    @Test fun unauthorizedAndRejectedRefreshRequireLogin() = runBlocking {
        val repository = active()
        val calls = mutableListOf<Pair<String, String?>>()
        val api = MonevApiClient(context, repository) { _, path, token ->
            calls += path to token
            ApiResponse(401, "{}")
        }
        assertNull(api.objectData("/users/me"))
        assertEquals(listOf("/users/me" to "synthetic-token-a", "/auth/refresh" to null), calls)
        assertEquals(SessionState.EXPIRED, api.failureState)
        assertEquals(false, repository.state.value.record?.active)
        assertNull(vault.read())
        assertFalse(repository.capture("synthetic-token-a", repository.state.value.version))
    }

    @Test fun unavailableRefreshKeepsThePreviousLogin() = runBlocking {
        val repository = active()
        val api = MonevApiClient(context, repository) { _, path, _ -> ApiResponse(if (path == "/users/me") 401 else 503, "{}") }
        assertNull(api.objectData("/users/me"))
        assertEquals(SessionState.UNKNOWN, api.failureState)
        assertTrue(repository.state.value.usable)
    }

    @Test fun refreshedCredentialIsUsedForTheRetriedApiRequest() = runBlocking {
        val repository = active()
        val api = MonevApiClient(context, repository) { _, path, token ->
            when {
                path == "/auth/refresh" -> ApiResponse(200, """{"access_token":"synthetic-token-b"}""")
                token == "synthetic-token-a" -> ApiResponse(401, "{}")
                else -> ApiResponse(200, """{"data":{"id":"00000000-0000-0000-0000-000000000001"}}""")
            }
        }
        assertNotNull(api.objectData("/users/me"))
        api.confirmActive()
        assertEquals("synthetic-token-b", vault.read())
        assertTrue(repository.state.value.usable)
    }

    @Test fun aLateFailureCannotOverwriteANewerLogin() = runBlocking {
        val repository = active()
        val old = requireNotNull(repository.credentials())
        assertTrue(repository.capture("synthetic-token-b", old.version))
        repository.confirm(requireNotNull(repository.credentials()))
        assertFalse(repository.reject(old.version))
        repository.uncertain(old, "old timeout")
        assertFalse(repository.capture("synthetic-token-a", old.version))
        assertTrue(repository.state.value.usable)
        assertNull(repository.state.value.issue)
        assertEquals("synthetic-token-b", vault.read())
    }

    @Test fun anOldApiResponseCannotRefreshOrRejectANewerLogin() = runBlocking {
        val repository = active()
        var requests = 0
        val api = MonevApiClient(context, repository) { _, _, _ ->
            requests++
            assertEquals(1, requests)
            val old = requireNotNull(repository.credentials())
            repository.capture("synthetic-token-b", old.version)
            repository.confirm(requireNotNull(repository.credentials()))
            ApiResponse(401, "{}")
        }
        assertNull(api.objectData("/users/me"))
        assertEquals(1, requests)
        assertTrue(repository.state.value.usable)
        assertEquals("synthetic-token-b", vault.read())
    }

    @Test fun missingCredentialDoesNotTurnAnOldConfirmationIntoLogout() = runBlocking {
        AppStore(context).saveSessionStatus(SessionRecord(true, "2020-01-01T00:00:00Z"))
        val repository = SessionRepository(context, vault)
        val api = MonevApiClient(context, repository) { method, path, token ->
            assertEquals("POST", method)
            assertEquals("/auth/refresh", path)
            assertNull(token)
            ApiResponse(403, "{}")
        }
        assertNull(api.objectData("/users/me"))
        assertEquals(true, repository.state.value.record?.active)
        assertFalse(repository.state.value.usable)
        assertEquals(true, AppStore(context).sessionStatus()?.active)
    }

    @Test fun aMissingTokenCanBeRecoveredAndVerifiedFromTheRefreshCookie() = runBlocking {
        val repository = SessionRepository(context, vault)
        val calls = mutableListOf<Triple<String, String, String?>>()
        val api = MonevApiClient(context, repository) { method, path, token ->
            calls += Triple(method, path, token)
            if (path == "/auth/refresh") ApiResponse(200, """{"data":{"access_token":"renewed"}}""")
            else ApiResponse(200, """{"data":{"id":"participant"}}""")
        }
        assertEquals("participant", api.objectData("/users/me")?.optString("id"))
        assertFalse(repository.state.value.usable)
        api.confirmActive()
        assertTrue(repository.state.value.usable)
        assertEquals(listOf(Triple("POST", "/auth/refresh", null), Triple("GET", "/users/me", "renewed")), calls)
    }

    @Test fun repeatedDenialsWithoutACredentialDoNotChangeTheGeneration() = runBlocking {
        val repository = SessionRepository(context, vault)
        fun client() = MonevApiClient(context, repository) { _, _, _ -> ApiResponse(401, "{}") }
        assertNull(client().objectData("/users/me"))
        val version = repository.state.value.version
        val next = client()
        assertNull(next.objectData("/users/me"))
        assertEquals(SessionState.EXPIRED, next.failureState)
        assertEquals(version, repository.state.value.version)
    }

    @Test fun losingOneCallerDoesNotRestartARefreshForAnotherRead() = runBlocking {
        withTimeout(5_000) {
            val repository = active()
            val refreshing = CompletableDeferred<Unit>()
            val finishRefresh = CompletableDeferred<Unit>()
            val secondRead = CompletableDeferred<Unit>()
            val refreshCount = java.util.concurrent.atomic.AtomicInteger()
            fun client(second: Boolean) = MonevApiClient(context, repository) { _, path, token ->
                when {
                    path == "/auth/refresh" -> {
                        refreshCount.incrementAndGet()
                        refreshing.complete(Unit)
                        finishRefresh.await()
                        ApiResponse(200, """{"access_token":"renewed"}""")
                    }
                    token == "synthetic-token-a" -> {
                        if (second) secondRead.complete(Unit)
                        ApiResponse(401, "{}")
                    }
                    else -> ApiResponse(200, """{"data":{"id":"participant"}}""")
                }
            }
            val first = async { client(false).objectData("/users/me") }
            refreshing.await()
            val second = async { client(true).objectData("/users/me") }
            secondRead.await()
            first.cancelAndJoin()
            finishRefresh.complete(Unit)
            assertEquals("participant", second.await()?.optString("id"))
            assertEquals(1, refreshCount.get())
        }
    }

    @Test fun signedOutSessionBlocksCookieRecoveryUntilANewInteractiveLogin() = runBlocking {
        active().signOut()
        val restarted = SessionRepository(context, vault)
        val api = MonevApiClient(context, restarted) { _, _, _ -> error("Signed-out session made a request") }
        assertNull(api.objectData("/users/me"))
        assertEquals(SessionState.EXPIRED, api.failureState)
        assertTrue(restarted.state.value.signedOut)
        assertFalse(restarted.capture("page-token", restarted.state.value.version))
        assertTrue(restarted.capture("new-login", restarted.state.value.version, afterLogin = true))
        assertFalse(restarted.state.value.signedOut)
        assertFalse(vault.signedOut())
    }

    @Test fun locationRequiresPrecisePermissionAndTrustedMonevOrigin() {
        val app = base as Application
        val permissions = org.robolectric.Shadows.shadowOf(app)
        val client = SessionWebView.locationClient(context)
        val origin = id.ohmymonev.core.siteprofile.DEFAULT_SITE_PROFILE.urls.baseUrl
        fun allowed(requestOrigin: String): Boolean {
            var granted = false
            client.onGeolocationPermissionsShowPrompt(requestOrigin) { _, allow, retain ->
                assertFalse(retain)
                granted = allow
            }
            return granted
        }
        permissions.denyPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        permissions.grantPermissions(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        assertFalse(allowed(origin))
        permissions.grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        assertTrue(allowed(origin))
        assertFalse(allowed(origin.replace("https:", "http:")))
        assertFalse(allowed("https://example.test"))
        assertFalse(allowed("$origin:444"))
    }

    @Test fun awaitLoadedAndReadReadyWaitForAsyncVaultLoad() = runBlocking {
        vault.save("synthetic-token-a")
        AppStore(context).saveSessionStatus(SessionRecord(true, "2026-11-07T10:00:00+07:00"))
        org.robolectric.Shadows.shadowOf(base as Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val delayedKeyReady = CompletableDeferred<Unit>()
        val slowVault = SessionTokenStore(context) {
            runBlocking { delayedKeyReady.await() }
            key
        }
        val repo = SessionRepository(context, slowVault)
        assertTrue(repo.state.value.initializing)
        assertFalse(repo.state.value.usable)
        val waiter = async {
            repo.awaitLoaded()
            repo.state.value.usable
        }
        kotlinx.coroutines.delay(50)
        assertFalse(waiter.isCompleted)
        delayedKeyReady.complete(Unit)
        assertTrue(waiter.await())
    }

    @Test fun interactiveLoginCanReCapturePreviouslyRejectedToken() = runBlocking {
        val repository = active()
        val version = repository.state.value.version
        assertTrue(repository.reject(version))
        assertFalse(repository.capture("synthetic-token-a", repository.state.value.version))
        assertTrue(repository.capture("synthetic-token-a", repository.state.value.version, afterLogin = true))
        assertTrue(repository.state.value.hasToken)
    }

    @Test fun corruptedKeystoreKeyTriggersResetAndRetryOnSave() {
        var broken = true
        var resets = 0
        val recoveringVault = SessionTokenStore(
            context,
            key = {
                if (broken) throw java.security.InvalidKeyException("key invalidated")
                key
            },
            resetKey = {
                resets++
                broken = false
            },
        )
        recoveringVault.save("recovered-token")
        assertEquals(1, resets)
        assertEquals("recovered-token", recoveringVault.read())
    }

    @Test fun appStoreAtomicSavesKeepValidJsonWithoutLeavingTempFiles() {
        val store = AppStore(context)
        store.saveTemplate(id.ohmymonev.android.data.ReportTemplate("A".repeat(100), "B".repeat(100), "C".repeat(100)))
        assertNotNull(store.template())
        assertFalse(File(directory, "report-template.json.tmp").exists())
    }

    @Test fun httpKemnakerUrlsUpgradeToHttpsWithoutAffectingOtherHosts() {
        assertEquals(
            "https://account.kemnaker.go.id/auth?state=1",
            SessionWebView.upgradeKemnakerHttp(Uri.parse("http://account.kemnaker.go.id/auth?state=1")),
        )
        assertEquals(
            "https://monev.maganghub.kemnaker.go.id/sso/callback?code=c&state=s",
            SessionWebView.upgradeKemnakerHttp(Uri.parse("http://monev.maganghub.kemnaker.go.id:80/sso/callback?code=c&state=s")),
        )
        assertEquals(
            "https://kemnaker.go.id/",
            SessionWebView.upgradeKemnakerHttp(Uri.parse("http://kemnaker.go.id/")),
        )
        assertNull(SessionWebView.upgradeKemnakerHttp(Uri.parse("https://account.kemnaker.go.id/auth")))
        assertNull(SessionWebView.upgradeKemnakerHttp(Uri.parse("http://evil-kemnaker.go.id/")))
        assertNull(SessionWebView.upgradeKemnakerHttp(Uri.parse("http://example.com/")))
    }

    @Test fun loginCallbackAndRecoverableLoginErrorMatchLiveMonevRoutes() {
        assertTrue(SessionWebView.isLoginCallback(Uri.parse("https://monev.maganghub.kemnaker.go.id/sso/callback?code=a&state=b")))
        assertTrue(SessionWebView.isLoginCallback(Uri.parse("https://monev.maganghub.kemnaker.go.id/authenticate/login/callback")))
        assertTrue(SessionWebView.isLoginCallback(Uri.parse("https://monev-api.maganghub.kemnaker.go.id/api/v1/auth/login/callback")))
        assertFalse(SessionWebView.isLoginCallback(Uri.parse("http://monev.maganghub.kemnaker.go.id/sso/callback?code=a&state=b")))
        assertFalse(SessionWebView.isLoginCallback(Uri.parse("https://example.com/sso/callback")))
        assertFalse(SessionWebView.isLoginCallback(Uri.parse("https://monev.maganghub.kemnaker.go.id/dashboard")))

        assertTrue(SessionWebView.isRecoverableLoginError(Uri.parse("https://monev.maganghub.kemnaker.go.id/login-error")))
        assertTrue(SessionWebView.isRecoverableLoginError(Uri.parse("https://monev.maganghub.kemnaker.go.id/login-error?reason=callback_failed")))
        assertFalse(SessionWebView.isRecoverableLoginError(Uri.parse("https://monev.maganghub.kemnaker.go.id/login-error?reason=sso_rejected")))
        assertFalse(SessionWebView.isRecoverableLoginError(Uri.parse("https://example.com/login-error")))

        assertTrue(SessionWebView.isUnsupportedMainFrameScheme(Uri.parse("intent://auth#Intent;end")))
        assertTrue(SessionWebView.isUnsupportedMainFrameScheme(Uri.parse("siapkerja://callback")))
        assertFalse(SessionWebView.isUnsupportedMainFrameScheme(Uri.parse("http://monev.maganghub.kemnaker.go.id")))
        assertFalse(SessionWebView.isUnsupportedMainFrameScheme(Uri.parse("https://monev.maganghub.kemnaker.go.id")))
        assertFalse(SessionWebView.isUnsupportedMainFrameScheme(Uri.parse("about:blank")))
        assertFalse(SessionWebView.isUnsupportedMainFrameScheme(Uri.parse("data:text/html,ok")))
    }

    @Test fun postLoginErrorRecoveryRunsOnceAndNeverMasksOfflineOrLoops() {
        val monevDashboard = Uri.parse("https://monev.maganghub.kemnaker.go.id/dashboard/evaluasi")
        for (errorCode in listOf(
            WebViewClient.ERROR_UNKNOWN,
            WebViewClient.ERROR_CONNECT,
            WebViewClient.ERROR_UNSUPPORTED_SCHEME,
            WebViewClient.ERROR_REDIRECT_LOOP,
        )) {
            assertTrue(SessionWebView.shouldRecoverAfterLoginError(errorCode, monevDashboard, sawSsoLogin = true, alreadyAttempted = false))
            assertFalse(SessionWebView.shouldRecoverAfterLoginError(errorCode, monevDashboard, sawSsoLogin = true, alreadyAttempted = true))
        }
        assertFalse(
            SessionWebView.shouldRecoverAfterLoginError(
                WebViewClient.ERROR_HOST_LOOKUP,
                monevDashboard,
                sawSsoLogin = true,
                alreadyAttempted = false,
            ),
        )
        assertFalse(
            SessionWebView.shouldRecoverAfterLoginError(
                WebViewClient.ERROR_CONNECT,
                monevDashboard,
                sawSsoLogin = false,
                alreadyAttempted = false,
            ),
        )
        assertTrue(
            SessionWebView.shouldRecoverAfterLoginError(
                WebViewClient.ERROR_CONNECT,
                Uri.parse("https://monev.maganghub.kemnaker.go.id/sso/callback?code=1&state=2"),
                sawSsoLogin = false,
                alreadyAttempted = false,
            ),
        )
        assertTrue(
            SessionWebView.shouldRecoverAfterLoginError(
                WebViewClient.ERROR_UNSUPPORTED_SCHEME,
                Uri.parse("http://account.kemnaker.go.id/auth"),
                sawSsoLogin = false,
                alreadyAttempted = false,
            ),
        )
    }

    @Test fun reloadDecisionReturnsToMonevFromErrorOrCallbackPages() {
        assertTrue(
            SessionWebView.shouldReloadCurrentPage(
                "https://monev.maganghub.kemnaker.go.id/dashboard/riwayat",
                hasPageError = false,
            ),
        )
        assertFalse(
            SessionWebView.shouldReloadCurrentPage(
                "https://monev.maganghub.kemnaker.go.id/dashboard/riwayat",
                hasPageError = true,
            ),
        )
        for (url in listOf(
            null,
            "chrome-error://chromewebdata/",
            "https://account.kemnaker.go.id/auth/login",
            "https://monev.maganghub.kemnaker.go.id/sso/callback?code=1",
            "https://monev.maganghub.kemnaker.go.id/login-error",
        )) {
            assertFalse("Should reopen Monev instead of reloading $url", SessionWebView.shouldReloadCurrentPage(url, hasPageError = false))
        }
    }

    @Test fun refreshTransportHtmlCoordinatesWithSpaLockWhileNormalReadsStayMinimal() {
        val refreshHtml = MonevApiTransport.buildFetchHtml("POST", "/auth/refresh", null)
        assertTrue(refreshHtml.contains("monev-auth-refresh-lock"))
        assertTrue(refreshHtml.contains("monev-auth"))

        val normalHtml = MonevApiTransport.buildFetchHtml("GET", "/users/me", "tok")
        assertFalse(normalHtml.contains("monev-auth-refresh-lock"))
        assertTrue(normalHtml.contains("Bearer tok"))
        assertTrue(normalHtml.contains("users") && normalHtml.contains("me"))
    }

    @Test fun unreadableKeystoreKeyReturnsNullWithoutThrowingOrWipingStoredCiphertext() {
        vault.save("synthetic-token-a")
        val brokenVault = SessionTokenStore(context) {
            throw java.security.InvalidKeyException("keystore unavailable")
        }
        assertNull(brokenVault.read())
        assertEquals("synthetic-token-a", vault.read())
    }

}
