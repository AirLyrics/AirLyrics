package com.andsi.airlyrics.ui.pages.settings

import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import com.andsi.airlyrics.ui.components.AdaptiveLabelValueLayout
import com.andsi.airlyrics.ui.components.adaptiveHeader
import android.view.Gravity
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.components.airIconView
import com.andsi.airlyrics.ui.components.bigText
import com.andsi.airlyrics.ui.components.card
import com.andsi.airlyrics.ui.components.enableSoftPressFeedback
import com.andsi.airlyrics.ui.components.playTinyPulse
import com.andsi.airlyrics.ui.state.showPersistentInfo
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.colorAccentText
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorSurfaceLight
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong

private data class PermissionEntry(
    val title: String,
    val description: String,
    val status: String,
    val granted: Boolean,
    val purposeRes: Int? = null,
    val helpTitleRes: Int = 0,
    val settingsAvailable: Boolean = true,
    val openSettings: () -> Unit,
)

internal fun MainUiHost.systemPermissionCard(): View {
    val host = this
    val usageAccessAvailable = displayScopeSupported()
    val overlayGranted = uiState.overlayPermissionGranted
    val notificationsGranted = hasNotificationPermission()
    val notificationAccessGranted = hasNotificationListenerAccess()
    val usageAccessGranted = usageAccessAvailable && hasUsageStatsAccess()
    val coreEntries = listOf(
        PermissionEntry(
            title = getString(R.string.ui_overlay),
            description = getString(R.string.ui_overlay_description),
            status = getString(if (overlayGranted) R.string.ui_on else R.string.ui_off),
            granted = overlayGranted,
            openSettings = uiActions.requestOverlayPermission,
        ),
        PermissionEntry(
            title = getString(R.string.ui_notif_access),
            description = getString(R.string.ui_notif_access_description),
            status = getString(if (notificationAccessGranted) R.string.ui_on else R.string.ui_off),
            granted = notificationAccessGranted,
            openSettings = uiActions.openNotificationListenerSettings,
        ),
    )
    val optionalEntries = listOf(
        PermissionEntry(
            title = getString(R.string.ui_notify),
            description = getString(R.string.ui_notifications_description),
            status = getString(if (notificationsGranted) R.string.ui_on else R.string.ui_off),
            granted = notificationsGranted,
            purposeRes = R.string.ui_notifications_usage_hint,
            helpTitleRes = R.string.ui_notify,
            openSettings = uiActions.requestNotificationPermission,
        ),
        PermissionEntry(
            title = getString(R.string.ui_usage_access),
            description = getString(R.string.ui_usage_access_description),
            status = if (usageAccessAvailable) {
                getString(if (usageAccessGranted) R.string.ui_on else R.string.ui_off)
            } else {
                getString(R.string.ui_android_10_required)
            },
            granted = usageAccessGranted,
            purposeRes = R.string.ui_display_scope_usage_hint,
            helpTitleRes = R.string.ui_usage_access,
            settingsAvailable = usageAccessAvailable,
            openSettings = uiActions.openUsageAccessSettings,
        ),
    )

    return card(host) {
        addView(bigText(host, getString(R.string.ui_permissions)))
        addPermissionEntries(host, coreEntries)
        addView(permissionGroupLabel(host, R.string.ui_optional_permissions))
        addPermissionEntries(host, optionalEntries)
    }
}

private fun LinearLayout.addPermissionEntries(
    activity: MainUiHost,
    entries: List<PermissionEntry>,
) {
    entries.forEachIndexed { index, entry ->
        if (index > 0) addView(permissionDivider(activity))
        addView(permissionEntryRow(activity, entry))
    }
}

private fun permissionGroupLabel(activity: MainUiHost, textRes: Int): View = with(activity) {
    return TextView(this).apply {
        setText(textRes)
        textSize = AirUiTokens.TextSize.Caption
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(colorTextMuted)
        setPadding(
            0,
            dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xl),
            0,
            0,
        )
    }
}

