package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat
import java.util.concurrent.Executors

/**
 * Automatic Day / 7-Day / 30-Day / All-Data wellness analyzer showing stats at a glance,
 * anomalies vs personal baselines, cross-metric correlations, and actionable suggestions.
 */
class ColmiHealthAnalysisActivity : AbstractGBActivity() {

    private var device: GBDevice? = null
    private var selectedPeriod = ColmiHealthAnalyzer.PeriodWindow.DAY
    private lateinit var contentContainer: LinearLayout
    private lateinit var periodGroup: MaterialButtonToggleGroup

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ColmiHealthAnalysis").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var loadGeneration = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        device = intent.getParcelableCompat(GBDevice.EXTRA_DEVICE)
            ?: GBApplication.app().deviceManager.selectedDevices.firstOrNull()
        title = getString(R.string.colmi_analysis_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        periodGroup = MaterialButtonToggleGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            setPadding(pad, (10 * dp).toInt(), pad, (6 * dp).toInt())
        }
        val periodButtons = HashMap<Int, ColmiHealthAnalyzer.PeriodWindow>()
        for (p in ColmiHealthAnalyzer.PeriodWindow.entries) {
            val btn = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                id = View.generateViewId()
                text = p.label
                textSize = 12.5f
                minimumHeight = (44 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            periodButtons[btn.id] = p
            periodGroup.addView(btn)
            if (p == selectedPeriod) {
                periodGroup.check(btn.id)
            }
        }
        periodGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val p = periodButtons[checkedId] ?: return@addOnButtonCheckedListener
                if (p != selectedPeriod) {
                    selectedPeriod = p
                    loadAsync()
                }
            }
        }
        root.addView(periodGroup)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (6 * dp).toInt(), pad, (24 * dp).toInt())
        }
        scroll.addView(contentContainer)
        root.addView(scroll)
        setContentView(root)

        loadAsync()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun loadAsync() {
        val dev = device
        val gen = ++loadGeneration
        val dp = resources.displayMetrics.density
        contentContainer.removeAllViews()
        contentContainer.addView(TextView(this).apply {
            text = "Analyzing ${selectedPeriod.label.lowercase()} ring metrics..."
            setPadding(0, (16 * dp).toInt(), 0, 0)
        })
        if (dev == null) {
            contentContainer.removeAllViews()
            contentContainer.addView(TextView(this).apply {
                text = "No paired ring found. Pair or select a device on the Devices tab first."
            })
            return
        }
        val period = selectedPeriod
        worker.execute {
            val report = try {
                ColmiHealthAnalyzer.loadReport(this, dev, period)
            } catch (_: Exception) {
                null
            }
            mainHandler.post {
                if (gen != loadGeneration || isDestroyed) return@post
                if (report == null) {
                    contentContainer.removeAllViews()
                    contentContainer.addView(TextView(this).apply {
                        text = "Unable to read local ring database right now."
                    })
                } else {
                    renderReport(report)
                }
            }
        }
    }

    private fun renderReport(report: ColmiHealthAnalyzer.HealthReport) {
        val dp = resources.displayMetrics.density
        val gap = (12 * dp).toInt()
        val pad = (14 * dp).toInt()
        val surfaceColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainer, 0xFF1E1E1E.toInt())
        val secondaryText = MaterialColors.getColor(this, android.R.attr.textColorSecondary, 0xFF9CA3AF.toInt())
        val okColor = ContextCompat.getColor(this, R.color.colmi_status_ok)
        val warnColor = ContextCompat.getColor(this, R.color.colmi_status_warning)

        contentContainer.removeAllViews()

        fun makeCard(): Pair<MaterialCardView, LinearLayout> {
            val card = MaterialCardView(this).apply {
                radius = 14 * dp
                setCardBackgroundColor(surfaceColor)
                strokeWidth = 0
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = gap }
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
            }
            card.addView(inner)
            return card to inner
        }

        val (summaryCard, summaryBox) = makeCard()
        summaryBox.addView(TextView(this).apply {
            text = report.headline
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
        })
        summaryBox.addView(TextView(this).apply {
            text = report.summaryParagraph
            textSize = 13.5f
            setTextColor(secondaryText)
            setPadding(0, (6 * dp).toInt(), 0, 0)
        })
        contentContainer.addView(summaryCard)

        if (report.statsAtGlance.isNotEmpty()) {
            val (statsCard, statsBox) = makeCard()
            statsBox.addView(sectionHeader("STATS AT A GLANCE", secondaryText))
            for (row in report.statsAtGlance) {
                val itemRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt())
                }
                val dot = View(this).apply {
                    val sz = (9 * dp).toInt()
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = (10 * dp).toInt() }
                    background = ContextCompat.getDrawable(this@ColmiHealthAnalysisActivity, android.R.drawable.presence_online)
                    backgroundTintList = ColorStateList.valueOf(
                        if (row.tone == ColmiHealthRanges.StatusTone.IN_RANGE) okColor else warnColor
                    )
                }
                val left = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                left.addView(TextView(this).apply {
                    text = row.label
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                })
                left.addView(TextView(this).apply {
                    text = row.context
                    textSize = 12f
                    setTextColor(secondaryText)
                })
                val rightVal = TextView(this).apply {
                    text = row.value
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                }
                itemRow.addView(dot)
                itemRow.addView(left)
                itemRow.addView(rightVal)
                statsBox.addView(itemRow)
            }
            contentContainer.addView(statsCard)
        }

        val (anomCard, anomBox) = makeCard()
        anomBox.addView(sectionHeader("WHAT LOOKED UNUSUAL", secondaryText))
        if (report.anomalies.isEmpty()) {
            anomBox.addView(TextView(this).apply {
                text = "No unusual spikes, dips, or short-sleep alerts detected in this window."
                textSize = 13.5f
                setPadding(0, (4 * dp).toInt(), 0, 0)
            })
        } else {
            for (item in report.anomalies) {
                anomBox.addView(TextView(this).apply {
                    text = "- $item"
                    textSize = 13.5f
                    setPadding(0, (4 * dp).toInt(), 0, 0)
                })
            }
        }
        contentContainer.addView(anomCard)

        val (corrCard, corrBox) = makeCard()
        corrBox.addView(sectionHeader("ALL-PAIRS CORRELATIONS (VALUES & RATES)", secondaryText))
        if (report.correlations.isEmpty()) {
            corrBox.addView(TextView(this).apply {
                text = if (report.daysWithData < 4) {
                    "Need at least 4 overlapping readings across two metrics or rate series to calculate correlations."
                } else {
                    "No notable Value or Rate-of-Change correlations detected across these metrics yet."
                }
                textSize = 13.5f
                setPadding(0, (4 * dp).toInt(), 0, 0)
            })
        } else {
            var activeFilter: ColmiHealthAnalyzer.CorrelationPairKind? = null
            var showAllRows = false
            var showDetails = false

            val filterScroll = android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, (4 * dp).toInt(), 0, (6 * dp).toInt())
            }
            val filterRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val listBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val filterButtons = LinkedHashMap<ColmiHealthAnalyzer.CorrelationPairKind?, MaterialButton>()

            fun renderCorrelationList() {
                listBox.removeAllViews()
                for ((kindKey, btn) in filterButtons) {
                    btn.alpha = if (kindKey == activeFilter) 1.0f else 0.55f
                }
                val matching = if (activeFilter == null) {
                    report.correlations
                } else {
                    report.correlations.filter { it.pairKind == activeFilter }
                }
                if (matching.isEmpty()) {
                    listBox.addView(TextView(this).apply {
                        text = "No correlations in this category for the selected window."
                        textSize = 13f
                        setTextColor(secondaryText)
                        setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
                    })
                    return
                }
                val visible = if (showAllRows) matching else matching.take(10)
                val detailLines = mutableListOf<String>()
                for (c in visible) {
                    listBox.addView(TextView(this).apply {
                        text = "${c.title}  [${c.scopeLabel} ${c.pairKind.label}]"
                        textSize = 13.5f
                        setTypeface(null, Typeface.BOLD)
                        setPadding(0, (6 * dp).toInt(), 0, 0)
                    })
                    listBox.addView(TextView(this).apply {
                        text = c.interpretation
                        textSize = 13f
                        setTextColor(secondaryText)
                        setPadding(0, (2 * dp).toInt(), 0, (4 * dp).toInt())
                    })
                    if (c.technicalDetails.isNotBlank()) {
                        detailLines.add("${c.title}: ${c.technicalDetails}")
                    }
                }
                val controlsRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, (6 * dp).toInt(), 0, 0)
                }
                if (matching.size > 10) {
                    controlsRow.addView(
                        MaterialButton(
                            this,
                            null,
                            com.google.android.material.R.attr.materialButtonOutlinedStyle,
                        ).apply {
                            text = if (showAllRows) "Show top 10" else "Show all ${matching.size}"
                            textSize = 11.5f
                            minimumHeight = (44 * dp).toInt()
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { marginEnd = (6 * dp).toInt() }
                            setOnClickListener {
                                showAllRows = !showAllRows
                                renderCorrelationList()
                            }
                        }
                    )
                }
                if (detailLines.isNotEmpty()) {
                    val detailsView = TextView(this).apply {
                        text = detailLines.joinToString("\n")
                        textSize = 12f
                        setTextColor(secondaryText)
                        setPadding(0, (6 * dp).toInt(), 0, (4 * dp).toInt())
                        visibility = if (showDetails) View.VISIBLE else View.GONE
                    }
                    controlsRow.addView(
                        MaterialButton(
                            this,
                            null,
                            com.google.android.material.R.attr.materialButtonOutlinedStyle,
                        ).apply {
                            text = if (showDetails) "Hide details" else "More details"
                            textSize = 11.5f
                            minimumHeight = (44 * dp).toInt()
                            setOnClickListener {
                                showDetails = !showDetails
                                detailsView.visibility = if (showDetails) View.VISIBLE else View.GONE
                                text = if (showDetails) "Hide details" else "More details"
                            }
                        }
                    )
                    listBox.addView(controlsRow)
                    listBox.addView(detailsView)
                } else if (controlsRow.childCount > 0) {
                    listBox.addView(controlsRow)
                }
            }

            val filterSpecs = listOf(
                null to "All (${report.correlations.size})",
                ColmiHealthAnalyzer.CorrelationPairKind.VALUE_VS_VALUE to
                    "Val vs Val (${report.correlations.count { it.pairKind == ColmiHealthAnalyzer.CorrelationPairKind.VALUE_VS_VALUE }})",
                ColmiHealthAnalyzer.CorrelationPairKind.VALUE_VS_RATE to
                    "Val vs Rate (${report.correlations.count { it.pairKind == ColmiHealthAnalyzer.CorrelationPairKind.VALUE_VS_RATE }})",
                ColmiHealthAnalyzer.CorrelationPairKind.RATE_VS_RATE to
                    "Rate vs Rate (${report.correlations.count { it.pairKind == ColmiHealthAnalyzer.CorrelationPairKind.RATE_VS_RATE }})",
            )
            for ((kindKey, label) in filterSpecs) {
                val btn = MaterialButton(
                    this,
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle,
                ).apply {
                    text = label
                    textSize = 11f
                    isAllCaps = false
                    minimumHeight = (44 * dp).toInt()
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = (6 * dp).toInt() }
                    setOnClickListener {
                        activeFilter = kindKey
                        showAllRows = false
                        renderCorrelationList()
                    }
                }
                filterButtons[kindKey] = btn
                filterRow.addView(btn)
            }
            filterScroll.addView(filterRow)
            corrBox.addView(filterScroll)
            corrBox.addView(listBox)
            renderCorrelationList()
        }
        contentContainer.addView(corrCard)

        val (sugCard, sugBox) = makeCard()
        sugBox.addView(sectionHeader("SUGGESTED NEXT STEPS", secondaryText))
        for (s in report.suggestions) {
            sugBox.addView(TextView(this).apply {
                text = "- $s"
                textSize = 13.5f
                setPadding(0, (4 * dp).toInt(), 0, 0)
            })
        }
        sugBox.addView(TextView(this).apply {
            text = "Informational wellness summary from your ring logs (not medical advice)."
            textSize = 11.5f
            setTextColor(secondaryText)
            setPadding(0, (10 * dp).toInt(), 0, 0)
        })
        contentContainer.addView(sugCard)
    }

    private fun sectionHeader(title: String, color: Int): TextView {
        val dp = resources.displayMetrics.density
        return TextView(this).apply {
            text = title
            textSize = 11.5f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(color)
            setPadding(0, 0, 0, (4 * dp).toInt())
        }
    }
}
