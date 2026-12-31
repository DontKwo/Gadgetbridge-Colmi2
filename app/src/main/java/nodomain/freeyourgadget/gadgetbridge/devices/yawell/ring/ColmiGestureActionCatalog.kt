package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Searchable no-code phone automation catalog and JSON/plain-ID binding codec.
 */
object ColmiGestureActionCatalog {

    enum class Category(val label: String) {
        ALL("All"),
        SMART_HOME("Smart Home"),
        MEDIA("Media & Audio"),
        DEVICE("Phone & Hardware"),
        TIMERS("Timers & Ring"),
        APPS("Apps & Web"),
        CALLS("Calls & SMS"),
        INTEGRATIONS("Integrations"),
    }

    enum class ParamKind {
        NONE,
        TIMER_CUSTOM,
        ALARM_TIME,
        PHONE_NUMBER,
        SMS_MESSAGE,
        URL_LINK,
        MAPS_DESTINATION,
        HA_CUSTOM_SERVICE,
        HTTP_WEBHOOK,
        TERMUX_COMMAND,
        CUSTOM_BROADCAST,
    }

    data class ActionStep(
        val id: String,
        val label: String,
        val params: Map<String, String> = emptyMap(),
    )

    data class CatalogEntry(
        val id: String,
        val title: String,
        val subtitle: String,
        val category: Category,
        val keywords: String,
        val paramKind: ParamKind = ParamKind.NONE,
        val presetParams: Map<String, String> = emptyMap(),
    ) {
        fun toStep(overrideParams: Map<String, String> = presetParams, customLabel: String? = null): ActionStep {
            return ActionStep(id = id, label = customLabel ?: title, params = overrideParams)
        }
    }

    // Core built-in action IDs
    const val ID_NONE = ColmiGesturePrefs.ACTION_NONE
    const val ID_MEDIA_PLAY_PAUSE = ColmiGesturePrefs.ACTION_MEDIA_PLAY_PAUSE
    const val ID_MEDIA_NEXT = ColmiGesturePrefs.ACTION_MEDIA_NEXT
    const val ID_MEDIA_PREVIOUS = ColmiGesturePrefs.ACTION_MEDIA_PREVIOUS
    const val ID_MEDIA_STOP = "media_stop"
    const val ID_VOLUME_UP = "volume_up"
    const val ID_VOLUME_DOWN = "volume_down"
    const val ID_VOLUME_MUTE_TOGGLE = "volume_mute_toggle"
    const val ID_RING_VOLUME_UP = "ring_volume_up"
    const val ID_RING_VOLUME_DOWN = "ring_volume_down"
    const val ID_RINGER_CYCLE = "ringer_cycle"
    const val ID_RINGER_SILENT = "ringer_silent"
    const val ID_RINGER_NORMAL = "ringer_normal"
    const val ID_DND_TOGGLE = "dnd_toggle"

    const val ID_TORCH_TOGGLE = "torch_toggle"
    const val ID_TORCH_ON = "torch_on"
    const val ID_TORCH_OFF = "torch_off"
    const val ID_FIND_PHONE = "find_phone"
    const val ID_OPEN_CAMERA = "open_camera"
    const val ID_CAMERA_SHUTTER = "camera_shutter"
    const val ID_VOICE_ASSISTANT = "voice_assistant"
    const val ID_WAKE_SCREEN = "wake_screen"

    const val ID_CALL_ANSWER = "call_answer"
    const val ID_CALL_END = "call_end"
    const val ID_DIAL_NUMBER = "dial_number"
    const val ID_SEND_SMS = "send_sms"

    const val ID_TIMER_SET = "timer_set"
    const val ID_ALARM_SET = "alarm_set"
    const val ID_OPEN_ALARMS = "open_alarms"
    const val ID_OPENTRACKS_TOGGLE = "opentracks_toggle"
    const val ID_RING_SYNC_NOW = "ring_sync_now"
    const val ID_RING_MEASURE_HR = "ring_measure_hr"

    const val ID_LAUNCH_APP = "launch_app"
    const val ID_OPEN_URL = "open_url"
    const val ID_NAVIGATE_ADDRESS = "navigate_address"

