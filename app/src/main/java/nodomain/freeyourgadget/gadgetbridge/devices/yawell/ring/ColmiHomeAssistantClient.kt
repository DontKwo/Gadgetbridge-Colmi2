package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import org.json.JSONArray
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Automatic Home Assistant LAN discovery (mDNS NSD + local probes), loopback OAuth2 / Long-Lived
 * Token authentication, entity synchronization, and REST service / webhook execution.
 */
object ColmiHomeAssistantClient {
    private val LOG = LoggerFactory.getLogger(ColmiHomeAssistantClient::class.java)

    private const val PREF_BASE_URL = "colmi_ha_base_url"
    private const val PREF_ACCESS_TOKEN = "colmi_ha_access_token"
    private const val PREF_REFRESH_TOKEN = "colmi_ha_refresh_token"
    private const val PREF_CLIENT_ID = "colmi_ha_client_id"
    private const val PREF_TOKEN_EXPIRES_AT = "colmi_ha_token_expires_at"
    private const val PREF_ENTITIES_JSON = "colmi_ha_entities_json"
    private const val PREF_LAST_SYNC_MS = "colmi_ha_last_sync_ms"

    private const val NSD_SERVICE_TYPE = "_home-assistant._tcp."
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val READ_TIMEOUT_MS = 8000

    private val CONTROLLABLE_DOMAINS = setOf(
        "light",
        "switch",
        "fan",
        "cover",
        "lock",
        "scene",
        "script",
        "automation",
        "climate",
        "media_player",
        "input_boolean",
        "vacuum",
        "button",
        "humidifier",
        "siren",
    )