private fun permissionEntryRow(
    activity: MainUiHost,
    entry: PermissionEntry,
): View = with(activity) {
    val helpButton = entry.purposeRes?.let { permissionHelpButton(activity, entry.title, entry.helpTitleRes, it) }
    val title = TextView(this).apply {
        text = entry.title
        textSize = AirUiTokens.TextSize.Button
        setTextColor(colorTextStrong)
    }
    val label = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(adaptiveHeader(title, endIcon = helpButton))
        addView(
            TextView(activity).apply {
                text = entry.description
                textSize = AirUiTokens.TextSize.BodySmall
                setTextColor(colorTextMuted)
                setPadding(0, dp(AirUiTokens.Space.Sm), 0, 0)
            },
        )
    }
    val status = TextView(this).apply {
        text = if (entry.granted) "" else entry.status
        textSize = AirUiTokens.TextSize.BodySmall
        setTextColor(if (entry.settingsAvailable) colorAccentText else colorTextMuted)
    }
    val icon = if (entry.granted || entry.settingsAvailable) {
        airIconView(if (entry.granted) R.drawable.ic_air_check else R.drawable.ic_air_chevron_right, colorAccentText).apply {
            layoutParams = ViewGroup.LayoutParams(dp(AirUiTokens.Layout.IconSize), dp(AirUiTokens.Layout.IconSize))
        }
    } else null
    val row = AdaptiveLabelValueLayout(
        this, label, status, icon,
        dp(AirUiTokens.Space.Xl), dp(AirUiTokens.Space.Sm), dp(AirUiTokens.Space.Lg),
    ).apply {
        minimumHeight = dp(PERMISSION_ROW_MIN_HEIGHT_DP)
        contentDescription = getString(R.string.ui_permission_entry_description, entry.title, entry.description, entry.status)
        isFocusable = true
        setPadding(0, dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs), 0, dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs))
        if (entry.settingsAvailable) {
            isClickable = true
            enableSoftPressFeedback(AirUiTokens.Motion.DefaultPressScale)
            setOnClickListener {
                entry.openSettings()
                playTinyPulse(this)
            }
        } else alpha = UNAVAILABLE_PERMISSION_ALPHA
    }
    helpButton?.let { installExpandedTouchTarget(activity, row, it) }
    return row
}

private fun permissionHelpButton(
    activity: MainUiHost,
    title: String,
    titleRes: Int,
    purposeRes: Int,
): View = with(activity) {
    return FrameLayout(this).apply {
        contentDescription = getString(R.string.ui_permission_purpose, title)
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(
            dp(AirUiTokens.Layout.IconSize),
            dp(AirUiTokens.Layout.IconSize),
        ).apply {
            setMargins(dp(AirUiTokens.Space.Xxs), 0, 0, 0)
        }
        enableSoftPressFeedback(AirUiTokens.Motion.StrongPressScale)
        setOnClickListener {
            showPersistentInfo(titleRes, purposeRes)
            playTinyPulse(this)
        }

        addView(
            TextView(activity).apply {
                text = "?"
                gravity = Gravity.CENTER
                includeFontPadding = false
                textSize = AirUiTokens.TextSize.Tiny
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(colorAccentText)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colorSurfaceLight)
                    setStroke(dp(AirUiTokens.Stroke.Hairline), colorStroke)
                }
                layoutParams = FrameLayout.LayoutParams(
                    dp(PERMISSION_HELP_VISUAL_SIZE_DP),
                    dp(PERMISSION_HELP_VISUAL_SIZE_DP),
                    Gravity.CENTER,
                )
            },
        )
    }
}

private fun permissionDivider(activity: MainUiHost): View = with(activity) {
    return View(this).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        alpha = PERMISSION_DIVIDER_ALPHA
        setBackgroundColor(colorStroke)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(AirUiTokens.Stroke.Hairline),
        )
    }
}

private fun installExpandedTouchTarget(
    activity: MainUiHost,
    parent: ViewGroup,
    target: View,
) {
    parent.post {
        if (target.parent == null || parent.width == 0 || parent.height == 0) return@post

        val bounds = Rect().also { target.getDrawingRect(it) }
        parent.offsetDescendantRectToMyCoords(target, bounds)
        val minimumSize = activity.dp(AirUiTokens.Layout.IconTouchSize)
        val horizontalInset = ((minimumSize - bounds.width()) / 2).coerceAtLeast(0)
        val verticalInset = ((minimumSize - bounds.height()) / 2).coerceAtLeast(0)
        bounds.inset(-horizontalInset, -verticalInset)
        if (!bounds.intersect(0, 0, parent.width, parent.height)) return@post
        parent.touchDelegate = TouchDelegate(bounds, target)
    }
}

private const val PERMISSION_ROW_MIN_HEIGHT_DP = 64
private const val PERMISSION_HELP_VISUAL_SIZE_DP = 18
private const val UNAVAILABLE_PERMISSION_ALPHA = 0.52f
private const val PERMISSION_DIVIDER_ALPHA = 0.72f
