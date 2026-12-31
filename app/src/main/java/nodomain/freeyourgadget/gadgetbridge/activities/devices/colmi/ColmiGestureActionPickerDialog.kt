package nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGestureActionCatalog
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiHomeAssistantClient
import nodomain.freeyourgadget.gadgetbridge.util.GB

/**
 * Searchable no-code action picker replacing Tasker scripts with plain-English actions,
 * installed apps, synced Home Assistant entities, webhooks, and optional multi-step chains.
 */
object ColmiGestureActionPickerDialog {

    @JvmStatic
    fun show(
        context: Context,
        gestureTitle: String,
        currentBindingRaw: String?,
        onSelected: (serializedBinding: String) -> Unit,
    ) {
        val dp = context.resources.displayMetrics.density
        val pad = (14 * dp).toInt()
        val selectedSteps = ColmiGestureActionCatalog.parseBinding(currentBindingRaw).toMutableList()
        var allEntries = ColmiGestureActionCatalog.loadFullCatalog(context)
        var activeCategory = ColmiGestureActionCatalog.Category.ALL
        var searchQuery = ""
        var appendMode = false

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (10 * dp).toInt(), pad, (4 * dp).toInt())
        }

        val currentChainBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        val currentSummaryText = TextView(context).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
        }
        val chainControlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (4 * dp).toInt(), 0, 0)
        }
        val appendCheck = CheckBox(context).apply {
            text = "Chain multiple actions"
            textSize = 12.5f
            isChecked = selectedSteps.size > 1
            appendMode = isChecked
            setOnCheckedChangeListener { _, checked -> appendMode = checked }
        }
        val clearChainBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "Clear"
            textSize = 11.5f
            minimumHeight = (44 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = (8 * dp).toInt() }
            setOnClickListener {
                selectedSteps.clear()
                currentSummaryText.text = "Selected: Disabled"
            }
        }
        chainControlsRow.addView(appendCheck)
        chainControlsRow.addView(clearChainBtn)
        currentChainBox.addView(currentSummaryText)
        currentChainBox.addView(chainControlsRow)
        root.addView(currentChainBox)

        fun updateSummary() {
            val desc = if (selectedSteps.isEmpty()) {
                "Disabled"
            } else {
                selectedSteps.joinToString(" + ") { it.label }
            }
            currentSummaryText.text = "Selected: $desc"
        }
        updateSummary()

        val haBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        val haStatusText = TextView(context).apply {
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun refreshHaBar() {
            val count = ColmiHomeAssistantClient.getCachedEntities().size
            haStatusText.text = if (ColmiHomeAssistantClient.isConfigured()) {
                "Home Assistant linked ($count devices/scenes)"
            } else {
                "Home Assistant not linked yet"
            }
        }
        refreshHaBar()

        val listView = ListView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (300 * dp).toInt(),
            )
            dividerHeight = (1 * dp).toInt()
        }

        val filtered = ArrayList<ColmiGestureActionCatalog.CatalogEntry>()
        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = filtered.size
            override fun getItem(position: Int): ColmiGestureActionCatalog.CatalogEntry = filtered[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt())
                    minimumHeight = (52 * dp).toInt()
                    addView(TextView(context).apply {
                        tag = "title"
                        textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                    })
                    addView(TextView(context).apply {
                        tag = "sub"
                        textSize = 12f
                        alpha = 0.78f
                    })
                }
                val item = filtered[position]
                row.findViewWithTag<TextView>("title").text = item.title
                row.findViewWithTag<TextView>("sub").text = "${item.category.label} | ${item.subtitle}"
                return row
            }
        }
        listView.adapter = adapter

        fun refreshList() {
            filtered.clear()
            filtered.addAll(ColmiGestureActionCatalog.search(allEntries, searchQuery, activeCategory))
            adapter.notifyDataSetChanged()
        }

        val haSetupBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = if (ColmiHomeAssistantClient.isConfigured()) "HA Settings" else "Connect HA"
            textSize = 11.5f
            minimumHeight = (44 * dp).toInt()
            setOnClickListener {
                ColmiHomeAssistantSetupDialog.show(context) {
                    allEntries = ColmiGestureActionCatalog.loadFullCatalog(context)
                    refreshHaBar()
                    text = if (ColmiHomeAssistantClient.isConfigured()) "HA Settings" else "Connect HA"
                    refreshList()
                }
            }
        }
        haBar.addView(haStatusText)
        haBar.addView(haSetupBtn)
        root.addView(haBar)

        val searchInput = EditText(context).apply {
            hint = "Search actions, apps, or Home Assistant lights..."
            minimumHeight = (48 * dp).toInt()
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString().orEmpty()
                    refreshList()
                }
            })
        }
        root.addView(searchInput)

        val categoryScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt())
        }
        val categoryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val categoryButtons = HashMap<ColmiGestureActionCatalog.Category, MaterialButton>()
        fun updateCategoryHighlight() {
            for ((cat, btn) in categoryButtons) {
                btn.alpha = if (cat == activeCategory) 1.0f else 0.55f
            }
        }
        for (cat in ColmiGestureActionCatalog.Category.entries) {
            val btn = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = cat.label
                textSize = 11.5f
                isAllCaps = false
                minimumHeight = (44 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = (6 * dp).toInt() }
                setOnClickListener {
                    activeCategory = cat
                    updateCategoryHighlight()
                    refreshList()
                }
            }
            categoryButtons[cat] = btn
            categoryRow.addView(btn)
        }
        updateCategoryHighlight()
        categoryScroll.addView(categoryRow)
        root.addView(categoryScroll)
        root.addView(listView)
        refreshList()

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Action for $gestureTitle")
            .setView(root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Save") { _, _ ->
                onSelected(ColmiGestureActionCatalog.serializeBinding(selectedSteps))
            }
            .create()

        fun acceptStep(step: ColmiGestureActionCatalog.ActionStep) {
            if (step.id == ColmiGestureActionCatalog.ID_NONE) {
                selectedSteps.clear()
                updateSummary()
                if (!appendMode) {
                    onSelected(ColmiGestureActionCatalog.ID_NONE)
                    dialog.dismiss()
                }
                return
            }
            if (appendMode) {
                selectedSteps.add(step)
                updateSummary()
                GB.toast(context, "Added: ${step.label}", Toast.LENGTH_SHORT, GB.INFO)
            } else {
                selectedSteps.clear()
                selectedSteps.add(step)
                updateSummary()
                onSelected(ColmiGestureActionCatalog.serializeBinding(selectedSteps))
                dialog.dismiss()
            }
        }

        listView.setOnItemClickListener { _, _, position, _ ->
            val entry = filtered[position]
            if (entry.paramKind == ColmiGestureActionCatalog.ParamKind.NONE) {
                acceptStep(entry.toStep())
            } else {
                promptForParameters(context, entry) { configuredStep ->
                    acceptStep(configuredStep)
                }
            }
        }

        dialog.show()
    }

    private fun promptForParameters(
        context: Context,
        entry: ColmiGestureActionCatalog.CatalogEntry,
        onConfigured: (ColmiGestureActionCatalog.ActionStep) -> Unit,
    ) {
        val dp = context.resources.displayMetrics.density
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (4 * dp).toInt())
        }
        fun field(hintText: String, defaultVal: String = "", inputType: Int = InputType.TYPE_CLASS_TEXT): EditText {
            return EditText(context).apply {
                hint = hintText
                setText(defaultVal)
                this.inputType = inputType
                minimumHeight = (48 * dp).toInt()
                box.addView(this)
            }
        }

        when (entry.paramKind) {
            ColmiGestureActionCatalog.ParamKind.TIMER_CUSTOM -> {
                val mins = field("Minutes (e.g., 7)", "5", InputType.TYPE_CLASS_NUMBER)
                val label = field("Timer label (optional)", "Ring timer")
                showParamDialog(context, entry.title, box) {
                    val m = (mins.text.toString().trim().toIntOrNull() ?: 5).coerceIn(1, 1440)
                    val lbl = label.text.toString().trim().ifEmpty { "${m}m timer" }
                    onConfigured(entry.toStep(mapOf("seconds" to (m * 60).toString(), "label" to lbl), "Start ${m}m Timer ($lbl)"))
                }
            }
            ColmiGestureActionCatalog.ParamKind.ALARM_TIME -> {
                val hour = field("Hour (0-23)", "7", InputType.TYPE_CLASS_NUMBER)
                val min = field("Minute (0-59)", "30", InputType.TYPE_CLASS_NUMBER)
                val label = field("Alarm label", "Ring alarm")
                showParamDialog(context, entry.title, box) {
                    val h = (hour.text.toString().trim().toIntOrNull() ?: 7).coerceIn(0, 23)
                    val m = (min.text.toString().trim().toIntOrNull() ?: 0).coerceIn(0, 59)
                    val lbl = label.text.toString().trim()
                    onConfigured(
                        entry.toStep(
                            mapOf("hour" to h.toString(), "minute" to m.toString(), "label" to lbl),
                            String.format("Set Alarm %02d:%02d", h, m),
                        )
                    )
                }
            }
            ColmiGestureActionCatalog.ParamKind.PHONE_NUMBER -> {
                val num = field("Phone number", "", InputType.TYPE_CLASS_PHONE)
                val who = field("Contact name (for display)", "")
                showParamDialog(context, entry.title, box) {
                    val clean = num.text.toString().trim()
                    val display = who.text.toString().trim().ifEmpty { clean }
                    onConfigured(entry.toStep(mapOf("number" to clean), "Call $display"))
                }
            }
            ColmiGestureActionCatalog.ParamKind.SMS_MESSAGE -> {
                val num = field("Recipient phone number", "", InputType.TYPE_CLASS_PHONE)
                val msg = field("Text message to send", "On my way!")
                showParamDialog(context, entry.title, box) {
                    val cleanNum = num.text.toString().trim()
                    val cleanMsg = msg.text.toString().trim()
                    onConfigured(entry.toStep(mapOf("number" to cleanNum, "message" to cleanMsg), "SMS $cleanNum: $cleanMsg"))
                }
            }
            ColmiGestureActionCatalog.ParamKind.URL_LINK -> {
                val url = field("URL or deep link (https://... or spotify:...)", "https://", InputType.TYPE_TEXT_VARIATION_URI)
                val label = field("Friendly name", "")
                showParamDialog(context, entry.title, box) {
                    val u = url.text.toString().trim()
                    val lbl = label.text.toString().trim().ifEmpty { u }
                    onConfigured(entry.toStep(mapOf("url" to u), "Open $lbl"))
                }
            }
            ColmiGestureActionCatalog.ParamKind.MAPS_DESTINATION -> {
                val addr = field("Destination address or place name", "Home")
                showParamDialog(context, entry.title, box) {
                    val dest = addr.text.toString().trim()
                    onConfigured(entry.toStep(mapOf("address" to dest), "Navigate to $dest"))
                }
            }
            ColmiGestureActionCatalog.ParamKind.HA_CUSTOM_SERVICE -> {
                val domain = field("HA Domain (e.g., light, switch, notify)", "light")
                val service = field("HA Service (e.g., toggle, turn_on)", "toggle")
                val entity = field("Entity ID (optional, e.g., light.desk)", "")
                val data = field("Extra JSON data (optional, e.g., {\"brightness_pct\":50})", "")
                showParamDialog(context, entry.title, box) {
                    val d = domain.text.toString().trim()
                    val s = service.text.toString().trim()
                    val e = entity.text.toString().trim()
                    val j = data.text.toString().trim()
                    val lbl = if (e.isNotEmpty()) "HA: $d.$s ($e)" else "HA: $d.$s"
                    onConfigured(entry.toStep(mapOf("domain" to d, "service" to s, "entity_id" to e, "data_json" to j), lbl))
                }
            }
            ColmiGestureActionCatalog.ParamKind.HTTP_WEBHOOK -> {
                val url = field("Webhook URL (http://... or https://...)", "http://", InputType.TYPE_TEXT_VARIATION_URI)
                val method = field("HTTP Method (POST or GET)", "POST")
                val body = field("JSON Body (optional for POST)", "{\"source\":\"colmi_ring\"}")
                val auth = field("Authorization Header (optional)", "")
                val label = field("Friendly label", "Webhook")
                showParamDialog(context, entry.title, box) {
                    val u = url.text.toString().trim()
                    val m = method.text.toString().trim().uppercase().ifBlank { "POST" }
                    val lbl = label.text.toString().trim().ifEmpty { u }
                    onConfigured(
                        entry.toStep(
                            mapOf("url" to u, "method" to m, "body" to body.text.toString().trim(), "auth" to auth.text.toString().trim()),
                            "Webhook: $lbl",
                        )
                    )
                }
            }
            ColmiGestureActionCatalog.ParamKind.TERMUX_COMMAND -> {
                val cmd = field("Script path in Termux (e.g., ~/run.sh)", "")
                val args = field("Arguments (space-separated, optional)", "")
                showParamDialog(context, entry.title, box) {
                    val c = cmd.text.toString().trim()
                    onConfigured(entry.toStep(mapOf("command" to c, "args" to args.text.toString().trim()), "Termux: $c"))
                }
            }
            ColmiGestureActionCatalog.ParamKind.CUSTOM_BROADCAST -> {
                val action = field("Intent action (e.g., com.example.MY_ACTION)", "")
                val key = field("Extra key (optional)", "")
                val value = field("Extra value (optional)", "")
                showParamDialog(context, entry.title, box) {
                    val a = action.text.toString().trim()
                    onConfigured(
                        entry.toStep(
                            mapOf("action" to a, "extra_key" to key.text.toString().trim(), "extra_value" to value.text.toString().trim()),
                            "Broadcast: $a",
                        )
                    )
                }
            }
            ColmiGestureActionCatalog.ParamKind.NONE -> Unit
        }
    }

    private fun showParamDialog(
        context: Context,
        title: String,
        content: View,
        onOk: () -> Unit,
    ) {
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> onOk() }
            .show()
    }
}