    private val ioExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "ColmiHomeAssistantIO").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    data class DiscoveredServer(
        val name: String,
        val baseUrl: String,
        val version: String = "",
    )

    data class HaEntity(
        val entityId: String,
        val domain: String,
        val friendlyName: String,
        val state: String,
    ) {
        fun supportsToggle(): Boolean {
            return domain in setOf("light", "switch", "fan", "input_boolean", "humidifier", "siren", "cover")
        }

        fun supportsOnOff(): Boolean {
            return domain in setOf("light", "switch", "fan", "input_boolean", "climate", "humidifier", "siren", "media_player")
        }
    }

    data class HaCallResult(
        val success: Boolean,
        val message: String,
        val statusCode: Int = 0,
    )

    private fun appPrefs() = try {
        GBApplication.getPrefs().getPreferences()
    } catch (_: Exception) {
        null
    }

    @JvmStatic
    fun getBaseUrl(): String = appPrefs()?.getString(PREF_BASE_URL, "").orEmpty().trim()

    @JvmStatic
    fun getAccessToken(): String = appPrefs()?.getString(PREF_ACCESS_TOKEN, "").orEmpty().trim()

    @JvmStatic
    fun getRefreshToken(): String = appPrefs()?.getString(PREF_REFRESH_TOKEN, "").orEmpty().trim()

    @JvmStatic
    fun getClientId(): String = appPrefs()?.getString(PREF_CLIENT_ID, "").orEmpty().trim()

    @JvmStatic
    fun getLastSyncMs(): Long = appPrefs()?.getLong(PREF_LAST_SYNC_MS, 0L) ?: 0L

    @JvmStatic
    fun isConfigured(): Boolean = getBaseUrl().isNotEmpty() && getAccessToken().isNotEmpty()

    @JvmStatic
    fun saveLongLivedToken(rawBaseUrl: String, token: String) {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
        appPrefs()?.edit()
            ?.putString(PREF_BASE_URL, baseUrl)
            ?.putString(PREF_ACCESS_TOKEN, token.trim())
            ?.remove(PREF_REFRESH_TOKEN)
            ?.remove(PREF_CLIENT_ID)
            ?.putLong(PREF_TOKEN_EXPIRES_AT, 0L)
            ?.apply()
    }

    @JvmStatic
    fun saveOAuthTokens(
        rawBaseUrl: String,
        clientId: String,
        accessToken: String,
        refreshToken: String,
        expiresInSec: Long,
    ) {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
        val expiresAt = if (expiresInSec > 0L) {
            System.currentTimeMillis() + (expiresInSec - 60L).coerceAtLeast(30L) * 1000L
        } else {
            0L
        }
        appPrefs()?.edit()
            ?.putString(PREF_BASE_URL, baseUrl)
            ?.putString(PREF_CLIENT_ID, clientId)
            ?.putString(PREF_ACCESS_TOKEN, accessToken.trim())
            ?.putString(PREF_REFRESH_TOKEN, refreshToken.trim())
            ?.putLong(PREF_TOKEN_EXPIRES_AT, expiresAt)
            ?.apply()
    }

    @JvmStatic
    fun clearConnection() {
        appPrefs()?.edit()
            ?.remove(PREF_BASE_URL)
            ?.remove(PREF_ACCESS_TOKEN)
            ?.remove(PREF_REFRESH_TOKEN)
            ?.remove(PREF_CLIENT_ID)
            ?.remove(PREF_TOKEN_EXPIRES_AT)
            ?.remove(PREF_ENTITIES_JSON)
            ?.remove(PREF_LAST_SYNC_MS)
            ?.apply()
    }

    @JvmStatic
    fun getCachedEntities(): List<HaEntity> {
        val raw = appPrefs()?.getString(PREF_ENTITIES_JSON, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return parseCachedEntitiesJson(raw)
    }

    @JvmStatic
    fun saveCachedEntities(entities: List<HaEntity>) {
        val serialized = serializeEntitiesJson(entities)
        appPrefs()?.edit()
            ?.putString(PREF_ENTITIES_JSON, serialized)
            ?.putLong(PREF_LAST_SYNC_MS, System.currentTimeMillis())
            ?.apply()
    }

    @JvmStatic
    fun normalizeBaseUrl(rawUrl: String): String {
        var trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed = "http://$trimmed"
        }
        return trimmed
    }

    @JvmStatic
    fun parseControllableEntitiesJson(rawJson: String): List<HaEntity> {
        return try {
            val array = JSONArray(rawJson)
            val result = mutableListOf<HaEntity>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val entityId = obj.optString("entity_id", "").trim()
                val dot = entityId.indexOf('.')
                if (dot <= 0) continue
                val domain = entityId.substring(0, dot).lowercase(Locale.US)
                if (domain !in CONTROLLABLE_DOMAINS) continue
                val attrs = obj.optJSONObject("attributes")
                val friendly = attrs?.optString("friendly_name", "").orEmpty().trim()
                    .ifEmpty {
                        entityId.substring(dot + 1)
                            .replace('_', ' ')
                            .replaceFirstChar { it.uppercase() }
                    }
                val state = obj.optString("state", "unknown").trim()
                result.add(HaEntity(entityId, domain, friendly, state))
            }
            result.sortedWith(compareBy<HaEntity>({ domainSortOrder(it.domain) }, { it.friendlyName.lowercase(Locale.US) }))
        } catch (_: Exception) {
            emptyList()
        }
    }

    @JvmStatic
    fun serializeEntitiesJson(entities: List<HaEntity>): String {
        val array = JSONArray()
        for (e in entities) {
            array.put(
                JSONObject().apply {
                    put("entity_id", e.entityId)
                    put("domain", e.domain)
                    put("friendly_name", e.friendlyName)
                    put("state", e.state)
                }
            )
        }
        return array.toString()
    }

    @JvmStatic
    fun parseCachedEntitiesJson(rawJson: String): List<HaEntity> {
        return try {
            val array = JSONArray(rawJson)
            val result = mutableListOf<HaEntity>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("entity_id", "").trim()
                if (id.isEmpty()) continue
                val domain = obj.optString("domain", id.substringBefore('.')).lowercase(Locale.US)
                val name = obj.optString("friendly_name", id)
                val state = obj.optString("state", "")
                result.add(HaEntity(id, domain, name, state))
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    @JvmStatic
    fun buildServicePayload(entityId: String?, extraDataJson: String? = null): String {
        val obj = if (!extraDataJson.isNullOrBlank()) {
            try {
                JSONObject(extraDataJson)
            } catch (_: Exception) {
                JSONObject()
            }
        } else {
            JSONObject()
        }
        if (!entityId.isNullOrBlank() && !obj.has("entity_id")) {
            obj.put("entity_id", entityId.trim())
        }
        return obj.toString()
    }

    @JvmStatic
    fun parseOAuthQueryCode(requestLine: String): String? {
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val path = parts[1]
        val queryIndex = path.indexOf('?')
        if (queryIndex < 0) return null
        val query = path.substring(queryIndex + 1)
        for (pair in query.split('&')) {
            val kv = pair.split('=', limit = 2)
            if (kv.size == 2 && kv[0] == "code") {
                return java.net.URLDecoder.decode(kv[1], "UTF-8").takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    @JvmStatic
    fun isCompanionAppInstalled(context: Context): Boolean {
        val pm = context.packageManager
        val candidates = listOf(
            "io.homeassistant.companion.android",
            "io.homeassistant.companion.android.minimal",
        )
        return candidates.any { pkg ->
            try {
                pm.getPackageInfo(pkg, 0)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    /**
     * Scans the local network for Home Assistant servers using Android NSD (_home-assistant._tcp.)
     * plus fast local hostname probes. Returns a cancellable stop lambda.
     */
    fun discoverServers(
        context: Context,
        timeoutMs: Long = 5000L,
        onFound: (DiscoveredServer) -> Unit,
        onComplete: () -> Unit,
    ): () -> Unit {
        val stopped = AtomicBoolean(false)
        val seenUrls = HashSet<String>()
        val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

        fun emit(server: DiscoveredServer) {
            val norm = normalizeBaseUrl(server.baseUrl)
            if (norm.isEmpty()) return
            synchronized(seenUrls) {
                if (!seenUrls.add(norm)) return
            }
            mainHandler.post {
                if (!stopped.get()) {
                    onFound(server.copy(baseUrl = norm))
                }
            }
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (stopped.get() || nsdManager == null) return
                resolveNsdService(nsdManager, serviceInfo) { resolved ->
                    emit(resolved)
                }
            }
        }

        try {
            nsdManager?.discoverServices(NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (e: Exception) {
            LOG.debug("NSD Home Assistant discovery unavailable", e)
        }

        // Fast direct local probe in parallel with mDNS NSD discovery.
        val probeCandidates = listOf(
            "http://homeassistant:8123",
        )
        for (candidate in probeCandidates) {
            ioExecutor.execute {
                if (stopped.get()) return@execute
                probeHomeAssistantEndpoint(candidate)?.let { emit(it) }
            }
        }

        val stopAction: () -> Unit = {
            if (stopped.compareAndSet(false, true)) {
                try {
                    nsdManager?.stopServiceDiscovery(discoveryListener)
                } catch (e: Exception) {
                    LOG.debug("Stop NSD discovery ignored", e)
                }
                mainHandler.post(onComplete)
            }
        }
        mainHandler.postDelayed({ stopAction() }, timeoutMs)
        return stopAction
    }

    @Suppress("DEPRECATION")
    private fun resolveNsdService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
        onResolved: (DiscoveredServer) -> Unit,
    ) {
        fun extractServer(info: NsdServiceInfo): DiscoveredServer? {
            val attrs = info.attributes
            val internalUrl = attrs["internal_url"]?.let { String(it, StandardCharsets.UTF_8) }.orEmpty().trim()
            val baseUrlAttr = attrs["base_url"]?.let { String(it, StandardCharsets.UTF_8) }.orEmpty().trim()
            val locationName = attrs["location_name"]?.let { String(it, StandardCharsets.UTF_8) }.orEmpty().trim()
            val version = attrs["version"]?.let { String(it, StandardCharsets.UTF_8) }.orEmpty().trim()
            val hostAddr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                info.hostAddresses.firstOrNull()?.hostAddress
            } else {
                info.host?.hostAddress
            }
            val port = if (info.port > 0) info.port else 8123
            val url = when {
                internalUrl.isNotEmpty() -> internalUrl
                baseUrlAttr.isNotEmpty() -> baseUrlAttr
                !hostAddr.isNullOrBlank() -> "http://$hostAddr:$port"
                else -> return null
            }
            val displayName = locationName.ifEmpty { info.serviceName.ifBlank { "Home Assistant" } }
            return DiscoveredServer(displayName, url, version)
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val cb = object : NsdManager.ServiceInfoCallback {
                    override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
                    override fun onServiceLost() {}
                    override fun onServiceInfoCallbackUnregistered() {}
                    override fun onServiceUpdated(updated: NsdServiceInfo) {
                        extractServer(updated)?.let(onResolved)
                        try {
                            nsdManager.unregisterServiceInfoCallback(this)
                        } catch (e: Exception) {
                            LOG.debug("Unregister NSD callback ignored", e)
                        }
                    }
                }
                nsdManager.registerServiceInfoCallback(serviceInfo, ioExecutor, cb)
            } else {
                nsdManager.resolveService(
                    serviceInfo,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            extractServer(info)?.let(onResolved)
                        }
                    },
                )
            }
        } catch (e: Exception) {
            LOG.debug("Unable to resolve NSD service", e)
        }
    }

    private fun probeHomeAssistantEndpoint(baseUrl: String): DiscoveredServer? {
        return try {
            val conn = (URL("$baseUrl/api/discovery_info").openConnection() as HttpURLConnection).apply {
                connectTimeout = 1800
                readTimeout = 1800
                requestMethod = "GET"
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val name = json.optString("location_name", "Home Assistant").ifBlank { "Home Assistant" }
                val version = json.optString("version", "")
                conn.disconnect()
                DiscoveredServer(name, baseUrl, version)
            } else if (code == 401 || code == 403) {
                conn.disconnect()
                DiscoveredServer("Home Assistant", baseUrl)
            } else {
                conn.disconnect()
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Starts an automatic loopback OAuth2 IndieAuth flow with Home Assistant so users can sign in
     * via browser without copying a long-lived token manually.
     */
    fun startLoopbackOAuthSignIn(
        context: Context,
        rawBaseUrl: String,
        onResult: (HaCallResult, List<HaEntity>) -> Unit,
    ): () -> Unit {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
        val cancelled = AtomicBoolean(false)
        var serverSocket: ServerSocket? = null

        ioExecutor.execute {
            try {
                val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
                serverSocket = socket
                socket.soTimeout = 120_000
                val port = socket.localPort
                val clientId = "http://127.0.0.1:$port/"
                val redirectUri = "http://127.0.0.1:$port/callback"
                val authUrl = "$baseUrl/auth/authorize?client_id=${urlEnc(clientId)}&redirect_uri=${urlEnc(redirectUri)}"

                mainHandler.post {
                    try {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        cancelled.set(true)
                        try {
                            socket.close()
                        } catch (closeErr: Exception) {
                            LOG.debug("OAuth loopback socket close ignored", closeErr)
                        }
                        onResult(HaCallResult(false, "Unable to open browser: ${e.message}"), emptyList())
                    }
                }

                val client = socket.accept()
                val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                val requestLine = reader.readLine().orEmpty()
                val code = parseOAuthQueryCode(requestLine)
                val html = if (code != null) {
                    "<html><body style='font-family:sans-serif;padding:24px'><h2>Connected to Gadgetbridge</h2><p>Home Assistant is linked. Return to Gadgetbridge now.</p></body></html>"
                } else {
                    "<html><body style='font-family:sans-serif;padding:24px'><h2>Sign-in cancelled</h2><p>No authorization code received.</p></body></html>"
                }
                val response = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.toByteArray().size}\r\nConnection: close\r\n\r\n$html"
                client.getOutputStream().write(response.toByteArray(StandardCharsets.UTF_8))
                client.getOutputStream().flush()
                client.close()
                socket.close()

                if (cancelled.get()) return@execute
                if (code == null) {
                    mainHandler.post { onResult(HaCallResult(false, "Home Assistant sign-in did not return a code"), emptyList()) }
                    return@execute
                }

                val tokenRes = exchangeOAuthCode(baseUrl, clientId, code)
                if (!tokenRes.success) {
                    mainHandler.post { onResult(tokenRes, emptyList()) }
                    return@execute
                }
                val (syncRes, entities) = syncEntitiesSync()
                mainHandler.post { onResult(syncRes, entities) }
            } catch (e: Exception) {
                if (!cancelled.get()) {
                    mainHandler.post {
                        onResult(HaCallResult(false, "OAuth sign-in failed: ${e.message ?: "timed out"}"), emptyList())
                    }
                }
            } finally {
                try {
                    serverSocket?.close()
                } catch (e: Exception) {
                    LOG.debug("OAuth serverSocket cleanup ignored", e)
                }
            }
        }

        return {
            cancelled.set(true)
            try {
                serverSocket?.close()
            } catch (e: Exception) {
                LOG.debug("OAuth cancel socket close ignored", e)
            }
        }
    }

    private fun exchangeOAuthCode(baseUrl: String, clientId: String, code: String): HaCallResult {
        val form = "grant_type=authorization_code&code=${urlEnc(code)}&client_id=${urlEnc(clientId)}"
        return postFormTokenRequest(baseUrl, clientId, form, fallbackRefresh = "")
    }

    private fun refreshOAuthTokenIfNeeded(): Boolean {
        val refresh = getRefreshToken()
        val clientId = getClientId()
        val baseUrl = getBaseUrl()
        if (refresh.isEmpty() || clientId.isEmpty() || baseUrl.isEmpty()) return false
        val expiresAt = appPrefs()?.getLong(PREF_TOKEN_EXPIRES_AT, 0L) ?: 0L
        if (expiresAt > 0L && System.currentTimeMillis() < expiresAt) return true
        val form = "grant_type=refresh_token&refresh_token=${urlEnc(refresh)}&client_id=${urlEnc(clientId)}"
        return postFormTokenRequest(baseUrl, clientId, form, fallbackRefresh = refresh).success
    }

    private fun postFormTokenRequest(
        baseUrl: String,
        clientId: String,
        formBody: String,
        fallbackRefresh: String,
    ): HaCallResult {
        return try {
            val conn = (URL("$baseUrl/auth/token").openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(formBody) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if (code !in 200..299) {
                return HaCallResult(false, "Token exchange HTTP $code", code)
            }
            val json = JSONObject(body)
            val accessToken = json.optString("access_token", "").trim()
            val refreshToken = json.optString("refresh_token", fallbackRefresh).trim()
            val expiresIn = json.optLong("expires_in", 1800L)
            if (accessToken.isEmpty()) {
                return HaCallResult(false, "Home Assistant returned an empty access token", code)
            }
            saveOAuthTokens(baseUrl, clientId, accessToken, refreshToken, expiresIn)
            HaCallResult(true, "Connected to Home Assistant", code)
        } catch (e: Exception) {
            HaCallResult(false, "Auth network error: ${e.message ?: "unreachable"}")
        }
    }

    fun connectWithTokenAndSyncAsync(
        rawBaseUrl: String,
        token: String,
        onComplete: (HaCallResult, List<HaEntity>) -> Unit,
    ) {
        saveLongLivedToken(rawBaseUrl, token)
        syncEntitiesAsync(onComplete)
    }

    fun syncEntitiesAsync(onComplete: (HaCallResult, List<HaEntity>) -> Unit) {
        ioExecutor.execute {
            val (res, entities) = syncEntitiesSync()
            mainHandler.post { onComplete(res, entities) }
        }
    }

    @JvmStatic
    fun syncEntitiesSync(): Pair<HaCallResult, List<HaEntity>> {
        val baseUrl = getBaseUrl()
        if (baseUrl.isEmpty() || getAccessToken().isEmpty()) {
            return HaCallResult(false, "Home Assistant is not configured") to emptyList()
        }
        refreshOAuthTokenIfNeeded()
        val first = fetchStatesHttp(baseUrl, getAccessToken())
        val response = if (first.first == 401 && getRefreshToken().isNotEmpty()) {
            appPrefs()?.edit()?.putLong(PREF_TOKEN_EXPIRES_AT, 1L)?.apply()
            if (refreshOAuthTokenIfNeeded()) {
                fetchStatesHttp(baseUrl, getAccessToken())
            } else {
                first
            }
        } else {
            first
        }
        val (statusCode, bodyOrErr) = response
        if (statusCode !in 200..299) {
            return HaCallResult(false, "Home Assistant HTTP $statusCode: $bodyOrErr", statusCode) to emptyList()
        }
        val entities = parseControllableEntitiesJson(bodyOrErr)
        saveCachedEntities(entities)
        return HaCallResult(true, "Synced ${entities.size} Home Assistant entities", statusCode) to entities
    }

    private fun fetchStatesHttp(baseUrl: String, token: String): Pair<Int, String> {
        return try {
            val conn = (URL("$baseUrl/api/states").openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            code to body
        } catch (e: Exception) {
            0 to (e.message ?: "connection failed")
        }
    }

    @JvmStatic
    fun callServiceAsync(
        domain: String,
        service: String,
        entityId: String?,
        extraDataJson: String? = null,
        onComplete: ((HaCallResult) -> Unit)? = null,
    ) {
        ioExecutor.execute {
            val res = callServiceSync(domain, service, entityId, extraDataJson)
            if (onComplete != null) {
                mainHandler.post { onComplete(res) }
            }
        }
    }

    @JvmStatic
    fun callServiceSync(
        domain: String,
        service: String,
        entityId: String?,
        extraDataJson: String? = null,
    ): HaCallResult {
        val baseUrl = getBaseUrl()
        if (baseUrl.isEmpty() || getAccessToken().isEmpty()) {
            return HaCallResult(false, "Home Assistant not connected")
        }
        refreshOAuthTokenIfNeeded()
        val payload = buildServicePayload(entityId, extraDataJson)
        val first = postServiceHttp(baseUrl, getAccessToken(), domain, service, payload)
        val res = if (first.statusCode == 401 && getRefreshToken().isNotEmpty()) {
            appPrefs()?.edit()?.putLong(PREF_TOKEN_EXPIRES_AT, 1L)?.apply()
            if (refreshOAuthTokenIfNeeded()) {
                postServiceHttp(baseUrl, getAccessToken(), domain, service, payload)
            } else {
                first
            }
        } else {
            first
        }
        return res
    }

    private fun postServiceHttp(
        baseUrl: String,
        token: String,
        domain: String,
        service: String,
        payload: String,
    ): HaCallResult {
        return try {
            val url = URL("$baseUrl/api/services/${domain.trim()}/${service.trim()}")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json")
            }
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(payload) }
            val code = conn.responseCode
            conn.disconnect()
            if (code in 200..299) {
                HaCallResult(true, "HA: $domain.$service ok", code)
            } else {
                HaCallResult(false, "HA error HTTP $code ($domain.$service)", code)
            }
        } catch (e: Exception) {
            LOG.warn("Home Assistant service call failed", e)
            HaCallResult(false, "HA unreachable: ${e.message ?: "network error"}")
        }
    }

    @JvmStatic
    fun sendWebhookAsync(
        method: String,
        rawUrl: String,
        bodyJson: String = "",
        authHeader: String = "",
        onComplete: ((HaCallResult) -> Unit)? = null,
    ) {
        ioExecutor.execute {
            val res = sendWebhookSync(method, rawUrl, bodyJson, authHeader)
            if (onComplete != null) {
                mainHandler.post { onComplete(res) }
            }
        }
    }

    @JvmStatic
    fun sendWebhookSync(
        method: String,
        rawUrl: String,
        bodyJson: String = "",
        authHeader: String = "",
    ): HaCallResult {
        val urlStr = normalizeBaseUrl(rawUrl)
        if (urlStr.isEmpty()) return HaCallResult(false, "Webhook URL is blank")
        return try {
            val upperMethod = if (method.equals("GET", ignoreCase = true)) "GET" else "POST"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = upperMethod
                if (authHeader.isNotBlank()) {
                    setRequestProperty("Authorization", authHeader.trim())
                }
                if (upperMethod == "POST") {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
            }
            if (upperMethod == "POST") {
                val body = bodyJson.ifBlank { "{}" }
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(body) }
            }
            val code = conn.responseCode
            conn.disconnect()
            if (code in 200..299) {
                HaCallResult(true, "Webhook $upperMethod HTTP $code", code)
            } else {
                HaCallResult(false, "Webhook HTTP $code", code)
            }
        } catch (e: Exception) {
            HaCallResult(false, "Webhook failed: ${e.message ?: "network error"}")
        }
    }

    private fun domainSortOrder(domain: String): Int = when (domain) {
        "light" -> 0
        "switch" -> 1
        "scene" -> 2
        "script" -> 3
        "fan" -> 4
        "cover" -> 5
        "lock" -> 6
        "climate" -> 7
        "media_player" -> 8
        "automation" -> 9
        "input_boolean" -> 10
        else -> 20
    }

    private fun urlEnc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