    const val ID_HA_SERVICE = "ha_service"
    const val ID_HTTP_WEBHOOK = "http_webhook"
    const val ID_TERMUX_COMMAND = "termux_command"
    const val ID_CUSTOM_BROADCAST = ColmiGesturePrefs.ACTION_CUSTOM_BROADCAST

    @JvmStatic
    fun builtInEntries(): List<CatalogEntry> = listOf(
        // Media & Audio
        CatalogEntry(ID_MEDIA_PLAY_PAUSE, "Play / Pause Media", "Toggle Spotify, YouTube, podcasts, or music", Category.MEDIA, "music song audio spotify youtube pause play resume"),
        CatalogEntry(ID_MEDIA_NEXT, "Next Track", "Skip to the next song or chapter", Category.MEDIA, "skip forward music song next track"),
        CatalogEntry(ID_MEDIA_PREVIOUS, "Previous Track", "Jump back to the previous song", Category.MEDIA, "back rewind previous song music track"),
        CatalogEntry(ID_MEDIA_STOP, "Stop Media Playback", "Stop active audio or video player", Category.MEDIA, "stop music audio video silence"),
        CatalogEntry(ID_VOLUME_UP, "Volume Up (Media)", "Increase media playback volume one step", Category.MEDIA, "louder sound audio volume up speaker"),
        CatalogEntry(ID_VOLUME_DOWN, "Volume Down (Media)", "Decrease media playback volume one step", Category.MEDIA, "softer quieter sound audio volume down speaker"),
        CatalogEntry(ID_VOLUME_MUTE_TOGGLE, "Mute / Unmute Media", "Toggle media audio mute on or off", Category.MEDIA, "mute silence audio sound off"),
        CatalogEntry(ID_RING_VOLUME_UP, "Ringtone Volume Up", "Increase call ringtone volume", Category.MEDIA, "ring phone call louder volume"),
        CatalogEntry(ID_RING_VOLUME_DOWN, "Ringtone Volume Down", "Decrease call ringtone volume", Category.MEDIA, "ring phone call softer volume"),
        CatalogEntry(ID_RINGER_CYCLE, "Cycle Ringer Mode", "Switch between Normal, Vibrate, and Silent", Category.MEDIA, "vibrate silent ring sound mode toggle"),
        CatalogEntry(ID_RINGER_SILENT, "Set Phone to Vibrate / Silent", "Silence ringtone immediately", Category.MEDIA, "mute silent vibrate meeting stealth"),
        CatalogEntry(ID_RINGER_NORMAL, "Set Phone to Normal Ring", "Restore audible ringtone", Category.MEDIA, "unmute loud ring normal sound"),
        CatalogEntry(ID_DND_TOGGLE, "Toggle Do Not Disturb", "Silence notifications and calls (or turn DND off)", Category.MEDIA, "dnd do not disturb focus sleep silent notifications"),

        // Phone & Hardware
        CatalogEntry(ID_TORCH_TOGGLE, "Toggle Flashlight", "Turn phone camera LED flashlight on or off", Category.DEVICE, "flashlight torch light lamp dark led"),
        CatalogEntry(ID_TORCH_ON, "Turn Flashlight ON", "Switch camera LED flashlight on", Category.DEVICE, "flashlight torch light lamp on"),
        CatalogEntry(ID_TORCH_OFF, "Turn Flashlight OFF", "Switch camera LED flashlight off", Category.DEVICE, "flashlight torch light lamp off"),
        CatalogEntry(ID_FIND_PHONE, "Find My Phone (Ring Loudly)", "Sound an alarm and vibrate to locate your phone", Category.DEVICE, "find locate ring lost phone alarm buzz"),
        CatalogEntry(ID_OPEN_CAMERA, "Open Camera", "Launch the phone camera ready to shoot", Category.DEVICE, "camera photo picture selfie snap"),
        CatalogEntry(ID_CAMERA_SHUTTER, "Take Photo (Shutter Button)", "Press remote camera shutter while Camera is open", Category.DEVICE, "camera photo shutter remote selfie picture"),
        CatalogEntry(ID_VOICE_ASSISTANT, "Launch Voice Assistant", "Trigger Google Assistant / default voice command", Category.DEVICE, "assistant voice hey google gemini siri command"),
        CatalogEntry(ID_WAKE_SCREEN, "Wake Phone Screen", "Turn the display on briefly to check notifications", Category.DEVICE, "screen display wake light unlock"),

        // Timers, Alarms & Ring
        CatalogEntry(ID_TIMER_SET, "Start 1-Minute Timer", "Instant 1 minute countdown timer", Category.TIMERS, "timer countdown 1 min minute cook tea", presetParams = mapOf("seconds" to "60", "label" to "1 min timer")),
        CatalogEntry(ID_TIMER_SET, "Start 3-Minute Timer", "Instant 3 minute countdown timer", Category.TIMERS, "timer countdown 3 min minutes tea coffee", presetParams = mapOf("seconds" to "180", "label" to "3 min timer")),
        CatalogEntry(ID_TIMER_SET, "Start 5-Minute Timer", "Instant 5 minute countdown timer", Category.TIMERS, "timer countdown 5 min minutes break", presetParams = mapOf("seconds" to "300", "label" to "5 min timer")),
        CatalogEntry(ID_TIMER_SET, "Start 10-Minute Timer", "Instant 10 minute countdown timer", Category.TIMERS, "timer countdown 10 min minutes cook", presetParams = mapOf("seconds" to "600", "label" to "10 min timer")),
        CatalogEntry(ID_TIMER_SET, "Start Custom Countdown Timer...", "Choose any number of minutes and label", Category.TIMERS, "timer countdown custom cook reminder", paramKind = ParamKind.TIMER_CUSTOM),
        CatalogEntry(ID_ALARM_SET, "Set Quick Alarm...", "Create an alarm at a chosen time", Category.TIMERS, "alarm wake clock morning schedule", paramKind = ParamKind.ALARM_TIME),
        CatalogEntry(ID_OPEN_ALARMS, "Open Clock & Alarms", "Show all alarms on your phone", Category.TIMERS, "alarm clock schedule open"),
        CatalogEntry(ID_OPENTRACKS_TOGGLE, "Toggle OpenTracks Workout", "Start or stop OpenTracks GPS workout recording", Category.TIMERS, "workout run gps opentracks record fitness"),
        CatalogEntry(ID_RING_SYNC_NOW, "Sync Ring Data Now", "Fetch latest steps, HR, sleep, SpO2, and temp from ring", Category.TIMERS, "ring sync fetch colmi health data"),
        CatalogEntry(ID_RING_MEASURE_HR, "Measure Heart Rate on Ring", "Trigger an on-demand 0x69 heart rate reading", Category.TIMERS, "heart rate hr pulse measure ring"),

        // Calls & SMS
        CatalogEntry(ID_CALL_ANSWER, "Answer Incoming Call", "Pick up a ringing phone call hands-free", Category.CALLS, "call phone answer pickup handsfree"),
        CatalogEntry(ID_CALL_END, "Decline / Hang Up Call", "Reject an incoming call or end an active call", Category.CALLS, "call phone decline hang up end reject"),
        CatalogEntry(ID_DIAL_NUMBER, "Call a Phone Number...", "Place a quick call to a chosen contact number", Category.CALLS, "call dial phone contact speed dial emergency", paramKind = ParamKind.PHONE_NUMBER),
        CatalogEntry(ID_SEND_SMS, "Send Preset Text Message (SMS)...", "Send a prewritten SMS to a chosen phone number", Category.CALLS, "sms text message send contact quick reply", paramKind = ParamKind.SMS_MESSAGE),

        // Apps & Web
        CatalogEntry(ID_OPEN_URL, "Open Website or App Deep Link...", "Open any https:// link or app URI (Spotify, etc.)", Category.APPS, "url website link browser deep link shortcut", paramKind = ParamKind.URL_LINK),
        CatalogEntry(ID_NAVIGATE_ADDRESS, "Start Maps Navigation...", "Launch turn-by-turn navigation to Home or any address", Category.APPS, "maps navigation drive home address directions gps", paramKind = ParamKind.MAPS_DESTINATION),

        // Smart Home & Integrations
        CatalogEntry(ID_HA_SERVICE, "Call Custom Home Assistant Service...", "Run any HA domain.service with optional entity & JSON", Category.SMART_HOME, "home assistant hass smart home service custom automation light", paramKind = ParamKind.HA_CUSTOM_SERVICE),
        CatalogEntry(ID_HTTP_WEBHOOK, "Send HTTP Webhook (POST / GET)...", "Trigger Node-RED, Shelly, WLED, IFTTT, n8n, or Discord", Category.INTEGRATIONS, "webhook http rest api post get node-red ifttt shelly wled n8n discord", paramKind = ParamKind.HTTP_WEBHOOK),
        CatalogEntry(ID_TERMUX_COMMAND, "Run Termux Command / Script...", "Execute a shell script via Termux RUN_COMMAND", Category.INTEGRATIONS, "termux shell bash script linux command", paramKind = ParamKind.TERMUX_COMMAND),
        CatalogEntry(ID_CUSTOM_BROADCAST, "Send Custom Broadcast Intent...", "Send a broadcast for Tasker, MacroDroid, or Automate", Category.INTEGRATIONS, "tasker broadcast intent macrodroid automate", paramKind = ParamKind.CUSTOM_BROADCAST),
        CatalogEntry(ID_NONE, "Disabled (No Action)", "Do nothing when this gesture is cast", Category.INTEGRATIONS, "none off disable empty nothing"),
    )

