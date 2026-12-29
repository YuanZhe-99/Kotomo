package com.yuanzhe.kotomo.settings

import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings as SystemSettings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.yuanzhe.kotomo.R

/** Distinguishes the system settings step from the keyboard picker and the ready state. */
internal enum class SetupStep { ENABLE, SELECT, READY }

/** Requires both enabling and selecting Kotomo before reporting it as the active keyboard. */
internal fun setupStep(enabled: Boolean, selected: Boolean) = when {
    !enabled -> SetupStep.ENABLE
    !selected -> SetupStep.SELECT
    else -> SetupStep.READY
}

/** Refreshes the system keyboard state after returning from Settings and when the picker closes. */
@Composable
internal fun keyboardStep(): SetupStep {
    val context = LocalContext.current
    var step by remember { mutableStateOf(SetupStep.ENABLE) }
    LifecycleResumeEffect(context) {
        val resolver = context.contentResolver
        val imm = context.getSystemService(InputMethodManager::class.java)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            /** Rechecks the enabled list because the chosen IME can change without pausing this activity. */
            override fun onChange(selfChange: Boolean) {
                val selected = SystemSettings.Secure.getString(resolver, SystemSettings.Secure.DEFAULT_INPUT_METHOD)
                step = setupStep(imm.enabledInputMethodList.any { it.packageName == context.packageName },
                    selected?.startsWith("${context.packageName}/") == true)
            }
        }
        resolver.registerContentObserver(SystemSettings.Secure.getUriFor(SystemSettings.Secure.DEFAULT_INPUT_METHOD), false, observer)
        observer.onChange(false)
        onPauseOrDispose { resolver.unregisterContentObserver(observer) }
    }
    return step
}

/** Shows the appropriate system action alongside a playground usable even before enabling the IME. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun SetupStrip(rail: Boolean, active: Boolean, preview: () -> Unit) {
    val step = keyboardStep()
    val ready = step == SetupStep.READY
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val style = if (rail) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium
    val gap = dimensionResource(R.dimen.home_status_gap)
    val height = dimensionResource(R.dimen.home_status_height)
    val pad = dimensionResource(R.dimen.settings_card_pad)
    val setup = when (step) {
        SetupStep.ENABLE -> R.string.home_enable
        SetupStep.SELECT -> R.string.home_select
        SetupStep.READY -> R.string.home_ready
    }
    val statusAction = if (ready) Modifier else Modifier.settingsClick {
        if (step == SetupStep.ENABLE) context.startActivity(Intent(SystemSettings.ACTION_INPUT_METHOD_SETTINGS))
        else context.getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }
    val strip = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
        .background(if (!rail || active) scheme.primaryContainer else Color.Transparent)
        .then(if (ready) Modifier.settingsClick(preview) else Modifier)
        .padding(horizontal = if (rail) pad / 2 else pad)
    FlowRow(strip, horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Row(statusAction.heightIn(min = height).padding(end = gap), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap)) {
            Box(Modifier.size(dimensionResource(R.dimen.home_status_dot)).background(if (ready) colorResource(R.color.home_ok) else scheme.primary, CircleShape))
            Text(stringResource(setup), style = style, fontWeight = FontWeight.Medium, color = if (ready) scheme.onSurface else scheme.primary)
        }
        Row(Modifier.heightIn(min = height).then(if (ready) Modifier else Modifier.settingsClick(preview))
            .semantics { if (rail) selected = active }, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap)) {
            Text(stringResource(R.string.home_try), style = style, fontWeight = FontWeight.SemiBold, color = scheme.primary)
            if (!rail) Icon(painterResource(R.drawable.art_next), null, Modifier.size(pad), tint = scheme.primary)
        }
    }
}

/** Opens real Android editors on demand. Collapsing the section discards both test values. */
@Composable
internal fun EditorTest() {
    var expanded by remember { mutableStateOf(false) }
    Section(null) {
        Row(Modifier.fillMaxWidth().heightIn(min = dimensionResource(R.dimen.settings_touch)).settingsClick { expanded = !expanded }
            .padding(horizontal = dimensionResource(R.dimen.settings_card_pad)), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.home_editor), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Icon(painterResource(if (expanded) R.drawable.art_up else R.drawable.art_down), null)
        }
        if (expanded) Inset {
            var text by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                label = { Text(stringResource(R.string.try_title)) }, placeholder = { Text(stringResource(R.string.try_example)) })
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                placeholder = { Text(stringResource(R.string.try_password_hint)) }, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true)
        }
    }
}
