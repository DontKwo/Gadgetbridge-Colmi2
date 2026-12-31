package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.GB

/**
 * Multi-overlay picker allowing up to [ColmiChartPrefs.MAX_ACTIVE_OVERLAYS] correlated metrics
 * per chart tab, with independent Value vs Rate (Delta/hr) and line-style toggles per plot.
 * Allows overlaying the primary metric itself when comparing Values vs Rate.
 */
object ColmiOverlayDialog {

    @JvmStatic
    fun show(
        context: Context,
        chartKey: String,
        primaryMetric: ColmiChartPrefs.OverlayMetric?,
        onApplied: () -> Unit,
    ) {
        val dp = context.resources.displayMetrics.density
        val candidates = ColmiChartPrefs.OverlayMetric.entries.filter {
            it != ColmiChartPrefs.OverlayMetric.NONE
        }
        val selected = ColmiChartPrefs.getOverlaysForChart(context, chartKey).toMutableList()
        var primaryStyleDraft = ColmiChartPrefs.getLineStyle(context)
        var primaryRateDraft = ColmiChartPrefs.isPrimaryRateMode(context, chartKey)
        val styleDraft = HashMap<ColmiChartPrefs.OverlayMetric, ColmiChartPrefs.LineStyle>()
        val rateDraft = HashMap<ColmiChartPrefs.OverlayMetric, Boolean>()
        for (m in candidates) {
            styleDraft[m] = ColmiChartPrefs.getOverlayLineStyle(context, m)
            rateDraft[m] = if (m == primaryMetric) {
                !primaryRateDraft
            } else {
                ColmiChartPrefs.isOverlayRateMode(context, m)
            }
        }

        val root = ScrollView(context)
        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
        }
        root.addView(list)

