package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AboutUserPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHeartRateSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHrvValueSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiSpo2SampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiStressSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiTemperatureSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiHealthAlertEvaluator
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.samples.ColmiSleepSessionProvider
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureUnit
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Clean single-metric Material 3 bottom sheet displaying the user's live current & 7-day average
 * readings right above the personalized healthy human range bar.
 */
object ColmiHealthRangesDialog {

    private data class LiveReading(
        val currentText: String,
        val currentSubtitle: String,
        val avgText: String,
        val avgLabel: String,
        val markerValue: Double?,
    )

    @JvmStatic
    @JvmOverloads
    fun show(
        context: Context,
        focus: ColmiHealthRanges.MetricTopic = ColmiHealthRanges.MetricTopic.ALL,
        device: GBDevice? = null,
    ) {
        val resolvedDevice = device ?: findPrimaryDevice()
        val user = ActivityUser()
        val unit = GBApplication.getPrefs().temperatureUnit
        val profile = ColmiHealthRanges.profileFromUser(user, unit)
        val initialTopic = if (focus == ColmiHealthRanges.MetricTopic.ALL) {
            ColmiHealthRanges.MetricTopic.HEART_RATE
        } else {
            focus
        }

        val dp = context.resources.displayMetrics.density
        val pad = (20 * dp).toInt()
        val sheet = BottomSheetDialog(context)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * dp).toInt(), pad, pad)
        }

        // Drag handle pill
        val handle = View(context).apply {
            layoutParams = LinearLayout.LayoutParams((36 * dp).toInt(), (4 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (14 * dp).toInt()
            }
            background = GradientDrawable().apply {
                cornerRadius = 2 * dp
                setColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOutlineVariant, Color.GRAY))
            }
        }
        root.addView(handle)

        val contentContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun renderTopic(topic: ColmiHealthRanges.MetricTopic) {
            contentContainer.removeAllViews()
            val cardModel = ColmiHealthRanges.buildCards(profile, topic).first()
            val live = loadLiveReading(resolvedDevice, topic, profile)
            val (statusLabel, statusTone) = ColmiHealthRanges.evaluateStatus(cardModel, live.markerValue)

            val surfaceColor = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, Color.WHITE)
            val surfaceVariant = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceVariant, Color.LTGRAY)
            val onSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
            val onSurfaceMuted = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY)
            val outline = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOutlineVariant, Color.GRAY)

            // Title + status pill row
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = (12 * dp).toInt() }
            }
            val titleView = TextView(context).apply {
                text = cardModel.title
                textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setTextColor(onSurface)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val (pillBg, pillFg) = when (statusTone) {
                ColmiHealthRanges.StatusTone.IN_RANGE ->
                    ContextCompat.getColor(context, R.color.colmi_status_ok_tint) to
                        ContextCompat.getColor(context, R.color.colmi_status_ok)
                ColmiHealthRanges.StatusTone.ATTENTION ->
                    ContextCompat.getColor(context, R.color.colmi_status_warning_tint) to
                        ContextCompat.getColor(context, R.color.colmi_status_warning)
                ColmiHealthRanges.StatusTone.NEUTRAL -> surfaceVariant to onSurfaceMuted
            }
            val statusPill = TextView(context).apply {
                text = statusLabel
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(pillFg)
                setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 999 * dp
                    setColor(pillBg)
                }
            }
            headerRow.addView(titleView)
            headerRow.addView(statusPill)
            contentContainer.addView(headerRow)

            // Live Current & 7-day Avg cards
            val statsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = (12 * dp).toInt() }
            }
            statsRow.addView(
                buildStatTile(
                    context = context,
                    dp = dp,
                    label = live.currentSubtitle,
                    value = live.currentText,
                    bgColor = surfaceVariant,
                    fgColor = onSurface,
                    mutedColor = onSurfaceMuted,
                ),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (8 * dp).toInt()
                },
            )
            statsRow.addView(
                buildStatTile(
                    context = context,
                    dp = dp,
                    label = live.avgLabel,
                    value = live.avgText,
                    bgColor = surfaceVariant,
                    fgColor = onSurface,
                    mutedColor = onSurfaceMuted,
                ),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            contentContainer.addView(statsRow)

            // Healthy range card + visual bar
            val rangeCard = MaterialCardView(context).apply {
                radius = 16 * dp
                strokeWidth = (1 * dp).toInt()
                strokeColor = outline
                setCardBackgroundColor(surfaceColor)
                cardElevation = 0f
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = (14 * dp).toInt() }
            }
            val rangeInner = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * dp).toInt(), (14 * dp).toInt(), (14 * dp).toInt(), (14 * dp).toInt())
            }
            rangeInner.addView(TextView(context).apply {
                text = "HEALTHY HUMAN RANGE"
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.06f
                setTextColor(onSurfaceMuted)
            })
            rangeInner.addView(TextView(context).apply {
                text = cardModel.healthyRange
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(onSurface)
                setPadding(0, (4 * dp).toInt(), 0, (10 * dp).toInt())
            })
            rangeInner.addView(
                RangeBarView(
                    context = context,
                    scaleMin = cardModel.scaleMin,
                    scaleMax = cardModel.scaleMax,
                    refMin = cardModel.refMin,
                    refMax = cardModel.refMax,
                    marker = live.markerValue,
                    markerColor = pillFg,
                    trackColor = surfaceVariant,
                    labelColor = onSurfaceMuted,
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (38 * dp).toInt(),
                    ).apply { bottomMargin = (6 * dp).toInt() }
                },
            )
            rangeInner.addView(TextView(context).apply {
                text = cardModel.guidance
                textSize = 13f
                setTextColor(onSurfaceMuted)
            })
            rangeCard.addView(rangeInner)
            contentContainer.addView(rangeCard)

            contentContainer.addView(TextView(context).apply {
                text = "Informational wellness guide for age ${profile.ageYears} (not medical advice)."
                textSize = 11.5f
                setTextColor(onSurfaceMuted)
                setPadding(0, 0, 0, (10 * dp).toInt())
            })
        }

        // Only show metric picker chips when launched globally (Dashboard 3-dot menu)
        if (focus == ColmiHealthRanges.MetricTopic.ALL) {
            val chipScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = (12 * dp).toInt() }
            }
            val chipGroup = ChipGroup(context).apply {
                isSingleSelection = true
                isSelectionRequired = true
            }
            val topics = listOf(
                ColmiHealthRanges.MetricTopic.HEART_RATE to "HR",
                ColmiHealthRanges.MetricTopic.SPO2 to "SpO2",
                ColmiHealthRanges.MetricTopic.TEMPERATURE to "Temp",
                ColmiHealthRanges.MetricTopic.HRV to "HRV",
                ColmiHealthRanges.MetricTopic.STRESS to "Stress",
                ColmiHealthRanges.MetricTopic.SLEEP to "Sleep",
                ColmiHealthRanges.MetricTopic.STEPS to "Steps",
            )
            for ((topic, shortLabel) in topics) {
                val chip = Chip(context).apply {
                    text = shortLabel
                    isCheckable = true
                    isChecked = topic == initialTopic
                    setOnClickListener { renderTopic(topic) }
                }
                chipGroup.addView(chip)
            }
            chipScroll.addView(chipGroup)
            root.addView(chipScroll)
        }

        root.addView(contentContainer)
        renderTopic(initialTopic)

        // Compact footer buttons
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val aboutBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "About You"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
            setOnClickListener {
                sheet.dismiss()
                context.startActivity(Intent(context, AboutUserPreferencesActivity::class.java))
            }
        }
        val doneBtn = MaterialButton(context).apply {
            text = context.getString(android.R.string.ok)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { sheet.dismiss() }
        }
        footer.addView(aboutBtn)
        footer.addView(doneBtn)
        root.addView(footer)

        sheet.setContentView(root)
        sheet.show()
    }

    private fun buildStatTile(
        context: Context,
        dp: Float,
        label: String,
        value: String,
        bgColor: Int,
        fgColor: Int,
        mutedColor: Int,
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 14 * dp
                setColor(bgColor)
            }
            addView(TextView(context).apply {
                text = label
                textSize = 12f
                setTextColor(mutedColor)
                maxLines = 1
            })
            addView(TextView(context).apply {
                text = value
                textSize = 22f
                setTypeface(null, Typeface.BOLD)
                setTextColor(fgColor)
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
        }
    }

    private class RangeBarView(
        context: Context,
        private val scaleMin: Double,
        private val scaleMax: Double,
        private val refMin: Double,
        private val refMax: Double,
        private val marker: Double?,
        private val markerColor: Int,
        private val trackColor: Int,
        private val labelColor: Int,
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val zoneColor = ContextCompat.getColor(context, R.color.colmi_range_zone)
        private val zoneEdgeColor = ContextCompat.getColor(context, R.color.colmi_status_ok)

        private fun formatBound(v: Double): String {
            return if (kotlin.math.abs(v - v.roundToInt()) < 0.05) {
                v.roundToInt().toString()
            } else {
                String.format(Locale.US, "%.1f", v)
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val dp = resources.displayMetrics.density
            val hPad = 14 * dp
            val trackH = 8 * dp
            val cy = 12 * dp
            val w = (width - hPad * 2).coerceAtLeast(1f)
            val span = (scaleMax - scaleMin).coerceAtLeast(1e-6)

            fun xFor(v: Double): Float {
                val frac = ((v - scaleMin) / span).coerceIn(0.0, 1.0).toFloat()
                return hPad + frac * w
            }

            // Full track
            paint.style = Paint.Style.FILL
            paint.color = trackColor
            rect.set(hPad, cy - trackH / 2f, hPad + w, cy + trackH / 2f)
            canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, paint)

            // Healthy zone highlight
            val zLeft = xFor(refMin)
            val zRight = xFor(refMax)
            paint.color = zoneColor
            rect.set(zLeft, cy - trackH / 2f, zRight, cy + trackH / 2f)
            canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, paint)

            paint.color = zoneEdgeColor
            paint.strokeWidth = 1.5f * dp
            canvas.drawLine(zLeft, cy - 6 * dp, zLeft, cy + 6 * dp, paint)
            canvas.drawLine(zRight, cy - 6 * dp, zRight, cy + 6 * dp, paint)

            // Boundary tick labels below the healthy zone edges
            labelPaint.color = labelColor
            labelPaint.textSize = 10.5f * dp
            labelPaint.textAlign = Paint.Align.CENTER
            val labelY = cy + 19 * dp
            val minLbl = formatBound(refMin)
            val maxLbl = formatBound(refMax)
            val leftX = zLeft.coerceIn(hPad + 8 * dp, width - hPad - 24 * dp)
            val rightX = zRight.coerceIn(leftX + 22 * dp, width - hPad - 8 * dp)
            canvas.drawText(minLbl, leftX, labelY, labelPaint)
            canvas.drawText(maxLbl, rightX, labelY, labelPaint)

            // Marker dot for current/active reading
            if (marker != null) {
                val mx = xFor(marker)
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                canvas.drawCircle(mx, cy, 7 * dp, paint)
                paint.color = markerColor
                canvas.drawCircle(mx, cy, 5.2f * dp, paint)
            }
        }
    }

    private fun findPrimaryDevice(): GBDevice? {
        return try {
            val devices = GBApplication.app().deviceManager.devices
            devices.firstOrNull { it.isInitialized } ?: devices.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun formatRelativeAge(tsMs: Long, nowMs: Long): String {
        return DateUtils.getRelativeTimeSpanString(
            tsMs,
            nowMs,
            DateUtils.MINUTE_IN_MILLIS,
            DateUtils.FORMAT_ABBREV_RELATIVE,
        ).toString()
    }

    private fun loadLiveReading(
        device: GBDevice?,
        topic: ColmiHealthRanges.MetricTopic,
        profile: ColmiHealthRanges.ProfileContext,
    ): LiveReading {
        val empty = LiveReading("--", "Current", "--", "7-day Avg", null)
        if (device == null) return empty
        val now = System.currentTimeMillis()
        val weekStart = now - 7L * 24 * 60 * 60 * 1000L

        return try {
            GBApplication.acquireDB().use { db ->
                val session = db.daoSession
                val coordinator = device.deviceCoordinator

                when (topic) {
                    ColmiHealthRanges.MetricTopic.HEART_RATE -> {
                        val samples = ColmiHeartRateSampleProvider(device, session)
                            .getAllSamples(weekStart, now)
                            .filter { ColmiHealthAlertEvaluator.isValidHeartRate(it.heartRate) }
                        val latest = samples.maxByOrNull { it.timestamp }
                        val avg = samples.takeIf { it.isNotEmpty() }?.map { it.heartRate }?.average()
                        LiveReading(
                            currentText = latest?.let { "${it.heartRate} bpm" } ?: "--",
                            currentSubtitle = latest?.let { "Current · ${formatRelativeAge(it.timestamp, now)}" } ?: "Current",
                            avgText = avg?.let { "${it.roundToInt()} bpm" } ?: "--",
                            avgLabel = "7-day Avg",
                            markerValue = latest?.heartRate?.toDouble(),
                        )
                    }

                    ColmiHealthRanges.MetricTopic.SPO2 -> {
                        val samples = (coordinator.getSpo2SampleProvider(device, session)
                            ?: ColmiSpo2SampleProvider(device, session))
                            .getAllSamples(weekStart, now)
                            .filter { ColmiHealthAlertEvaluator.isValidSpo2(it.spo2) }
                        val latest = samples.maxByOrNull { it.timestamp }
                        val avg = samples.takeIf { it.isNotEmpty() }?.map { it.spo2 }?.average()
                        LiveReading(
                            currentText = latest?.let { "${it.spo2}%" } ?: "--",
                            currentSubtitle = latest?.let { "Current · ${formatRelativeAge(it.timestamp, now)}" } ?: "Current",
                            avgText = avg?.let { "${it.roundToInt()}%" } ?: "--",
                            avgLabel = "7-day Avg",
                            markerValue = latest?.spo2?.toDouble(),
                        )
                    }

                    ColmiHealthRanges.MetricTopic.TEMPERATURE -> {
                        val isF = profile.temperatureUnit == TemperatureUnit.FAHRENHEIT
                        fun fmt(c: Double): String {
                            val v = if (isF) c * 9.0 / 5.0 + 32.0 else c
                            return String.format(Locale.US, "%.1f %s", v, if (isF) "°F" else "°C")
                        }
                        val samples = (coordinator.getTemperatureSampleProvider(device, session)
                            ?: ColmiTemperatureSampleProvider(device, session))
                            .getAllSamples(weekStart, now)
                            .filter { ColmiHealthAlertEvaluator.isValidTemperatureC(it.temperature) }
                        val latest = samples.maxByOrNull { it.timestamp }
                        val avgC = samples.takeIf { it.isNotEmpty() }?.map { it.temperature.toDouble() }?.average()
                        val latestDisplay = latest?.let {
                            val c = it.temperature.toDouble()
                            if (isF) c * 9.0 / 5.0 + 32.0 else c
                        }
                        LiveReading(
                            currentText = latest?.let { fmt(it.temperature.toDouble()) } ?: "--",
                            currentSubtitle = latest?.let { "Current · ${formatRelativeAge(it.timestamp, now)}" } ?: "Current",
                            avgText = avgC?.let(::fmt) ?: "--",
                            avgLabel = "7-day Avg",
                            markerValue = latestDisplay,
                        )
                    }

                    ColmiHealthRanges.MetricTopic.HRV -> {
                        val samples = ColmiHrvValueSampleProvider(device, session)
                            .getAllSamples(weekStart, now)
                            .filter { it.value > 0 }
                        val latest = samples.maxByOrNull { it.timestamp }
                        val avg = samples.takeIf { it.isNotEmpty() }?.map { it.value.toDouble() }?.average()
                        LiveReading(
                            currentText = latest?.let { "${it.value} ms" } ?: "--",
                            currentSubtitle = latest?.let { "Current · ${formatRelativeAge(it.timestamp, now)}" } ?: "Current",
                            avgText = avg?.let { "${it.roundToInt()} ms" } ?: "--",
                            avgLabel = "7-day Avg",
                            markerValue = latest?.value?.toDouble(),
                        )
                    }

                    ColmiHealthRanges.MetricTopic.STRESS -> {
                        val samples = (coordinator.getStressSampleProvider(device, session)
                            ?: ColmiStressSampleProvider(device, session))
                            .getAllSamples(weekStart, now)
                            .filter { it.stress in 1..99 }
                        val latest = samples.maxByOrNull { it.timestamp }
                        val avg = samples.takeIf { it.isNotEmpty() }?.map { it.stress.toDouble() }?.average()
                        LiveReading(
                            currentText = latest?.let { "${it.stress}" } ?: "--",
                            currentSubtitle = latest?.let { "Current · ${formatRelativeAge(it.timestamp, now)}" } ?: "Current",
                            avgText = avg?.let { "${it.roundToInt()}" } ?: "--",
                            avgLabel = "7-day Avg",
                            markerValue = latest?.stress?.toDouble(),
                        )
                    }

                    ColmiHealthRanges.MetricTopic.SLEEP -> {
                        val tsTo = (now / 1000L).toInt()
                        val tsFrom = (weekStart / 1000L).toInt()
                        val sessions = ColmiSleepSessionProvider(device, session).getSleepSessions(tsFrom, tsTo)
                        val latest = sessions.lastOrNull()
                        val avgMin = sessions.takeIf { it.isNotEmpty() }
                            ?.map { ((it.endTime - it.startTime) / 60_000L).toDouble() }
                            ?.average()
                        fun fmtDur(mins: Double): String {
                            val totalM = mins.roundToInt().coerceAtLeast(0)
                            return "${totalM / 60}h ${totalM % 60}m"
                        }
                        val latestMin = latest?.let { (it.endTime - it.startTime) / 60_000.0 }
                        LiveReading(
                            currentText = latestMin?.let(::fmtDur) ?: "--",
                            currentSubtitle = "Latest Sleep",
                            avgText = avgMin?.let(::fmtDur) ?: "--",
                            avgLabel = "7-day Avg",
                            markerValue = latestMin?.div(60.0),
                        )
                    }

                    ColmiHealthRanges.MetricTopic.STEPS,
                    ColmiHealthRanges.MetricTopic.ALL -> {
                        val provider = coordinator.getSampleProvider(device, session)
                        val todayStart = (DateTimeUtils.dayStart(Date(now)).time / 1000L).toInt()
                        val tsNow = (now / 1000L).toInt()
                        val todaySamples = provider?.getAllActivitySamples(todayStart, tsNow).orEmpty()
                        val todaySteps = todaySamples.sumOf { it.steps.coerceAtLeast(0) }
                        val weekSamples = provider?.getAllActivitySamples((weekStart / 1000L).toInt(), tsNow).orEmpty()
                        val byDay = weekSamples.groupBy { it.timestamp / 86400 }
                            .values
                            .map { list -> list.sumOf { it.steps.coerceAtLeast(0) } }
                            .filter { it > 0 }
                        val avgSteps = byDay.takeIf { it.isNotEmpty() }?.average()
                        LiveReading(
                            currentText = if (todaySamples.isNotEmpty()) String.format(Locale.US, "%,d", todaySteps) else "--",
                            currentSubtitle = "Today",
                            avgText = avgSteps?.let { String.format(Locale.US, "%,d", it.roundToInt()) } ?: "--",
                            avgLabel = "7-day Daily Avg",
                            markerValue = if (todaySamples.isNotEmpty()) todaySteps.toDouble() else null,
                        )
                    }
                }
            }
        } catch (_: Exception) {
            empty
        }
    }
}