    @JvmStatic
    fun homeAssistantEntries(entities: List<ColmiHomeAssistantClient.HaEntity>): List<CatalogEntry> {
        val out = mutableListOf<CatalogEntry>()
        for (entity in entities) {
            val kw = "home assistant hass smart home ${entity.domain} ${entity.friendlyName} ${entity.entityId}"
            when {
                entity.domain == "scene" -> {
                    out.add(
                        CatalogEntry(
                            id = ID_HA_SERVICE,
                            title = "HA Scene: ${entity.friendlyName}",
                            subtitle = "Activate scene (${entity.entityId})",
                            category = Category.SMART_HOME,
                            keywords = "$kw activate scene",
                            presetParams = mapOf("domain" to "scene", "service" to "turn_on", "entity_id" to entity.entityId),
                        )
                    )
                }
                entity.domain == "script" -> {
                    out.add(
                        CatalogEntry(
                            id = ID_HA_SERVICE,
                            title = "HA Script: ${entity.friendlyName}",
                            subtitle = "Run Home Assistant script (${entity.entityId})",
                            category = Category.SMART_HOME,
                            keywords = "$kw run script",
                            presetParams = mapOf("domain" to "script", "service" to "turn_on", "entity_id" to entity.entityId),
                        )
                    )
                }
                entity.domain == "automation" -> {
                    out.add(
                        CatalogEntry(
                            id = ID_HA_SERVICE,
                            title = "HA Automation: ${entity.friendlyName}",
                            subtitle = "Trigger automation (${entity.entityId})",
                            category = Category.SMART_HOME,
                            keywords = "$kw trigger automation",
                            presetParams = mapOf("domain" to "automation", "service" to "trigger", "entity_id" to entity.entityId),
                        )
                    )
                }
                entity.domain == "lock" -> {
                    out.add(
                        CatalogEntry(
                            id = ID_HA_SERVICE,
                            title = "Lock ${entity.friendlyName}",
                            subtitle = "Home Assistant lock (${entity.entityId})",
                            category = Category.SMART_HOME,
                            keywords = "$kw lock door secure",
                            presetParams = mapOf("domain" to "lock", "service" to "lock", "entity_id" to entity.entityId),
                        )
                    )
                    out.add(
                        CatalogEntry(
                            id = ID_HA_SERVICE,
                            title = "Unlock ${entity.friendlyName}",
                            subtitle = "Home Assistant unlock (${entity.entityId})",
                            category = Category.SMART_HOME,
                            keywords = "$kw unlock door open",
                            presetParams = mapOf("domain" to "lock", "service" to "unlock", "entity_id" to entity.entityId),
                        )
                    )
                }
                entity.domain == "button" -> {
                    out.add(
                        CatalogEntry(
                            id = ID_HA_SERVICE,
                            title = "Press ${entity.friendlyName}",
                            subtitle = "Home Assistant button (${entity.entityId})",
                            category = Category.SMART_HOME,
                            keywords = "$kw press button",
                            presetParams = mapOf("domain" to "button", "service" to "press", "entity_id" to entity.entityId),
                        )
                    )
                }
                entity.domain == "vacuum" -> {
                    out.add(
                        CatalogEntry(
                            id = ID_HA_SERVICE,
                            title = "Start ${entity.friendlyName}",
                            subtitle = "Home Assistant vacuum (${entity.entityId})",
                            category = Category.SMART_HOME,
                            keywords = "$kw clean vacuum start",
                            presetParams = mapOf("domain" to "vacuum", "service" to "start", "entity_id" to entity.entityId),
                        )
                    )
                    out.add(
                        CatalogEntry(
                            id = ID_HA_SERVICE,
                            title = "Dock ${entity.friendlyName}",
                            subtitle = "Return vacuum to base (${entity.entityId})",
                            category = Category.SMART_HOME,
                            keywords = "$kw dock home vacuum stop",
                            presetParams = mapOf("domain" to "vacuum", "service" to "return_to_base", "entity_id" to entity.entityId),
                        )
                    )
                }
                entity.domain == "media_player" -> {
                    out.add(
                        CatalogEntry(
                            id = ID_HA_SERVICE,
                            title = "Play / Pause ${entity.friendlyName}",
                            subtitle = "Home Assistant media player (${entity.entityId})",
                            category = Category.SMART_HOME,
                            keywords = "$kw tv speaker play pause media",
                            presetParams = mapOf("domain" to "media_player", "service" to "media_play_pause", "entity_id" to entity.entityId),
                        )
                    )
                    out.add(
                        CatalogEntry(
                            id = ID_HA_SERVICE,
                            title = "Toggle Power: ${entity.friendlyName}",
                            subtitle = "Turn speaker/TV on or off (${entity.entityId})",
                            category = Category.SMART_HOME,
                            keywords = "$kw tv speaker power toggle on off",
                            presetParams = mapOf("domain" to "media_player", "service" to "toggle", "entity_id" to entity.entityId),
                        )
                    )
                }
                else -> {
                    if (entity.supportsToggle()) {
                        out.add(
                            CatalogEntry(
                                id = ID_HA_SERVICE,
                                title = "Toggle ${entity.friendlyName}",
                                subtitle = "Home Assistant ${entity.domain} (${entity.entityId})",
                                category = Category.SMART_HOME,
                                keywords = "$kw toggle lamp bulb power on off",
                                presetParams = mapOf("domain" to entity.domain, "service" to "toggle", "entity_id" to entity.entityId),
                            )
                        )
                    }
                    if (entity.supportsOnOff()) {
                        out.add(
                            CatalogEntry(
                                id = ID_HA_SERVICE,
                                title = "Turn ON ${entity.friendlyName}",
                                subtitle = "Home Assistant ${entity.domain} (${entity.entityId})",
                                category = Category.SMART_HOME,
                                keywords = "$kw turn on lamp bulb power",
                                presetParams = mapOf("domain" to entity.domain, "service" to "turn_on", "entity_id" to entity.entityId),
                            )
                        )
                        out.add(
                            CatalogEntry(
                                id = ID_HA_SERVICE,
                                title = "Turn OFF ${entity.friendlyName}",
                                subtitle = "Home Assistant ${entity.domain} (${entity.entityId})",
                                category = Category.SMART_HOME,
                                keywords = "$kw turn off lamp bulb power",
                                presetParams = mapOf("domain" to entity.domain, "service" to "turn_off", "entity_id" to entity.entityId),
                            )
                        )
                    }
                }
            }
        }
        return out
    }

