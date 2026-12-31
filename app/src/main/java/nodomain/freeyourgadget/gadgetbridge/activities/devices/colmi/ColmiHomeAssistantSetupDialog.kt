package nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiHomeAssistantClient
import nodomain.freeyourgadget.gadgetbridge.util.GB

/**
 * Automatic Home Assistant setup dialog with LAN mDNS discovery, one-tap loopback OAuth2
 * browser sign-in, Long-Lived Access Token fallback, and live entity sync.
 */
object ColmiHomeAssistantSetupDialog {

    @JvmStatic
    fun show(context: Context, onConnectedChanged: () -> Unit = {}) {
        val dp = context.resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val gap = (10 * dp).toInt()

        val root = ScrollView(context)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * dp).toInt(), pad, (8 * dp).toInt())
        }
        root.addView(container)

        val statusText = TextView(context).apply {
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, (8 * dp).toInt())
        }

        fun refreshStatusText() {
            val entities = ColmiHomeAssistantClient.getCachedEntities()
            statusText.text = if (ColmiHomeAssistantClient.isConfigured()) {
                "Linked to ${ColmiHomeAssistantClient.getBaseUrl()} (${entities.size} entities synced)"
            } else {
                "Not linked yet. Tap a discovered Home Assistant server below or enter its URL."
            }
        }
        refreshStatusText()
        container.addView(statusText)

        val discoveryStatus = TextView(context).apply {
            text = "Scanning local Wi-Fi for Home Assistant..."
            textSize = 12.5f
            alpha = 0.85f
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        container.addView(discoveryStatus)

        val discoveredBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
        container.addView(discoveredBox)

        val urlInput = EditText(context).apply {
            hint = "http://homeassistant:8123"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(
                ColmiHomeAssistantClient.getBaseUrl().ifBlank { "http://homeassistant:8123" }
            )
            minimumHeight = (48 * dp).toInt()
        }
        container.addView(TextView(context).apply {
            text = "Home Assistant URL"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
        })
        container.addView(urlInput)

        var stopOAuth: (() -> Unit)? = null
        var stopDiscovery: (() -> Unit)? = null

        val oauthBtn = MaterialButton(context).apply {
            text = "Sign In Automatically (Browser)"
            minimumHeight = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = gap }
            setOnClickListener {
                val url = ColmiHomeAssistantClient.normalizeBaseUrl(urlInput.text.toString())
                if (url.isEmpty()) {
                    GB.toast(context, "Enter your Home Assistant URL first", Toast.LENGTH_SHORT, GB.WARN)
                    return@setOnClickListener
                }
                isEnabled = false
                text = "Waiting for browser sign-in..."
                stopOAuth?.invoke()
                stopOAuth = ColmiHomeAssistantClient.startLoopbackOAuthSignIn(context, url) { res, _ ->
                    isEnabled = true
                    text = "Sign In Automatically (Browser)"
                    refreshStatusText()
                    if (res.success) {
                        GB.toast(context, res.message, Toast.LENGTH_SHORT, GB.INFO)
                        onConnectedChanged()
                    } else {
                        GB.toast(context, res.message, Toast.LENGTH_LONG, GB.WARN)
                    }
                }
            }
        }
        container.addView(oauthBtn)

        val tokenSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, (8 * dp).toInt(), 0, 0)
        }
        val openTokenPageBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "Open HA Security Page to Create Token"
            minimumHeight = (44 * dp).toInt()
            setOnClickListener {
                val url = ColmiHomeAssistantClient.normalizeBaseUrl(urlInput.text.toString())
                if (url.isNotEmpty()) {
                    try {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("$url/profile/security")).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    } catch (_: Exception) {
                        GB.toast(context, "Unable to launch browser", Toast.LENGTH_SHORT, GB.WARN)
                    }
                }
            }
        }
        val tokenInput = EditText(context).apply {
            hint = "Paste Long-Lived Access Token"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            minimumHeight = (48 * dp).toInt()
        }
        val saveTokenBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "Connect with Token & Sync Entities"
            minimumHeight = (48 * dp).toInt()
            setOnClickListener {
                val url = ColmiHomeAssistantClient.normalizeBaseUrl(urlInput.text.toString())
                val tok = tokenInput.text.toString().trim()
                if (url.isEmpty() || tok.isEmpty()) {
                    GB.toast(context, "Enter both URL and token", Toast.LENGTH_SHORT, GB.WARN)
                    return@setOnClickListener
                }
                isEnabled = false
                text = "Connecting..."
                ColmiHomeAssistantClient.connectWithTokenAndSyncAsync(url, tok) { res, _ ->
                    isEnabled = true
                    text = "Connect with Token & Sync Entities"
                    refreshStatusText()
                    if (res.success) {
                        GB.toast(context, res.message, Toast.LENGTH_SHORT, GB.INFO)
                        onConnectedChanged()
                    } else {
                        GB.toast(context, res.message, Toast.LENGTH_LONG, GB.WARN)
                    }
                }
            }
        }
        tokenSection.addView(openTokenPageBtn)
        tokenSection.addView(tokenInput)
        tokenSection.addView(saveTokenBtn)

        val tokenToggle = TextView(context).apply {
            text = "Use Long-Lived Access Token instead (+)"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            setOnClickListener {
                val expand = tokenSection.visibility != View.VISIBLE
                tokenSection.visibility = if (expand) View.VISIBLE else View.GONE
                text = if (expand) {
                    "Use Long-Lived Access Token instead (-)"
                } else {
                    "Use Long-Lived Access Token instead (+)"
                }
            }
        }
        container.addView(tokenToggle)
        container.addView(tokenSection)

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (12 * dp).toInt(), 0, 0)
        }
        val refreshBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "Sync Entities"
            minimumHeight = (44 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6 * dp).toInt()
            }
            setOnClickListener {
                if (!ColmiHomeAssistantClient.isConfigured()) {
                    GB.toast(context, "Sign in first", Toast.LENGTH_SHORT, GB.WARN)
                    return@setOnClickListener
                }
                isEnabled = false
                text = "Syncing..."
                ColmiHomeAssistantClient.syncEntitiesAsync { res, _ ->
                    isEnabled = true
                    text = "Sync Entities"
                    refreshStatusText()
                    GB.toast(context, res.message, Toast.LENGTH_SHORT, if (res.success) GB.INFO else GB.WARN)
                    if (res.success) onConnectedChanged()
                }
            }
        }
        val disconnectBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "Disconnect"
            minimumHeight = (44 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                ColmiHomeAssistantClient.clearConnection()
                refreshStatusText()
                onConnectedChanged()
                GB.toast(context, "Disconnected Home Assistant", Toast.LENGTH_SHORT, GB.INFO)
            }
        }
        actionRow.addView(refreshBtn)
        actionRow.addView(disconnectBtn)
        container.addView(actionRow)

        var foundCount = 0
        stopDiscovery = ColmiHomeAssistantClient.discoverServers(
            context = context,
            timeoutMs = 5000L,
            onFound = { server ->
                foundCount++
                discoveryStatus.text = "Found $foundCount Home Assistant server${if (foundCount == 1) "" else "s"} on Wi-Fi:"
                val btn = MaterialButton(
                    context,
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle,
                ).apply {
                    val ver = if (server.version.isNotBlank()) " (v${server.version})" else ""
                    text = "${server.name}$ver\n${server.baseUrl}"
                    isAllCaps = false
                    minimumHeight = (48 * dp).toInt()
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = (6 * dp).toInt() }
                    setOnClickListener {
                        urlInput.setText(server.baseUrl)
                        GB.toast(context, "Selected ${server.name}", Toast.LENGTH_SHORT, GB.INFO)
                    }
                }
                discoveredBox.addView(btn)
                if (ColmiHomeAssistantClient.getBaseUrl().isEmpty() && foundCount == 1) {
                    urlInput.setText(server.baseUrl)
                }
            },
            onComplete = {
                if (foundCount == 0) {
                    discoveryStatus.text = "No Home Assistant auto-discovered on this Wi-Fi. Enter URL manually (e.g., http://192.168.1.x:8123)."
                }
            },
        )

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Home Assistant Connection")
            .setView(root)
            .setPositiveButton("Done", null)
            .create()

        dialog.setOnDismissListener {
            stopDiscovery()
            stopOAuth?.invoke()
        }
        dialog.show()
    }
}
