package com.android.settingslib.widget

import android.content.Context
import android.util.AttributeSet
import androidx.preference.SwitchPreferenceCompat

/**
 * Lightweight AndroidX replacement for AOSP SettingsLib MainSwitchPreference.
 */
class MainSwitchPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.preference.R.attr.switchPreferenceCompatStyle,
    defStyleRes: Int = 0
) : SwitchPreferenceCompat(context, attrs, defStyleAttr, defStyleRes)