        val subtitle = TextView(context).apply {
            text = "Toggle Val or Rate (Δ/hr) on the main chart or any overlay to compare values vs rates, or rates vs rates."
            textSize = 12.5f
            alpha = 0.8f
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        list.addView(subtitle)

        var primarySelfLabelView: TextView? = null
        var primarySelfRateBtn: MaterialButton? = null

        if (primaryMetric != null) {
            val mainRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (4 * dp).toInt(), 0, (8 * dp).toInt())
            }
            mainRow.addView(TextView(context).apply {
                text = "Main: ${primaryMetric.shortLabel}"
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            mainRow.addView(buildRateToggleButton(context, dp, primaryRateDraft) { isRate ->
                primaryRateDraft = isRate
                // Keep the primary-metric overlay in the opposite mode so Value vs Rate comparison is effortless
                rateDraft[primaryMetric] = !isRate
                primarySelfLabelView?.text = primaryOverlayLabel(primaryMetric, !isRate)
                primarySelfRateBtn?.text = if (!isRate) "Rate" else "Val"
            })
            mainRow.addView(buildStylePickerButton(context, dp, primaryStyleDraft) { picked ->
                primaryStyleDraft = picked
            })
            list.addView(mainRow)
        }

        val orderedCandidates = if (primaryMetric != null) {
            listOf(primaryMetric) + candidates.filter { it != primaryMetric }
        } else {
            candidates
        }

        for (metric in orderedCandidates) {
            val isSameAsPrimary = metric == primaryMetric
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
            }

            val cb = CheckBox(context).apply {
                isChecked = metric in selected
                setOnCheckedChangeListener { buttonView, isChecked ->
                    if (isChecked) {
                        if (metric !in selected) {
                            if (selected.size >= ColmiChartPrefs.MAX_ACTIVE_OVERLAYS) {
                                buttonView.isChecked = false
                                GB.toast(
                                    context,
                                    "Up to ${ColmiChartPrefs.MAX_ACTIVE_OVERLAYS} overlays at once to keep chart readable",
                                    Toast.LENGTH_SHORT,
                                    GB.INFO,
                                )
                                return@setOnCheckedChangeListener
                            }
                            selected.add(metric)
                        }
                    } else {
                        selected.remove(metric)
                    }
                }
            }
            row.addView(cb)

            val dot = View(context).apply {
                val sz = (10 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = (8 * dp).toInt() }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColmiChartOverlay.colorForMetric(metric))
                }
            }
            row.addView(dot)

            val label = TextView(context).apply {
                text = if (isSameAsPrimary) {
                    primaryOverlayLabel(metric, rateDraft[metric] == true)
                } else {
                    metric.shortLabel
                }
                textSize = 13.5f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { cb.isChecked = !cb.isChecked }
            }
            if (isSameAsPrimary) {
                primarySelfLabelView = label
            }
            row.addView(label)

            val ovRateBtn = buildRateToggleButton(context, dp, rateDraft[metric] == true) { isRate ->
                if (isSameAsPrimary && isRate == primaryRateDraft) {
                    GB.toast(context, "Overlay stays opposite of Main plot to compare Value vs Rate", Toast.LENGTH_SHORT, GB.INFO)
                } else {
                    rateDraft[metric] = isRate
                }
            }
            if (isSameAsPrimary) {
                primarySelfRateBtn = ovRateBtn
                ovRateBtn.isEnabled = false
                ovRateBtn.alpha = 0.72f
            }
            row.addView(ovRateBtn)

            row.addView(buildStylePickerButton(context, dp, styleDraft[metric] ?: ColmiChartPrefs.LineStyle.DEFAULT) { picked ->
                styleDraft[metric] = picked
            })
            list.addView(row)
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.colmi_chart_overlay_title)
            .setView(root)
            .setNeutralButton("Reset to Off") { _, _ ->
                MaterialAlertDialogBuilder(context)
                    .setTitle("Clear chart overlays?")
                    .setMessage("Turn off active overlays and return this chart to Actual Values.")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("Reset") { _, _ ->
                        ColmiChartPrefs.setPrimaryRateMode(chartKey, false)
                        ColmiChartPrefs.setOverlaysForChart(chartKey, emptyList())
                        onApplied()
                    }
                    .show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                ColmiChartPrefs.setLineStyle(primaryStyleDraft)
                ColmiChartPrefs.setPrimaryRateMode(chartKey, primaryRateDraft)
                for ((m, st) in styleDraft) {
                    ColmiChartPrefs.setOverlayLineStyle(m, st)
                }
                for ((m, isRate) in rateDraft) {
                    ColmiChartPrefs.setOverlayRateMode(m, isRate)
                }
                ColmiChartPrefs.setOverlaysForChart(chartKey, selected)
                onApplied()
            }
            .show()
    }

    private fun primaryOverlayLabel(metric: ColmiChartPrefs.OverlayMetric, overlayIsRate: Boolean): String {
        return if (overlayIsRate) "${metric.shortLabel} (Rate Δ/hr)" else "${metric.shortLabel} (Actual)"
    }

    private fun buildRateToggleButton(
        context: Context,
        dp: Float,
        initialRate: Boolean,
        onToggled: (Boolean) -> Unit,
    ): MaterialButton {
        var current = initialRate
        return MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = if (current) "Rate" else "Val"
            textSize = 11f
            isAllCaps = false
            minimumHeight = (44 * dp).toInt()
            minWidth = (56 * dp).toInt()
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = (4 * dp).toInt() }
            setOnClickListener {
                current = !current
                text = if (current) "Rate" else "Val"
                onToggled(current)
            }
        }
    }

    private fun buildStylePickerButton(
        context: Context,
        dp: Float,
        initial: ColmiChartPrefs.LineStyle,
        onPicked: (ColmiChartPrefs.LineStyle) -> Unit,
    ): MaterialButton {
        return MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "${styleLabel(initial)} v"
            textSize = 11f
            isAllCaps = false
            minimumHeight = (44 * dp).toInt()
            minWidth = (68 * dp).toInt()
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            setOnClickListener { anchor ->
                val menu = PopupMenu(context, anchor)
                val options = listOf(
                    ColmiChartPrefs.LineStyle.DEFAULT to "Auto (default)",
                    ColmiChartPrefs.LineStyle.DOTS_ONLY to "Dots only",
                    ColmiChartPrefs.LineStyle.LINEAR to "Linear (connected lines)",
                    ColmiChartPrefs.LineStyle.POLYNOMIAL to "Poly (smooth curve)",
                )
                options.forEachIndexed { idx, (_, title) ->
                    menu.menu.add(0, idx, idx, title)
                }
                menu.setOnMenuItemClickListener { item ->
                    val chosen = options[item.itemId].first
                    onPicked(chosen)
                    text = "${styleLabel(chosen)} v"
                    true
                }
                menu.show()
            }
        }
    }

    private fun styleLabel(style: ColmiChartPrefs.LineStyle): String {
        return when (style) {
            ColmiChartPrefs.LineStyle.DEFAULT -> "Auto"
            ColmiChartPrefs.LineStyle.DOTS_ONLY -> "Dots"
            ColmiChartPrefs.LineStyle.LINEAR -> "Linear"
            ColmiChartPrefs.LineStyle.POLYNOMIAL -> "Poly"
        }
    }
}
