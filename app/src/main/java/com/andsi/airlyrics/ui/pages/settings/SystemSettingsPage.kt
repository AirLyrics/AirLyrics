package com.andsi.airlyrics.ui.pages.settings

import com.andsi.airlyrics.ui.state.rememberAuxiliaryDialog
import com.andsi.airlyrics.ui.state.isAuxiliaryDialogShowing
import com.andsi.airlyrics.ui.state.forgetAuxiliaryDialog

import com.andsi.airlyrics.R

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import androidx.core.graphics.ColorUtils
import com.andsi.airlyrics.ui.model.LanguageOptionUiItem
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorTextMuted
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.components.*
import com.andsi.airlyrics.ui.theme.colorAccentText
import com.andsi.airlyrics.ui.theme.colorText
import com.andsi.airlyrics.ui.theme.applyAirThemeTint
import com.andsi.airlyrics.design.tokens.AirUiTokens

internal fun createSystemSettingsPage(activity: MainUiHost, animateChildren: Boolean): View = with(activity) createSystemSettingsPage@ {
    val container = pageContainer(activity)
    container.addView(settingsBackHeader(getString(R.string.ui_system)))

    container.addView(languageChoiceCard(activity))
    container.addView(statusPopupsMuteCard(activity))

    container.addView(systemPermissionCard())

    return scroll(activity, container, animateChildren = animateChildren)
}

private fun statusPopupsMuteCard(activity: MainUiHost): View = with(activity) statusPopupsMuteCard@ {
    val statusPopupsSwitch = SwitchCompat(activity).apply {
        isChecked = areStatusPopupsMuted()
        applyAirThemeTint(activity)
        contentDescription = getString(R.string.ui_status_popups_mute)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    return card(activity) {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        enableSoftPressFeedback(AirUiTokens.Motion.DefaultPressScale)

        addView(
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(0, 0, dp(AirUiTokens.Space.Xl + AirUiTokens.Space.Lg), 0)
                }
                addView(bigText(activity, getString(R.string.ui_status_popups_mute)))
            },
        )

        addView(statusPopupsSwitch)

        statusPopupsSwitch.setOnCheckedChangeListener { _, checked ->
            setStatusPopupsMuted(checked)
        }
        setOnClickListener {
            statusPopupsSwitch.isChecked = !statusPopupsSwitch.isChecked
        }
    }
}

private object LanguageSummary

internal fun MainUiHost.refreshLanguageSummary() {
    contentContainer?.findViewWithTag<TextView>(LanguageSummary)?.text = languageSettingsState().displayName
    languageTextMotion.reveal()
}

private fun languageChoiceCard(activity: MainUiHost): View = with(activity) languageChoiceCard@ {
    return card(activity) {
        setPadding(dp(AirUiTokens.Space.CardH), dp(AirUiTokens.Space.CardV), dp(AirUiTokens.Space.CardH), dp(AirUiTokens.Space.CardV))
        isClickable = true
        isFocusable = true
        enableSoftPressFeedback(AirUiTokens.Motion.DefaultPressScale)
        setOnClickListener { showLanguageDialog(activity, it) }

        val labelView = bigText(activity, getString(R.string.ui_language))

        val valueView = TextView(activity).apply {
            tag = LanguageSummary
            text = languageSettingsState().displayName
            textSize = AirUiTokens.TextSize.Body
            setTextColor(colorText)
            gravity = Gravity.START
        }

        val chevron = airIconView(R.drawable.ic_air_chevron_right, colorAccentText).apply {
            layoutParams = ViewGroup.LayoutParams(
                dp(AirUiTokens.Layout.IconSize),
                dp(AirUiTokens.Layout.IconSize),
            )
        }

        addView(
            AdaptiveLabelValueLayout(
                context = activity,
                labelView = labelView,
                valueView = valueView,
                trailingView = chevron,
                horizontalGapPx = dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs),
                verticalGapPx = dp(AirUiTokens.Space.Sm),
                trailingGapPx = dp(AirUiTokens.Space.Lg),
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            },
        )
    }
}

internal fun showLanguageDialog(activity: MainUiHost, anchor: View? = null) = with(activity) showLanguageDialog@ {
    if (isAuxiliaryDialogShowing("language")) return@showLanguageDialog
    val languageState = languageSettingsState()
    rememberAuxiliaryDialog("language")
    var selectedMode: String? = null
    lateinit var dialog: android.app.Dialog
    dialog = showAirDialog(
        title = getString(R.string.ui_language),
        message = null,
        positiveText = null,
        onUserDismiss = { forgetAuxiliaryDialog("language") },
        scrollStateKey = "aux.language.scroll",
        showCloseButton = true,
        revealFrom = anchor,
        onRevealProgress = { progress ->
            if (selectedMode != null) languageTextMotion.fadeOut(progress)
        },
        coordinatedDim = true,
        afterUserDismiss = {
            selectedMode?.let { mode ->
                setLanguageMode(mode)
                activity.reloadFloatingLyricsAfterLanguageChanged()
            }
        },
        body = {
            val selectMode: (String) -> Unit = { mode ->
                selectedMode = mode.takeUnless { it == languageState.currentMode }
                dialog.dismiss()
            }
            languageState.options.forEach { option ->
                addLanguageOption(activity, option, option.mode == languageState.currentMode, selectMode)
            }
        },
    )
    auxiliaryDialogs["language"] = dialog
}

private fun LinearLayout.addLanguageOption(
    activity: MainUiHost,
    option: LanguageOptionUiItem,
    selected: Boolean,
    onSelect: (String) -> Unit,
) = with(activity) {
    val vertical = dp(AirUiTokens.Space.Xl)
    addView(
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(AirUiTokens.SettingsPanel.OptionMinHeight)
            setPadding(0, vertical, 0, vertical)
            isSelected = selected
            isFocusable = true
            val mask = GradientDrawable().apply {
                cornerRadius = dp(AirUiTokens.Radius.Sm).toFloat()
                setColor(Color.WHITE)
            }
            background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(colorAccentText, 32)), null, mask)
            addView(
                LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        TextView(activity).apply {
                            text = option.title
                            textSize = 16f
                            setTextColor(if (selected) colorAccentText else colorText)
                            if (selected) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        },
                    )
                    option.subtitle?.let { subtitle ->
                        addView(
                            TextView(activity).apply {
                                text = subtitle
                                textSize = AirUiTokens.TextSize.BodySmall
                                setTextColor(colorTextMuted)
                            },
                        )
                    }
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            if (selected) {
                addView(
                    airIconView(R.drawable.ic_air_check, colorAccentText).apply {
                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    },
                    LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                        marginStart = dp(AirUiTokens.Space.Xl)
                    },
                )
            }
            enableSoftPressFeedback()
            setOnClickListener { onSelect(option.mode) }
        },
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
    )
    if (option.subtitle != null) {
        addView(
            View(activity).apply {
                setBackgroundColor(colorStroke)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(AirUiTokens.Stroke.Hairline)).apply {
                bottomMargin = dp(AirUiTokens.Space.Sm)
            },
        )
    }
}
