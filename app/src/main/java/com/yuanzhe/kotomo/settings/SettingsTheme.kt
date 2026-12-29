package com.yuanzhe.kotomo.settings

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.yuanzhe.kotomo.R

/** Exposes the resolved appearance to native keyboard previews and illustrations. */
internal val LocalSettingsDark = compositionLocalOf { false }
/** Keeps Android's night mode available even when the Settings interface uses a fixed appearance. */
internal val LocalSystemDark = compositionLocalOf { false }
/** Exposes the saved preference, where zero follows Android, one is light and two is dark. */
internal val LocalSettingsAppearance = compositionLocalOf { 0 }
/** Changes the appearance of Settings independently of the active keyboard preset. */
internal val LocalSetSettingsAppearance = compositionLocalOf<(Int) -> Unit> { {} }
/** Enables the rounded press transitions only in Expressive mode. */
internal val LocalSettingsExpressive = compositionLocalOf { true }

/** Defines the type scale shared by the navigation, section cards and preview controls. */
private val settingsType = Typography(
    headlineLarge = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.1).sp),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, letterSpacing = .25.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
)

/** Resolves night resources inside Settings while retaining the activity context for Android APIs. */
@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun KotomoTheme(expressive: Boolean, appearance: Int, change: (Int) -> Unit, content: @Composable () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (appearance) {
        1 -> false
        2 -> true
        else -> systemDark
    }
    val context = LocalContext.current
    val system = LocalConfiguration.current
    val configuration = remember(system, dark) {
        Configuration(system).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        }
    }
    val resources = remember(context, configuration) { context.createConfigurationContext(configuration).resources }
    CompositionLocalProvider(
        LocalConfiguration provides configuration, LocalResources provides resources, LocalSettingsDark provides dark,
        LocalSystemDark provides systemDark,
        LocalSettingsExpressive provides expressive, LocalSettingsAppearance provides appearance, LocalSetSettingsAppearance provides change,
    ) {
        val accent = colorResource(R.color.home_accent)
        val onAccent = colorResource(R.color.home_on_accent)
        val tint = colorResource(R.color.home_tint)
        val ink = colorResource(R.color.home_ink)
        val panel = colorResource(R.color.home_panel)
        val muted = colorResource(R.color.home_muted)
        val neutral = colorResource(R.color.home_neutral)
        val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
            primary = accent, onPrimary = onAccent, primaryContainer = tint, onPrimaryContainer = colorResource(R.color.home_on_tint),
            secondary = accent, onSecondary = onAccent, secondaryContainer = tint, onSecondaryContainer = ink,
            background = colorResource(R.color.home_background), onBackground = ink, surface = panel, onSurface = ink,
            surfaceVariant = neutral, onSurfaceVariant = muted, surfaceTint = accent, surfaceContainer = neutral,
            surfaceContainerLow = panel, surfaceContainerHigh = panel, surfaceContainerHighest = neutral,
            outline = colorResource(R.color.home_hint), outlineVariant = colorResource(R.color.home_line), error = colorResource(R.color.home_error),
        )
        val body: @Composable () -> Unit = { Surface(Modifier.fillMaxSize(), color = scheme.background, content = content) }
        if (expressive) {
            val shapes = Shapes(
                medium = RoundedCornerShape(dimensionResource(R.dimen.settings_preview_radius)),
                large = RoundedCornerShape(dimensionResource(R.dimen.settings_card_radius)),
                extraLarge = RoundedCornerShape(dimensionResource(R.dimen.settings_dialog_radius)),
            )
            MaterialExpressiveTheme(colorScheme = scheme, typography = settingsType, shapes = shapes, content = body)
        } else MaterialTheme(colorScheme = scheme, typography = settingsType, content = body)
    }
}

/** Keeps editor actions above the IME in the dialog's own window while the form scrolls. */
@Composable
internal fun EditorDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(decorFitsSystemWindows = false),
        modifier = Modifier.safeDrawingPadding(),
        title = title,
        text = { Box(Modifier.verticalScroll(rememberScrollState())) { text() } },
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}

/** Animates a press inside a fixed hit target, sharing the same interaction with the ripple. */
@Composable
internal fun Modifier.settingsClick(onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && LocalSettingsExpressive.current) .98f else 1f, tween(150))
    return clickable(source, ripple(), role = Role.Button, onClick = onClick).scale(scale)
}

/** Draws a header action with a full-size hit target and a softly squared pressed state. */
@Composable
internal fun SettingsAction(@DrawableRes icon: Int, @StringRes label: Int, click: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val size = dimensionResource(R.dimen.settings_touch)
    val radius by animateDpAsState(if (pressed && LocalSettingsExpressive.current) dimensionResource(R.dimen.home_icon_radius) else size / 2, tween(200))
    Box(Modifier.size(size).clip(RoundedCornerShape(radius)).clickable(source, ripple(), role = Role.Button, onClick = click),
        contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(dimensionResource(R.dimen.settings_icon)))
    }
}

/** Switches from the currently visible palette to its opposite. System following remains in Themes. */
@Composable
internal fun SettingsThemeButton() {
    val dark = LocalSettingsDark.current
    val change = LocalSetSettingsAppearance.current
    SettingsAction(if (dark) R.drawable.art_sun else R.drawable.art_moon, if (dark) R.string.home_light else R.string.home_dark) {
        change(if (dark) 1 else 2)
    }
}
