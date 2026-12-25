package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.GB

/**
 * Multi-overlay picker allowing up to [ColmiChartPrefs.MAX_ACTIVE_OVERLAYS] correlated metrics
 * per chart tab, with an independent line style selector (Default / Dots / Linear / Poly) per metric.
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
            text = "Pick up to ${ColmiChartPrefs.MAX_ACTIVE_OVERLAYS} metrics to correlate on this chart, and tap Style to pick dots or curve per metric."
            textSize = 12.5f
            alpha = 0.8f
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        list.addView(subtitle)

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

            val styleBtn = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = styleLabel(styleDraft[metric] ?: ColmiChartPrefs.LineStyle.DEFAULT)
                textSize = 11.5f
                minimumHeight = (36 * dp).toInt()
                setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
                setOnClickListener {
                    val cur = styleDraft[metric] ?: ColmiChartPrefs.LineStyle.DEFAULT
                    val next = nextStyle(cur)
                    styleDraft[metric] = next
                    text = styleLabel(next)
                }
            }
            row.addView(styleBtn)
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
                for ((m, st) in styleDraft) {
                    ColmiChartPrefs.setOverlayLineStyle(m, st)
                }
                ColmiChartPrefs.setOverlaysForChart(chartKey, selected)
                onApplied()
            }
            .show()
    }

    private fun nextStyle(cur: ColmiChartPrefs.LineStyle): ColmiChartPrefs.LineStyle {
        return when (cur) {
            ColmiChartPrefs.LineStyle.DEFAULT -> ColmiChartPrefs.LineStyle.DOTS_ONLY
            ColmiChartPrefs.LineStyle.DOTS_ONLY -> ColmiChartPrefs.LineStyle.LINEAR
            ColmiChartPrefs.LineStyle.LINEAR -> ColmiChartPrefs.LineStyle.POLYNOMIAL
            ColmiChartPrefs.LineStyle.POLYNOMIAL -> ColmiChartPrefs.LineStyle.DEFAULT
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
