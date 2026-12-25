/*  Copyright (C) 2024 José Rebelo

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
package nodomain.freeyourgadget.gadgetbridge.util;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.DatePicker;
import android.widget.LinearLayout;
import android.widget.NumberPicker;

import androidx.annotation.NonNull;
import androidx.preference.DialogPreference;
import androidx.preference.Preference;

import java.text.DateFormatSymbols;
import java.util.Calendar;
import java.util.Locale;

import nodomain.freeyourgadget.gadgetbridge.util.dialogs.MaterialPreferenceDialogFragment;

public class XDatePreferenceFragment extends MaterialPreferenceDialogFragment implements DialogPreference.TargetFragment {
    private DatePicker picker = null;
    private NumberPicker monthPicker = null;
    private NumberPicker yearPicker = null;

    @Override
    protected View onCreateDialogView(final Context context) {
        final XDatePreference pref = (XDatePreference) getPreference();
        if (pref.isMonthYearOnly()) {
            final LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            row.setPadding(24, 48, 24, 48);

            monthPicker = new NumberPicker(context);
            monthPicker.setMinValue(1);
            monthPicker.setMaxValue(12);
            final String[] months = new DateFormatSymbols(Locale.getDefault()).getShortMonths();
            final String[] labels = new String[12];
            System.arraycopy(months, 0, labels, 0, 12);
            monthPicker.setDisplayedValues(labels);
            monthPicker.setWrapSelectorWheel(true);

            yearPicker = new NumberPicker(context);
            final int currentYear = Calendar.getInstance().get(Calendar.YEAR);
            yearPicker.setMinValue(1910);
            yearPicker.setMaxValue(currentYear);
            yearPicker.setWrapSelectorWheel(false);

            final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            lp.setMarginEnd(36);
            row.addView(monthPicker, lp);
            row.addView(yearPicker);
            return row;
        }
        picker = new DatePicker(context);
        picker.setPadding(0, 50, 0, 50);

        return picker;
    }

    @Override
    protected void onBindDialogView(final View v) {
        super.onBindDialogView(v);
        final XDatePreference pref = (XDatePreference) getPreference();

        if (pref.isMonthYearOnly() && monthPicker != null && yearPicker != null) {
            monthPicker.setValue(Math.max(1, Math.min(12, pref.getMonth())));
            yearPicker.setValue(Math.max(yearPicker.getMinValue(), Math.min(yearPicker.getMaxValue(), pref.getYear())));
            return;
        }

        picker.init(pref.getYear(), pref.getMonth() - 1, pref.getDay(), null);

        if (pref.getMinDate() != 0) {
            picker.setMinDate(pref.getMinDate());
        }

        if (pref.getMaxDate() != 0) {
            picker.setMaxDate(pref.getMaxDate());
        }
    }

    @Override
    public void onDialogClosed(final boolean positiveResult) {
        if (!positiveResult) {
            return;
        }

        final XDatePreference pref = (XDatePreference) getPreference();
        if (pref.isMonthYearOnly() && monthPicker != null && yearPicker != null) {
            pref.setValue(
                    yearPicker.getValue(),
                    monthPicker.getValue(),
                    1
            );
        } else {
            pref.setValue(
                    picker.getYear(),
                    picker.getMonth() + 1,
                    picker.getDayOfMonth()
            );
        }

        final String date = pref.getPrefValue();
        if (pref.callChangeListener(date)) {
            pref.persistStringValue(date);
            pref.updateSummary();
        }
    }

    @Override
    public Preference findPreference(@NonNull final CharSequence key) {
        return getPreference();
    }
}
