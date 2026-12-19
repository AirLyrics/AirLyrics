@file:Suppress("ConstPropertyName")

package com.andsi.airlyrics.design.tokens

object AirUiTokens {
    object Space {
        const val Xxs = 2
        const val Xs = 3
        const val Sm = 4
        const val Md = 5
        const val Lg = 6
        const val Xl = 8
        const val Xxl = 10
        const val ControlV = 11
        const val ButtonH = 16
        const val CardV = 16
        const val CardH = 18
        const val PageH = 20
        const val PageTop = 6
        const val PageBottom = 24
        const val DialogH = 22
        const val DialogTop = 20
        const val DialogBottom = 16
    }

    object Radius {
        const val Sm = 16
        const val Md = 18
        const val Card = 24
        const val Dialog = 28
        const val Pill = 99
    }

    object Stroke {
        const val Hairline = 1
        const val Selected = 2
    }

    object Button {
        const val DefaultFillLight = 0.10f
        const val DefaultFillDark = 0.14f
        const val SelectedFillLight = 0.24f
        const val SelectedFillDark = 0.28f
        const val DefaultStrokeLight = 0.38f
        const val DefaultStrokeDark = 0.42f
        const val SelectedStrokeLight = 0.70f
        const val SelectedStrokeDark = 0.72f
        const val DangerFillLight = 0.04f
        const val DangerFillDark = 0.03f
        const val DangerStroke = 0.58f
        const val DisabledAlpha = 0.5f
    }

    object TextSize {
        const val Tiny = 11f
        const val Caption = 12f
        const val BodySmall = 13f
        const val Body = 14f
        const val Button = 15f
        const val Title = 20f
        const val DialogTitle = 21f
        const val PageTitle = 22f
    }

    object SettingsPanel {
        const val SectionGap = 24
        const val ControlGap = 12
        const val OptionMinHeight = 52
        const val SwitchMinHeight = 56
    }

    object Motion {
        const val InputDialogFadeInMs = 160L
        const val InputDialogExitMs = 200L
        const val InputDialogClosedScale = 0.94f
        const val InputDialogTravelDp = 12
        const val InputDialogStiffness = 1500f
        const val InputDialogOpenDamping = 0.5f
        const val TextCursorSlideMs = 110L
        const val TextScrollDelayMs = 700L
        const val TextScrollEndHoldMs = 1000L
        const val TextScrollDpPerSecond = 24
        const val FloatingTipScrollDelayMs = 1800L
        const val FloatingTipScrollDpPerSecond = 12
        const val PressDownMs = 70L
        const val PressUpMs = 150L
        const val PulseUpMs = 80L
        const val PulseDownMs = 140L
        const val LayoutChangeMs = 170L
        const val UndoControlMs = 280L
        const val ColorSampleSlideMs = 712L
        const val UndoArrowMs = 320L
        const val SearchReorderMs = 260L
        const val SearchFadeMs = 150L
        const val SearchStaggerMs = 25L
        const val MenuEnterMs = 380L
        const val MenuExitMs = 350L
        const val MenuFadeMs = 150L
        const val MenuStaggerMs = 25
        const val SettingsCardTouchMs = 480L
        const val SettingsCardPointerMs = 320L
        const val SettingsCardKeyboardMs = 240L
        const val SettingsCardFadeMs = 150L
        const val MainTabTouchMs = 420L
        const val MainTabPointerMs = 280L
        const val MainTabKeyboardMs = 210L
        const val MainTabReducedMotionMs = 150L
        const val MainTabExitEnd = 0.30f
        const val MainTabEnterStart = 0.50f
        const val ChildEnterMs = 220L
        const val ChildDelayStepMs = 24L
        const val RefreshSpinMs = 420L
        const val RefreshCheckInMs = 180L
        const val RefreshCheckHoldMs = 700L
        const val RefreshRestoreMs = 240L
        const val RefreshRestoreStartRotation = -45f
        const val FeedbackInMs = 160L
        const val FeedbackOutMs = 240L
        const val FeedbackHoldMs = 900L
        const val SnackbarEnterMs = 360L
        const val SnackbarExitMs = 240L
        const val ThemePickerExpandMs = 310L
        const val ThemePickerCollapseMs = 240L
        const val ThemePickerContentSwapMs = 150L
        const val ThemeColorChangeMs = 450L
        const val LyricsSourceReorderMs = 250L
        const val MediaPlayerEnterMs = 400L
        const val MediaPlayerEnterScale = 0.94f
        const val MediaPlayerEnterRiseDp = 14
        const val MediaTextSwapMs = 420L
        const val MediaSecondaryTextSwapMs = 330L
        const val MediaStatusSwapMs = 180L
        const val MediaArtworkSwapMs = 340L

        const val PressAlpha = 0.88f
        const val DefaultPressScale = 0.97f
        const val OptionPressScale = 0.96f
        const val StrongPressScale = 0.94f
        const val TinyPulseScale = 1.025f
        const val RestScale = 1f
        const val RestAlpha = 1f
        const val FloatingCardPressScale = 0.985f
        const val FloatingTilePressScale = 0.975f
        const val OvershootSoft = 0.52f
        const val OvershootTiny = 0.48f
    }

    object Layout {
        const val IconSize = 24
        const val CompactIconButtonSize = 32
        const val IconTouchSize = 48
        const val OptionColumns = 2
        const val ChildEnterMaxIndex = 8
        const val PageEnterDistance = 16
        const val ChildEnterDistance = 12
        const val StatusIconSize = 22
        const val DialogCloseSize = 36
        const val ThemeToggleSize = 42
        const val ThemeAccentDotSize = 18
        const val ThemeButtonStyleGlyphWidth = 22
        const val ThemeButtonStyleGlyphHeight = 14
        const val ThemeAccentSwatchSize = 38
        const val ThemeAccentTouchSize = 48
        const val LyricsSourceButtonHeight = 48
        const val SettingsIconBubbleSize = 46
        const val FloatingTileIconSize = 40
        const val FloatingTileMinHeight = 112
        const val SettingTextLineHeightMultiplier = 1.5f
        const val SettingGap = 12
        const val FloatingPanelMaxWidth = 400
        const val BottomBarHeight = 86
        const val BottomTabLabelTextSp = 10
        const val BottomTabFloatingPadding = 62
        const val BottomTabDefaultPadding = 58
        const val BottomTabFloatingHeight = 56
        const val BottomTabDefaultHeight = 48
        const val DialogDimAmount = 0.28f
        const val TabTextSwapAlpha = 0.55f
        const val TabTextSwapScale = 0.92f
        const val TabUnselectedAlpha = 0.86f
        const val TabAnimationMs = 190L
        const val MediaDoneSettleMs = 130L
        const val MediaDoneRefreshMs = 260L
        const val MediaRefreshingMs = 650L
        const val FastFadeMs = 90L
        const val LyricsFadeMs = 170L
        const val LyricsSlideDistanceDp = 8
        const val TabOvershoot = 1.08f
        const val MediaDoneRotation = -2f
        const val MediaDoneScale = 1.018f
        const val MediaDoneOvershoot = 0.65f
    }
}
