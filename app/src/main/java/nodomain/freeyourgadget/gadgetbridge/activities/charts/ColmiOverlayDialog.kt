package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.content.Context
import android.graphics.Color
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
 * per chart tab, with an independent line style selector (Auto / Dots / Linear / Poly) per plot.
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
            it != ColmiChartPrefs.OverlayMetric.NONE && it != primaryMetric
        }
        val selected = ColmiChartPrefs.getOverlaysForChart(context, chartKey).toMutableList()
        var primaryStyleDraft = ColmiChartPrefs.getLineStyle(context)
        val styleDraft = HashMap<ColmiChartPrefs.OverlayMetric, ColmiChartPrefs.LineStyle>()
        for (m in candidates) {
            styleDraft[m] = ColmiChartPrefs.getOverlayLineStyle(context, m)
        }

        val root = ScrollView(context)
        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
        }
        root.addView(list)

        val subtitle = TextView(context).apply {
            text = "Pick up to ${ColmiChartPrefs.MAX_ACTIVE_OVERLAYS} metrics to correlate, and tap any style pill to pick Dots, Linear, or Poly for each plot."
            textSize = 12.5f
            alpha = 0.8f
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        list.addView(subtitle)

        if (primaryMetric != null) {
            val mainRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (4 * dp).toInt(), 0, (8 * dp).toInt())
            }
            mainRow.addView(TextView(context).apply {
                text = "Main plot: ${primaryMetric.shortLabel}"
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            mainRow.addView(buildStylePickerButton(context, dp, primaryStyleDraft) { picked ->
                primaryStyleDraft = picked
            })
            list.addView(mainRow)
        }

        val checkBoxes = HashMap<ColmiChartPrefs.OverlayMetric, CheckBox>()
        for (metric in candidates) {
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
            checkBoxes[metric] = cb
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
                text = metric.label
                textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { cb.isChecked = !cb.isChecked }
            }
            row.addView(label)

            row.addView(buildStylePickerButton(context, dp, styleDraft[metric] ?: ColmiChartPrefs.LineStyle.DEFAULT) { picked ->
                styleDraft[metric] = picked
            })
            list.addView(row)
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.colmi_chart_overlay_title)
            .setView(root)
            .setNeutralButton("Reset to Off") { _, _ ->
                ColmiChartPrefs.setOverlaysForChart(chartKey, emptyList())
                onApplied()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                ColmiChartPrefs.setLineStyle(primaryStyleDraft)
                for ((m, st) in styleDraft) {
                    ColmiChartPrefs.setOverlayLineStyle(m, st)
                }
                ColmiChartPrefs.setOverlaysForChart(chartKey, selected)
                onApplied()
            }
            .show()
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
            textSize = 11.5f
            isAllCaps = false
            minimumHeight = (44 * dp).toInt()
            minWidth = (76 * dp).toInt()
            setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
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