    @JvmStatic
    fun installedAppEntries(context: Context): List<CatalogEntry> {
        return try {
            val pm = context.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val apps = pm.queryIntentActivities(mainIntent, 0)
            apps.mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val appName = info.loadLabel(pm).toString().trim().ifEmpty { pkg }
                CatalogEntry(
                    id = ID_LAUNCH_APP,
                    title = "Open App: $appName",
                    subtitle = "Launch $appName ($pkg)",
                    category = Category.APPS,
                    keywords = "open launch app start $appName $pkg",
                    presetParams = mapOf("package" to pkg, "app_name" to appName),
                )
            }
                .distinctBy { it.presetParams["package"] }
                .sortedBy { it.title.lowercase(Locale.US) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @JvmStatic
    fun loadFullCatalog(context: Context): List<CatalogEntry> {
        val ha = homeAssistantEntries(ColmiHomeAssistantClient.getCachedEntities())
        val builtIn = builtInEntries()
        val apps = installedAppEntries(context)
        return ha + builtIn + apps
    }

    @JvmStatic
    fun search(
        entries: List<CatalogEntry>,
        query: String,
        category: Category = Category.ALL,
    ): List<CatalogEntry> {
        val filteredCategory = if (category == Category.ALL) {
            entries
        } else {
            entries.filter { it.category == category }
        }
        val tokens = query.trim().lowercase(Locale.US)
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return filteredCategory
        return filteredCategory.mapNotNull { entry ->
            val titleLower = entry.title.lowercase(Locale.US)
            val haystack = "$titleLower ${entry.subtitle.lowercase(Locale.US)} ${entry.keywords.lowercase(Locale.US)} ${entry.category.label.lowercase(Locale.US)}"
            if (!tokens.all { haystack.contains(it) }) return@mapNotNull null
            var score = 0
            for (t in tokens) {
                if (titleLower.startsWith(t)) score += 30
                else if (titleLower.contains(t)) score += 15
                else score += 5
            }
            entry to score
        }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    @JvmStatic
    fun parseBinding(raw: String?): List<ActionStep> {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == ID_NONE) return emptyList()
        if (trimmed.startsWith("[")) {
            return try {
                val arr = JSONArray(trimmed)
                val out = mutableListOf<ActionStep>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { parseStepObj(it) }?.let { out.add(it) }
                }
                out
            } catch (_: Exception) {
                emptyList()
            }
        }
        if (trimmed.startsWith("{")) {
            return try {
                parseStepObj(JSONObject(trimmed))?.let { listOf(it) } ?: emptyList()
            } catch (_: Exception) {
                emptyList()
            }
        }
        return listOf(ActionStep(id = trimmed, label = defaultLabelForId(trimmed)))
    }

    @JvmStatic
    fun serializeBinding(steps: List<ActionStep>): String {
        val clean = steps.filter { it.id.isNotBlank() && it.id != ID_NONE }
        if (clean.isEmpty()) return ID_NONE
        if (clean.size == 1 && clean.first().params.isEmpty()) {
            return clean.first().id
        }
        if (clean.size == 1) {
            return stepToJson(clean.first()).toString()
        }
        val arr = JSONArray()
        for (step in clean) {
            arr.put(stepToJson(step))
        }
        return arr.toString()
    }

    @JvmStatic
    fun describeBinding(raw: String?): String {
        val steps = parseBinding(raw)
        if (steps.isEmpty()) return "Disabled"
        return steps.joinToString(" + ") { it.label.ifBlank { defaultLabelForId(it.id) } }
    }

    @JvmStatic
    fun defaultLabelForId(id: String): String {
        builtInEntries().firstOrNull { it.id == id && it.presetParams.isEmpty() }?.let { return it.title }
        return when (id) {
            ID_NONE -> "Disabled"
            ID_MEDIA_PLAY_PAUSE -> "Play / Pause Media"
            ID_MEDIA_NEXT -> "Next Track"
            ID_MEDIA_PREVIOUS -> "Previous Track"
            ID_CUSTOM_BROADCAST -> "Custom Broadcast"
            ID_HA_SERVICE -> "Home Assistant Action"
            ID_LAUNCH_APP -> "Launch App"
            ID_TIMER_SET -> "Countdown Timer"
            else -> id.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }
    }

    private fun stepToJson(step: ActionStep): JSONObject {
        val paramsObj = JSONObject()
        for ((k, v) in step.params) {
            paramsObj.put(k, v)
        }
        return JSONObject().apply {
            put("id", step.id)
            put("label", step.label)
            put("params", paramsObj)
        }
    }

    private fun parseStepObj(obj: JSONObject): ActionStep? {
        val id = obj.optString("id", "").trim()
        if (id.isEmpty() || id == ID_NONE) return null
        val label = obj.optString("label", "").trim().ifEmpty { defaultLabelForId(id) }
        val params = LinkedHashMap<String, String>()
        val paramsObj = obj.optJSONObject("params")
        if (paramsObj != null) {
            val keys = paramsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                params[k] = paramsObj.optString(k, "")
            }
        }
        return ActionStep(id = id, label = label, params = params)
    }
}
