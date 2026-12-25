/*  Copyright (C) 2020-2024 Andreas Shimokawa, José Rebelo, Petr Vaněk

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.activities;

import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_ACTIVETIME_MINUTES;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_CALORIES_BURNT;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_DATE_OF_BIRTH;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_DISTANCE_METERS;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GENDER;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GOAL_FAT_BURN_TIME_MINUTES;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GOAL_HYDRATION_ML;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GOAL_STANDING_TIME_HOURS;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GOAL_WEIGHT_KG;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_HEIGHT_CM;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_NAME;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_SLEEP_DURATION_MINUTES;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_STEPS_GOAL;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_STEP_LENGTH_CM;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_WEIGHT_KG;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.NumberPicker;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ColmiHealthRanges;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser;
import nodomain.freeyourgadget.gadgetbridge.model.ColmiPersonalMetrics;
import nodomain.freeyourgadget.gadgetbridge.util.XDatePreference;

import java.util.List;
import java.util.Locale;

public class AboutUserPreferencesActivity extends AbstractSettingsActivityV2 {
    private static final Logger LOG = LoggerFactory.getLogger(AboutUserPreferencesActivity.class);

    @Override
    protected PreferenceFragmentCompat newFragment() {
        return new AboutUserPreferencesFragment();
    }

    public static class AboutUserPreferencesFragment extends AbstractPreferenceFragment {
        @Override
        public void onCreatePreferences(final Bundle savedInstanceState, final String rootKey) {
            setPreferencesFromResource(R.xml.about_user, rootKey);

            final Preference dobPref = findPreference(PREF_USER_DATE_OF_BIRTH);
            if (dobPref instanceof XDatePreference) {
                ((XDatePreference) dobPref).setMonthYearOnly(true);
            }

            final Preference imperialPref = findPreference(ColmiPersonalMetrics.PREF_ABOUT_USE_IMPERIAL);
            if (imperialPref != null) {
                imperialPref.setOnPreferenceChangeListener((preference, newVal) -> {
                    final boolean imperial = Boolean.TRUE.equals(newVal);
                    GBApplication.getPrefs().getPreferences().edit()
                            .putString(SettingsActivity.PREF_UNIT_DISTANCE, imperial ? "imperial" : "metric")
                            .putString(SettingsActivity.PREF_UNIT_TEMPERATURE, imperial ? "fahrenheit" : "celsius")
                            .putString(SettingsActivity.PREF_UNIT_WEIGHT, imperial ? "pound" : "kilogram")
                            .apply();
                    final Intent refreshIntent = new Intent(DeviceManager.ACTION_REFRESH_DEVICELIST);
                    LocalBroadcastManager.getInstance(requireActivity().getApplicationContext()).sendBroadcast(refreshIntent);
                    if (getView() != null) {
                        getView().post(this::refreshAboutSummariesAndRanges);
                    }
                    return true;
                });
            }
            addPreferenceHandlerFor(PREF_USER_NAME, true, false);
            addPreferenceHandlerFor(PREF_USER_DATE_OF_BIRTH, true, false);
            addPreferenceHandlerFor(PREF_USER_GENDER, true, false);
            addPreferenceHandlerFor(PREF_USER_STEPS_GOAL, true, true);
            addPreferenceHandlerFor(PREF_USER_CALORIES_BURNT, true, true);
            addPreferenceHandlerFor(PREF_USER_GOAL_STANDING_TIME_HOURS, true, true);
            addPreferenceHandlerFor(PREF_USER_GOAL_FAT_BURN_TIME_MINUTES, true, true);
            addPreferenceHandlerFor(PREF_USER_GOAL_HYDRATION_ML, true, true);
            addPreferenceHandlerFor(PREF_USER_SLEEP_DURATION_MINUTES, false, true);

            bindHeightPreference();
            bindWeightPreference(PREF_USER_WEIGHT_KG, R.string.colmi_about_weight_title, true);
            bindWeightPreference(PREF_USER_GOAL_WEIGHT_KG, R.string.colmi_about_goal_weight_title, true);
            bindStepLengthPreference();
            bindDistanceGoalPreference();

            setInputTypeFor(PREF_USER_STEPS_GOAL, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_GOAL_STANDING_TIME_HOURS, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_GOAL_FAT_BURN_TIME_MINUTES, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_GOAL_HYDRATION_ML, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_SLEEP_DURATION_MINUTES, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_CALORIES_BURNT, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_ACTIVETIME_MINUTES, InputType.TYPE_CLASS_NUMBER);

            refreshAboutSummariesAndRanges();
        }

        @Override
        public void onResume() {
            super.onResume();
            refreshAboutSummariesAndRanges();
        }

        private boolean useImperial() {
            return GBApplication.getPrefs().getBoolean(ColmiPersonalMetrics.PREF_ABOUT_USE_IMPERIAL, true);
        }

        private void notifyProfileChanged(final String prefKey, final boolean sendToDevice, final boolean refreshDeviceList) {
            if (sendToDevice) {
                GBApplication.deviceService().onSendConfiguration(prefKey);
            }
            if (refreshDeviceList) {
                final Intent refreshIntent = new Intent(DeviceManager.ACTION_REFRESH_DEVICELIST);
                LocalBroadcastManager.getInstance(requireActivity().getApplicationContext()).sendBroadcast(refreshIntent);
            }
            refreshAboutSummariesAndRanges();
        }

        private void bindHeightPreference() {
            final Preference pref = findPreference(PREF_USER_HEIGHT_CM);
            if (pref == null) return;
            pref.setOnPreferenceClickListener(p -> {
                final ActivityUser user = new ActivityUser();
                final SharedPreferences sp = GBApplication.getPrefs().getPreferences();
                if (useImperial()) {
                    final ColmiPersonalMetrics.FeetInches fi = ColmiPersonalMetrics.cmToFeetInches(user.getHeightCm());
                    final LinearLayout row = new LinearLayout(requireContext());
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER);
                    row.setPadding(32, 32, 32, 16);
                    final NumberPicker ftPicker = new NumberPicker(requireContext());
                    ftPicker.setMinValue(3);
                    ftPicker.setMaxValue(8);
                    ftPicker.setValue(Math.max(3, Math.min(8, fi.getFeet())));
                    final NumberPicker inPicker = new NumberPicker(requireContext());
                    inPicker.setMinValue(0);
                    inPicker.setMaxValue(11);
                    inPicker.setValue(Math.max(0, Math.min(11, fi.getInches())));
                    row.addView(ftPicker);
                    final android.widget.TextView ftLbl = new android.widget.TextView(requireContext());
                    ftLbl.setText(" ft   ");
                    row.addView(ftLbl);
                    row.addView(inPicker);
                    final android.widget.TextView inLbl = new android.widget.TextView(requireContext());
                    inLbl.setText(" in");
                    row.addView(inLbl);
                    new MaterialAlertDialogBuilder(requireContext())
                            .setTitle(R.string.colmi_about_height_title)
                            .setView(row)
                            .setPositiveButton(android.R.string.ok, (d, w) -> {
                                final int cm = ColmiPersonalMetrics.feetInchesToCm(ftPicker.getValue(), inPicker.getValue());
                                sp.edit().putString(PREF_USER_HEIGHT_CM, String.valueOf(cm)).apply();
                                notifyProfileChanged(PREF_USER_HEIGHT_CM, true, true);
                            })
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                } else {
                    showNumericInputDialog(
                            getString(R.string.colmi_about_height_title) + " (cm)",
                            String.valueOf(user.getHeightCm()),
                            InputType.TYPE_CLASS_NUMBER,
                            val -> {
                                final int cm = Integer.parseInt(val.trim());
                                sp.edit().putString(PREF_USER_HEIGHT_CM, String.valueOf(Math.max(60, Math.min(260, cm)))).apply();
                                notifyProfileChanged(PREF_USER_HEIGHT_CM, true, true);
                            }
                    );
                }
                return true;
            });
        }

        private void bindWeightPreference(final String key, final int titleRes, final boolean sendToDevice) {
            final Preference pref = findPreference(key);
            if (pref == null) return;
            pref.setOnPreferenceClickListener(p -> {
                final ActivityUser user = new ActivityUser();
                final SharedPreferences sp = GBApplication.getPrefs().getPreferences();
                final int kgVal = PREF_USER_WEIGHT_KG.equals(key)
                        ? user.getWeightKg()
                        : GBApplication.getPrefs().getInt(key, ActivityUser.defaultUserGoalWeightKg);
                final boolean imperial = useImperial();
                final String lbsCacheKey = key + "_lbs_display";
                final int defaultShown = imperial
                        ? (sp.contains(lbsCacheKey) ? sp.getInt(lbsCacheKey, ColmiPersonalMetrics.kgToLbs(kgVal)) : ColmiPersonalMetrics.kgToLbs(kgVal))
                        : kgVal;
                showNumericInputDialog(
                        getString(titleRes) + (imperial ? " (lbs)" : " (kg)"),
                        String.valueOf(defaultShown),
                        InputType.TYPE_CLASS_NUMBER,
                        val -> {
                            final int num = Integer.parseInt(val.trim());
                            if (imperial) {
                                final int lbs = Math.max(30, Math.min(800, num));
                                final int kg = ColmiPersonalMetrics.lbsToKg(lbs);
                                sp.edit()
                                        .putInt(lbsCacheKey, lbs)
                                        .putString(key, String.valueOf(kg))
                                        .apply();
                            } else {
                                final int kg = Math.max(15, Math.min(350, num));
                                sp.edit()
                                        .remove(lbsCacheKey)
                                        .putString(key, String.valueOf(kg))
                                        .apply();
                            }
                            notifyProfileChanged(key, sendToDevice, true);
                        }
                );
                return true;
            });
        }

        private void bindStepLengthPreference() {
            final Preference pref = findPreference(PREF_USER_STEP_LENGTH_CM);
            if (pref == null) return;
            pref.setOnPreferenceClickListener(p -> {
                final ActivityUser user = new ActivityUser();
                final SharedPreferences sp = GBApplication.getPrefs().getPreferences();
                final boolean imperial = useImperial();
                final int autoCm = ColmiPersonalMetrics.estimateDefaultStepLengthCm(
                        user.getHeightCm(), user.getWeightKg(), user.getGender(), user.getAge()
                );
                final int currentCm = user.getStepLengthCm();
                final String initVal = imperial
                        ? String.format(Locale.US, "%.1f", ColmiPersonalMetrics.cmToInches(currentCm))
                        : String.valueOf(currentCm);
                final EditText input = new EditText(requireContext());
                input.setInputType(imperial
                        ? (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL)
                        : InputType.TYPE_CLASS_NUMBER);
                input.setText(initVal);
                final String autoLabel = imperial
                        ? String.format(Locale.US, "%.1f in (%d cm)", ColmiPersonalMetrics.cmToInches(autoCm), autoCm)
                        : String.format(Locale.US, "%d cm", autoCm);
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(getString(R.string.colmi_about_step_length_title) + (imperial ? " (in)" : " (cm)"))
                        .setMessage("Auto default from your profile: " + autoLabel + ". Leave or tap Use Auto Default to follow your profile.")
                        .setView(wrapDialogInput(input))
                        .setNeutralButton(R.string.colmi_about_step_length_auto, (d, w) -> {
                            sp.edit().putString(PREF_USER_STEP_LENGTH_CM, "0").apply();
                            notifyProfileChanged(PREF_USER_STEP_LENGTH_CM, false, true);
                        })
                        .setPositiveButton(android.R.string.ok, (d, w) -> {
                            final String raw = input.getText() != null ? input.getText().toString().trim() : "";
                            if (raw.isEmpty()) {
                                sp.edit().putString(PREF_USER_STEP_LENGTH_CM, "0").apply();
                            } else {
                                try {
                                    final int cm = imperial
                                            ? ColmiPersonalMetrics.inchesToCm(Double.parseDouble(raw))
                                            : Integer.parseInt(raw);
                                    sp.edit().putString(PREF_USER_STEP_LENGTH_CM, String.valueOf(Math.max(30, Math.min(130, cm)))).apply();
                                } catch (NumberFormatException e) {
                                    LOG.debug("Ignoring non-numeric step length input", e);
                                }
                            }
                            notifyProfileChanged(PREF_USER_STEP_LENGTH_CM, false, true);
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                return true;
            });
        }

        private void bindDistanceGoalPreference() {
            final Preference pref = findPreference(PREF_USER_DISTANCE_METERS);
            if (pref == null) return;
            pref.setOnPreferenceClickListener(p -> {
                final ActivityUser user = new ActivityUser();
                final SharedPreferences sp = GBApplication.getPrefs().getPreferences();
                final boolean imperial = useImperial();
                final int meters = user.getDistanceGoalMeters();
                final String initial = imperial
                        ? String.format(Locale.US, "%.1f", ColmiPersonalMetrics.metersToMiles(meters))
                        : String.valueOf(meters);
                showNumericInputDialog(
                        getString(R.string.colmi_about_distance_goal_title) + (imperial ? " (mi)" : " (m)"),
                        initial,
                        imperial ? (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL) : InputType.TYPE_CLASS_NUMBER,
                        val -> {
                            final int newMeters = imperial
                                    ? ColmiPersonalMetrics.milesToMeters(Double.parseDouble(val.trim()))
                                    : Integer.parseInt(val.trim());
                            sp.edit().putString(PREF_USER_DISTANCE_METERS, String.valueOf(Math.max(100, Math.min(100000, newMeters)))).apply();
                            notifyProfileChanged(PREF_USER_DISTANCE_METERS, false, true);
                        }
                );
                return true;
            });
        }

        private android.view.View wrapDialogInput(final EditText input) {
            final LinearLayout box = new LinearLayout(requireContext());
            box.setPadding(48, 20, 48, 8);
            box.addView(input, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            ));
            return box;
        }

        private void showNumericInputDialog(
                final String title,
                final String initialText,
                final int inputType,
                final java.util.function.Consumer<String> onValid
        ) {
            final EditText input = new EditText(requireContext());
            input.setInputType(inputType);
            input.setText(initialText);
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(title)
                    .setView(wrapDialogInput(input))
                    .setPositiveButton(android.R.string.ok, (d, w) -> {
                        final String raw = input.getText() != null ? input.getText().toString().trim() : "";
                        if (!raw.isEmpty()) {
                            try {
                                onValid.accept(raw);
                            } catch (NumberFormatException e) {
                                LOG.debug("Ignoring non-numeric profile input", e);
                            }
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        }

        private void refreshAboutSummariesAndRanges() {
            final ActivityUser user = new ActivityUser();
            final boolean imperial = useImperial();
            final SharedPreferences sp = GBApplication.getPrefs().getPreferences();

            final Preference heightPref = findPreference(PREF_USER_HEIGHT_CM);
            if (heightPref != null) {
                final int cm = user.getHeightCm();
                if (imperial) {
                    final ColmiPersonalMetrics.FeetInches fi = ColmiPersonalMetrics.cmToFeetInches(cm);
                    heightPref.setSummary(String.format(Locale.US, "%d ft %d in (%d cm)", fi.getFeet(), fi.getInches(), cm));
                } else {
                    heightPref.setSummary(String.format(Locale.US, "%d cm", cm));
                }
            }

            final Preference weightPref = findPreference(PREF_USER_WEIGHT_KG);
            if (weightPref != null) {
                final int kg = user.getWeightKg();
                if (imperial) {
                    final int lbs = sp.contains(PREF_USER_WEIGHT_KG + "_lbs_display")
                            ? sp.getInt(PREF_USER_WEIGHT_KG + "_lbs_display", ColmiPersonalMetrics.kgToLbs(kg))
                            : ColmiPersonalMetrics.kgToLbs(kg);
                    weightPref.setSummary(String.format(Locale.US, "%d lbs (%d kg)", lbs, kg));
                } else {
                    weightPref.setSummary(String.format(Locale.US, "%d kg", kg));
                }
            }

            final Preference goalWeightPref = findPreference(PREF_USER_GOAL_WEIGHT_KG);
            if (goalWeightPref != null) {
                final int goalKg = GBApplication.getPrefs().getInt(PREF_USER_GOAL_WEIGHT_KG, ActivityUser.defaultUserGoalWeightKg);
                if (imperial) {
                    final int lbs = sp.contains(PREF_USER_GOAL_WEIGHT_KG + "_lbs_display")
                            ? sp.getInt(PREF_USER_GOAL_WEIGHT_KG + "_lbs_display", ColmiPersonalMetrics.kgToLbs(goalKg))
                            : ColmiPersonalMetrics.kgToLbs(goalKg);
                    goalWeightPref.setSummary(String.format(Locale.US, "%d lbs (%d kg)", lbs, goalKg));
                } else {
                    goalWeightPref.setSummary(String.format(Locale.US, "%d kg", goalKg));
                }
            }

            final Preference distPref = findPreference(PREF_USER_DISTANCE_METERS);
            if (distPref != null) {
                final int m = user.getDistanceGoalMeters();
                if (imperial) {
                    distPref.setSummary(String.format(Locale.US, "%.1f mi (%d m)", ColmiPersonalMetrics.metersToMiles(m), m));
                } else {
                    distPref.setSummary(String.format(Locale.US, "%d m", m));
                }
            }

            final Preference stepPref = findPreference(PREF_USER_STEP_LENGTH_CM);
            if (stepPref != null) {
                final int stepCm = user.getStepLengthCm();
                final String modeTag = user.hasCustomStepLengthOverride() ? "Custom" : "Auto from profile";
                if (imperial) {
                    stepPref.setSummary(String.format(Locale.US, "%.1f in (%d cm) - %s", ColmiPersonalMetrics.cmToInches(stepCm), stepCm, modeTag));
                } else {
                    stepPref.setSummary(String.format(Locale.US, "%d cm - %s", stepCm, modeTag));
                }
            }

            final ColmiHealthRanges.ProfileContext profile = ColmiHealthRanges.profileFromUser(
                    user,
                    GBApplication.getPrefs().getTemperatureUnit(),
                    java.time.LocalDate.now()
            );
            final List<ColmiHealthRanges.RangeCard> cards = ColmiHealthRanges.buildCards(
                    profile,
                    ColmiHealthRanges.MetricTopic.ALL
            );
            for (final ColmiHealthRanges.RangeCard card : cards) {
                final String key = switch (card.getTopic()) {
                    case HEART_RATE -> "about_you_range_heart_rate";
                    case SPO2 -> "about_you_range_spo2";
                    case TEMPERATURE -> "about_you_range_temperature";
                    case HRV -> "about_you_range_hrv";
                    case STRESS -> "about_you_range_stress";
                    case SLEEP -> "about_you_range_sleep";
                    case STEPS -> "about_you_range_steps";
                    default -> null;
                };
                if (key == null) continue;
                final Preference pref = findPreference(key);
                if (pref != null) {
                    pref.setTitle(card.getTitle());
                    pref.setSummary(card.getHealthyRange() + "\n" + card.getGuidance());
                }
            }
        }

        /**
         * @param prefKey           the pref key that changed
         * @param sendToDevice      notify all device support classes of the preference change
         * @param refreshDeviceList Ensure that the Control center is re-rendered when user preferences change
         */
        private void addPreferenceHandlerFor(final String prefKey,
                                             final boolean sendToDevice,
                                             final boolean refreshDeviceList) {
            final Preference pref = findPreference(prefKey);
            if (pref == null) {
                LOG.warn("Could not find preference {}", prefKey);
                return;
            }

            pref.setOnPreferenceChangeListener((preference, newVal) -> {
                if (sendToDevice) {
                    GBApplication.deviceService().onSendConfiguration(prefKey);
                }
                if (refreshDeviceList) {
                    final Intent refreshIntent = new Intent(DeviceManager.ACTION_REFRESH_DEVICELIST);
                    LocalBroadcastManager.getInstance(requireActivity().getApplicationContext()).sendBroadcast(refreshIntent);
                }
                if (getView() != null) {
                    getView().post(this::refreshAboutSummariesAndRanges);
                }
                return true;
            });
        }
    }
}
