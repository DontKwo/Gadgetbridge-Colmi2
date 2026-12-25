package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.content.Context
import android.content.Intent
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.AboutUserPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser

/**
 * Displays personalized healthy human reference ranges based on the user's "About you" profile.
 */
object ColmiHealthRangesDialog {

    @JvmStatic
    @JvmOverloads
    fun show(context: Context, focus: ColmiHealthRanges.MetricTopic = ColmiHealthRanges.MetricTopic.ALL) {
        val user = ActivityUser()
        val unit = GBApplication.getPrefs().temperatureUnit
        val profile = ColmiHealthRanges.profileFromUser(user, unit)
        val cards = ColmiHealthRanges.buildCards(profile, focus)

        val body = buildString {
            append("Personalized for profile: Age ${profile.ageYears}, ${profile.heightCm} cm, ${profile.weightKg} kg.\n")
            append("Update your profile in \"About you\" for tailored zones.\n\n")
            for (card in cards) {
                append(card.title).append('\n')
                append("Healthy range: ").append(card.healthyRange).append('\n')
                append(card.guidance).append("\n\n")
            }
            append("Note: Reference ranges are informational wellness guidance only and not medical advice.")
        }

        MaterialAlertDialogBuilder(context)
            .setTitle("Healthy human reference ranges")
            .setMessage(body.trimEnd())
            .setNeutralButton("Edit About You") { _, _ ->
                context.startActivity(Intent(context, AboutUserPreferencesActivity::class.java))
            }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }
}
