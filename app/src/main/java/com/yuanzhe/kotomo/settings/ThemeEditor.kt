package com.yuanzhe.kotomo.settings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.KeyboardColors
import com.yuanzhe.kotomo.ime.Mode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Draws the Themes page, the theme editor (PLAN §11.4): a live preview, the built-in themes by
 * group, the base colors, the person's own colors, a background picture with its opacity, the key
 * corners and pressed highlight, the saved themes, import and export, and the theme each input
 * mode uses.
 * Side effects: changes write the selected light or dark copy, or the original single theme.
 * The keyboard repaints only when its effective theme changes.
 * Notes: an imported file is untrusted: it is read with a size cap, its colors and values
 * checked by [ThemeFormat], its picture decoded and re-encoded, and it is previewed before use.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThemesPage(settings: Settings, store: SettingsStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember { ThemeLibrary.get(context) }
    val stored by store.themeFlow.collectAsState()
    val lib by library.state.collectAsState()
    val current = stored ?: Theme(base = settings.theme, keyRadiusDp = settings.keyRadiusDp)
    val night = lib.editingNight()
    val theme = lib.forMode(null, current, night ?: LocalSystemDark.current)
    var editing by remember { mutableStateOf<ColorRole?>(null) }
    var naming by remember { mutableStateOf(false) }
    var imported by remember { mutableStateOf<Pair<Theme, ByteArray?>?>(null) }
    val gap = dimensionResource(R.dimen.settings_card_gap)

    /** Captures the side being edited when the control is used. */
    fun change(transform: (Theme) -> Theme) = library.edit(store, night, transform)
    fun toast(id: Int) = Toast.makeText(context, id, Toast.LENGTH_SHORT).show()

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val png = withContext(Dispatchers.IO) { readPicture(context, uri) }
            if (png == null) return@launch toast(R.string.theme_image_bad)
            val name = library.addImage(png)
            change { it.copy(image = name) }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val image = library.image(theme.image)?.readBytes()
                    context.contentResolver.openOutputStream(uri)?.use { it.write(ThemeLibraryFormat.export(theme, image, System.currentTimeMillis()).toByteArray()) } != null
                }.getOrDefault(false)
            }
            toast(if (ok) R.string.theme_exported else R.string.theme_export_failed)
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val read = withContext(Dispatchers.IO) { readTheme(context, uri) }
            if (read == null) toast(R.string.theme_import_bad) else imported = read
        }
    }

    AppearanceControls(settings, store)

    Section(stringResource(R.string.theme_title)) {
        Inset {
            val options = buildList {
                add(KeyboardTheme.SYSTEM to stringResource(R.string.theme_system))
                add(KeyboardTheme.LIGHT to stringResource(R.string.theme_light))
                add(KeyboardTheme.DARK to stringResource(R.string.theme_dark))
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) add(KeyboardTheme.DYNAMIC to stringResource(R.string.theme_dynamic))
            }
            Choice(options.map { it.second }, options.indexOfFirst { it.first == theme.base }.coerceAtLeast(0)) { i ->
                change { previous ->
                    val base = options[i].first
                    val city = ThemePresets.all.any { it.group == PresetGroup.CITY && it.theme.colors == previous.colors }
                    if (city || previous.colors.isEmpty()) previous.copy(base = base, colors = emptyMap(), name = "")
                    else previous.copy(base = base)
                }
            }
            Note(stringResource(R.string.theme_colors_note))
            val palette = previewPalette(theme, night)
            ColorRole.entries.forEach { role ->
                Row(Modifier.fillMaxWidth().clickable { editing = role }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(role.label), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    if (role in theme.colors) Text(stringResource(R.string.theme_color_own), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    Swatch(palette.getValue(KeyboardColors.roles.getValue(role)), Modifier.padding(start = 8.dp).size(28.dp))
                }
            }
            if (theme.colors.isNotEmpty()) OutlinedButton(onClick = { change { it.copy(colors = emptyMap()) } }) { Text(stringResource(R.string.theme_colors_reset)) }
        }
    }

    Section(stringResource(R.string.theme_image)) {
        Inset {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                OutlinedButton(onClick = { pickImage.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.theme_image_pick)) }
                if (theme.image != null) TextButton(onClick = { change { it.copy(image = null) } }) { Text(stringResource(R.string.theme_image_remove)) }
            }
            if (theme.image != null) {
                SliderRow(
                    stringResource(R.string.theme_image_opacity), theme.imageOpacity, Theme.OPACITY_RANGE, OPACITY_STEP,
                    preview = PreviewValue.OPACITY,
                    label = { stringResource(R.string.value_percent, it) },
                ) { v -> change { it.copy(imageOpacity = v) } }
            }
            SliderRow(
                stringResource(R.string.theme_radius), theme.keyRadiusDp, Settings.RADIUS_RANGE, RADIUS_STEP,
                preview = PreviewValue.RADIUS,
                label = { stringResource(R.string.value_dp, it) },
            ) { v -> change { it.copy(keyRadiusDp = v) } }
        }
        SwitchRow(R.string.theme_press, R.string.theme_press_desc, theme.pressHighlight) { on -> change { it.copy(pressHighlight = on) } }
    }

    Section(stringResource(R.string.theme_saved)) {
        Inset {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
                OutlinedButton(onClick = { naming = true }) { Text(stringResource(R.string.theme_save)) }
                OutlinedButton(onClick = { export.launch(EXPORT_NAME) }) { Text(stringResource(R.string.theme_export)) }
                OutlinedButton(onClick = { import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text(stringResource(R.string.theme_import)) }
            }
            if (lib.saved.isEmpty()) Note(stringResource(R.string.theme_saved_none))
            lib.saved.forEach { saved ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Swatch(previewPalette(saved.theme, night).getValue(R.color.kb_accent), Modifier.size(20.dp))
                    Text(saved.theme.name.ifEmpty { stringResource(R.string.theme_unnamed) }, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyLarge)
                    TextButton(onClick = { change { saved.theme } }) { Text(stringResource(R.string.theme_apply)) }
                    TextButton(onClick = { scope.launch { library.delete(saved.id); library.dropUnused(store.currentTheme()) } }) { Text(stringResource(R.string.theme_delete)) }
                }
            }
        }
    }

    // The emoji style is its own setting, apart from the colors (PLAN §11.5).
    EmojiStyleSection()

    Section(stringResource(R.string.theme_per_mode)) {
        Inset { Note(stringResource(R.string.theme_per_mode_note)) }
        listOf(Mode.MIXED, Mode.CHINESE, Mode.JAPANESE, Mode.ENGLISH).forEach { mode ->
            ThemePicker(stringResource(mode.label), lib, lib.modes[mode], stringResource(R.string.theme_per_mode_same)) { id ->
                library.set { l -> l.copy(modes = if (id == null) l.modes - mode else l.modes + (mode to id)) }
            }
        }
    }

    editing?.let { role ->
        ColorDialog(
            role, previewPalette(theme, night).getValue(KeyboardColors.roles.getValue(role)),
            onPick = { color -> change { it.copy(colors = if (color == null) it.colors - role else it.colors + (role to color)) } },
            onDismiss = { editing = null },
        )
    }
    if (naming) {
        NameDialog(theme.name, onDismiss = { naming = false }) { name ->
            naming = false
            scope.launch {
                library.save(theme.copy(name = name))
                toast(R.string.theme_saved_done)
            }
        }
    }
    imported?.let { (t, bytes) ->
        val image = remember(bytes) { bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
        AlertDialog(
            onDismissRequest = { imported = null },
            title = { Text(t.name.ifEmpty { stringResource(R.string.theme_unnamed) }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    Text(stringResource(R.string.theme_import_preview))
                    ImportPreview(t, image, night)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    imported = null
                    scope.launch {
                        val name = bytes?.let { library.addImage(it) }
                        change { t.copy(image = name) }
                    }
                }) { Text(stringResource(R.string.theme_apply)) }
            },
            dismissButton = { TextButton(onClick = { imported = null }) { Text(stringResource(R.string.ai_cancel)) } },
        )
    }
}

/** Offers the fallback, built-in themes and saved themes for a mode or a light/dark copy. */
@Composable
private fun ThemePicker(label: String, lib: ThemeLibraryData, id: String?, fallback: String, custom: Boolean = false, pick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = id?.let { i -> lib.saved.firstOrNull { it.id == i }?.theme?.name?.ifEmpty { null } ?: ThemePresets.all.firstOrNull { it.id == i }?.let { presetName(it) } }
    Row(
        Modifier.fillMaxWidth().clickable { open = true }
            .padding(horizontal = dimensionResource(R.dimen.settings_card_pad), vertical = dimensionResource(R.dimen.settings_row_pad)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(current ?: if (custom) stringResource(R.string.home_custom) else fallback, Modifier.weight(1f),
            textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(fallback) }, onClick = { open = false; pick(null) })
            ThemePresets.all.forEach { p -> DropdownMenuItem(text = { Text(presetName(p)) }, onClick = { open = false; pick(p.id) }) }
            lib.saved.forEach { s -> DropdownMenuItem(text = { Text(s.theme.name.ifEmpty { stringResource(R.string.theme_unnamed) }) }, onClick = { open = false; pick(s.id) }) }
        }
    }
}

/** Shares the interface style and six keyboard palettes between Themes and the typing playground. */
@Composable
internal fun AppearanceControls(settings: Settings, store: SettingsStore, onThemes: (() -> Unit)? = null) {
    val context = LocalContext.current
    val library = remember { ThemeLibrary.get(context) }
    val lib by library.state.collectAsState()
    val stored by store.themeFlow.collectAsState()
    val current = stored ?: Theme(settings.theme, settings.keyRadiusDp)
    val adjustments = checkNotNull(LocalPreviewAdjustments.current)
    val night = lib.editingNight()
    val theme = lib.forMode(null, current, night ?: LocalSystemDark.current)
    val gap = dimensionResource(R.dimen.settings_card_gap)
    if (onThemes == null) Section(null) {
        SwitchRow(R.string.theme_automatic, R.string.theme_automatic_desc, lib.automatic) { on ->
            adjustments.editingNight = null
            library.set { it.copy(automatic = on) }
        }
        if (night != null) {
            Inset {
                Label(stringResource(R.string.theme_edit_appearance))
                Choice(listOf(stringResource(R.string.theme_light), stringResource(R.string.theme_dark)), if (night) 1 else 0) {
                    adjustments.editingNight = it == 1
                }
            }
            val variant = lib.variant(night)
            val id = variant?.let { copy ->
                lib.saved.firstOrNull { it.theme.name == copy.name && it.theme.looksLike(copy) }?.id
                    ?: ThemePresets.all.firstOrNull { it.theme.looksLike(copy) }?.id
            }
            ThemePicker(stringResource(R.string.theme_choose_keyboard), lib, id, stringResource(R.string.theme_original), variant != null) { choice ->
                if (choice == null) library.reset(store, night)
                else lib.find(choice)?.let { chosen -> library.edit(store, night) { chosen } }
            }
        }
    }
    Section(null) {
        if (onThemes == null) {
            Inset {
                Label(stringResource(R.string.preview_appearance))
                Choice(listOf(stringResource(R.string.preview_system), stringResource(R.string.theme_light), stringResource(R.string.theme_dark)),
                    LocalSettingsAppearance.current, LocalSetSettingsAppearance.current)
            }
            RowDivider()
        }
        Inset {
            Label(stringResource(R.string.theme_interface_style))
            Choice(listOf(stringResource(R.string.theme_material), stringResource(R.string.theme_expressive)), if (settings.expressive) 1 else 0) { index ->
                store.set { it.copy(expressive = index == 1) }
            }
        }
    }
    Section(null) {
        Inset {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Label(stringResource(when (night) {
                    true -> R.string.theme_dark_palette
                    false -> R.string.theme_light_palette
                    null -> R.string.preview_palette
                })) }
                if (onThemes != null) TextButton(onClick = onThemes) { Text(stringResource(R.string.page_themes)) }
            }
            val palettes = remember { listOf(Theme()) + ThemePresets.all.filter { it.group == PresetGroup.CITY }.map { it.theme } }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(gap)) {
                for (row in palettes.chunked(3)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap / 2)) {
                        for (preset in row) {
                            val name = ThemePresets.all.firstOrNull { it.theme == preset }?.let { presetName(it) }
                                ?: stringResource(R.string.preview_default)
                            val active = theme.colors == preset.colors && theme.base == preset.base
                            val colors = MaterialTheme.colorScheme
                            Column(Modifier.weight(1f).selectable(active, role = Role.RadioButton) {
                                library.edit(store, night) { it.copy(base = preset.base, colors = preset.colors, name = preset.name) }
                            }, horizontalAlignment = Alignment.CenterHorizontally) {
                                val shape = RoundedCornerShape(dimensionResource(R.dimen.preview_mini_radius))
                                Box(Modifier.fillMaxWidth().border(2.dp, if (active) colors.primary else Color.Transparent, shape)
                                    .padding(4.dp), contentAlignment = Alignment.Center) {
                                    PaletteKeys(preset, night)
                                    if (active) Icon(painterResource(R.drawable.art_check), null,
                                        Modifier.size(dimensionResource(R.dimen.preview_tick)).background(colors.primary, CircleShape).padding(4.dp),
                                        tint = colors.onPrimary)
                                }
                                Text(name, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                                    color = if (active) colors.primary else colors.onSurfaceVariant,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/** Draws each palette as a small keyboard with a wide space bar and contrasting Enter key. */
@Composable
private fun PaletteKeys(theme: Theme, night: Boolean?) {
    val colors = previewPalette(theme, night)
    val shape = RoundedCornerShape(dimensionResource(R.dimen.preview_mini_radius) - 4.dp)
    Canvas(Modifier.fillMaxWidth().aspectRatio(2f).clip(shape).background(Color(colors.getValue(R.color.kb_background)))
        .border(1.dp, Color(colors.getValue(R.color.kb_ink)).copy(alpha = .1f), shape)) {
        val gap = size.width / 35f
        val radius = androidx.compose.ui.geometry.CornerRadius(gap)
        val pad = size.width / 13f
        val unit = (size.width - 2 * pad + gap) / 5f
        val row = (size.height - 2 * pad + gap) / 3f
        for (y in 0..2) for (x in 0..4) {
            if (y == 2 && (x == 2 || x == 4)) continue
            val role = when {
                y == 2 && x == 3 -> R.color.kb_accent
                y > 0 && (x == 0 || x == 4) -> R.color.kb_key_function
                else -> R.color.kb_key
            }
            val start = if (y == 2 && x == 3) 3.65f else x.toFloat()
            val units = if (y == 2 && x == 1) 2.65f else if (y == 2 && x == 3) 1.35f else 1f
            val top = androidx.compose.ui.geometry.Offset(pad + unit * start, pad + row * y)
            val cap = androidx.compose.ui.geometry.Size(unit * units - gap, row - gap)
            drawRoundRect(Color(colors.getValue(R.color.kb_key_shadow)), top.copy(y = top.y + 1.dp.toPx()), cap, radius)
            drawRoundRect(Color(colors.getValue(role)), top, cap, radius)
        }
    }
}

/** Shows an untrusted theme in the import confirmation before it becomes active. */
@Composable
private fun ImportPreview(theme: Theme, bitmap: Bitmap?, night: Boolean?) {
    val palette = previewPalette(theme, night)
    fun c(id: Int) = Color(palette.getValue(id))
    val radius = theme.keyRadiusDp.dp / 2
    val candidates = stringResource(R.string.theme_sample_chinese).split(' ')
    val rows = LETTER_ROWS
    val description = stringResource(R.string.theme_preview_desc)
    Box(
        Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(12.dp)).background(c(R.color.kb_background))
            .semantics { contentDescription = description },
    ) {
        bitmap?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = theme.imageOpacity / 100f)
        }
        Column(Modifier.fillMaxSize().padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                candidates.forEachIndexed { i, word ->
                    Text(
                        word,
                        Modifier.clip(RoundedCornerShape(50)).background(if (i == 0) c(R.color.kb_accent_container) else Color.Transparent).padding(horizontal = 8.dp, vertical = 2.dp),
                        color = if (i == 0) c(R.color.kb_on_accent_container) else c(R.color.kb_ink), fontSize = 13.sp,
                    )
                }
            }
            rows.forEachIndexed { r, row ->
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    row.forEachIndexed { k, key ->
                        val function = r == rows.lastIndex && (k == 0 || k == row.lastIndex)
                        val pressed = r == 1 && k == 2
                        val bg = when {
                            pressed -> c(R.color.kb_key_pressed)
                            function -> c(R.color.kb_key_function)
                            else -> c(R.color.kb_key)
                        }
                        Box(Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(radius)).background(bg), contentAlignment = Alignment.Center) {
                            Text(key, color = c(R.color.kb_ink), fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.weight(1.5f).fillMaxSize().clip(RoundedCornerShape(radius)).background(c(R.color.kb_key_function)))
                Box(Modifier.weight(5f).fillMaxSize().clip(RoundedCornerShape(radius)).background(c(R.color.kb_key)))
                Box(Modifier.weight(1.5f).fillMaxSize().clip(RoundedCornerShape(radius)).background(c(R.color.kb_accent)), contentAlignment = Alignment.Center) {
                    Text("↵", color = c(R.color.kb_on_accent), fontSize = 12.sp)
                }
            }
        }
    }
}

/** Picks a color for [role]: a swatch grid and a hex field, or back to the base's color. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorDialog(role: ColorRole, initial: Int, onPick: (Int?) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(ThemeFormat.formatColor(initial)) }
    val parsed = ThemeFormat.parseColor(text)
    EditorDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(role.label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SWATCHES.forEach { argb ->
                        Swatch(argb.toInt(), Modifier.size(32.dp).clickable { text = ThemeFormat.formatColor(argb.toInt()) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(text, { text = it.trim() }, Modifier.weight(1f), singleLine = true, label = { Text(stringResource(R.string.theme_color_hex)) }, isError = parsed == null)
                    Swatch(parsed ?: initial, Modifier.padding(start = 8.dp).size(40.dp))
                }
            }
        },
        confirmButton = { TextButton(enabled = parsed != null, onClick = { onPick(parsed); onDismiss() }) { Text(stringResource(R.string.theme_color_use)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { onPick(null); onDismiss() }) { Text(stringResource(R.string.theme_color_default)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.ai_cancel)) }
            }
        },
    )
}

/** Asks for the name a theme is saved under. */
@Composable
private fun NameDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    EditorDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.theme_save)) },
        text = { OutlinedTextField(name, { name = it.take(ThemeFormat.NAME_MAX) }, singleLine = true, label = { Text(stringResource(R.string.theme_name)) }) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name.trim()) }) { Text(stringResource(R.string.theme_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ai_cancel)) } },
    )
}

/** A round swatch of [argb] with a thin outline. */
@Composable
private fun Swatch(argb: Int, modifier: Modifier) {
    Box(modifier.clip(CircleShape).background(Color(argb)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
}

/** The name a built-in theme shows. */
@Composable
internal fun presetName(p: Preset): String = stringResource(
    when (p.id) {
        "builtin.light" -> R.string.theme_light
        "builtin.dark" -> R.string.theme_dark
        "builtin.dynamic" -> R.string.theme_dynamic_short
        "builtin.tokyo_night" -> R.string.theme_city_tokyo
        "builtin.kyoto" -> R.string.theme_city_kyoto
        "builtin.shanghai" -> R.string.theme_city_shanghai
        "builtin.taipei" -> R.string.theme_city_taipei
        else -> R.string.theme_city_sapporo
    },
)

/** The label of a theme color. */
private val ColorRole.label: Int
    get() = when (this) {
        ColorRole.BACKGROUND -> R.string.theme_role_background
        ColorRole.KEY -> R.string.theme_role_key
        ColorRole.FUNCTION_KEY -> R.string.theme_role_function
        ColorRole.PRESSED_KEY -> R.string.theme_role_pressed
        ColorRole.TEXT -> R.string.theme_role_text
        ColorRole.SECONDARY_TEXT -> R.string.theme_role_secondary
        ColorRole.ACCENT -> R.string.theme_role_accent
        ColorRole.ON_ACCENT -> R.string.theme_role_on_accent
        ColorRole.CANDIDATE -> R.string.theme_role_candidate
        ColorRole.CANDIDATE_TEXT -> R.string.theme_role_candidate_text
    }

/**
 * Reads a picture the person picked, at most [PICTURE_MAX] bytes, scaled to at most
 * [PICTURE_PX] pixels on its long side and re-encoded as PNG.
 * Returns: the PNG bytes, or null when it is too big or not an image.
 * Notes: IO thread; the file is untrusted (true boundary).
 */
private fun readPicture(context: android.content.Context, uri: Uri): ByteArray? = try {
    val bytes = context.contentResolver.openInputStream(uri)?.use { readCapped(it, PICTURE_MAX) } ?: return null
    reencode(bytes)
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

/** Decodes [bytes] as an image no larger than [PICTURE_PX] on its long side and encodes it as PNG; null when it is not an image. */
internal fun reencode(bytes: ByteArray): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PICTURE_PX) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    return ByteArrayOutputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); out.toByteArray() }
}

/**
 * Reads a theme file the person picked (at most [ThemeLibraryFormat.EXPORT_MAX] bytes).
 * Returns: the theme and its re-encoded picture, or null when it is not a theme.
 */
private fun readTheme(context: android.content.Context, uri: Uri): Pair<Theme, ByteArray?>? = try {
    val bytes = context.contentResolver.openInputStream(uri)?.use { readCapped(it, ThemeLibraryFormat.EXPORT_MAX) } ?: return null
    val text = String(bytes, Charsets.UTF_8)
    ThemeLibraryFormat.import(text)?.let { (t, image) -> t to image?.let(::reencode) }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

/** Reads [input] up to [max] bytes. Returns: the bytes, or null when there are more. */
internal fun readCapped(input: java.io.InputStream, max: Long): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(BUFFER)
    var total = 0L
    while (true) {
        val n = input.read(buf)
        if (n < 0) return out.toByteArray()
        total += n
        if (total > max) return null
        out.write(buf, 0, n)
    }
}

private const val OPACITY_STEP = 5
private const val RADIUS_STEP = 2
private const val PICTURE_PX = 2048
private const val PICTURE_MAX = 20L shl 20
private const val BUFFER = 64 * 1024
private const val EXPORT_NAME = "kotomo-theme.json"

/** The preview's letter rows (the bottom row is drawn apart). */
private val LETTER_ROWS = listOf("qwertyuiop", "asdfghjkl", "⇧zxcvbnm⌫").map { row -> row.map { it.toString() } }

/** The color dialog's swatches: Kotomo's own picks across hues, light to dark. */
private val SWATCHES = listOf(
    0xFFFFFFFF, 0xFFF3F4F6, 0xFFD1D5DB, 0xFF6B7280, 0xFF374151, 0xFF111827, 0xFF000000,
    0xFFFDE2E4, 0xFFF4A6B7, 0xFFE0457B, 0xFFB3243F, 0xFFFFE8CC, 0xFFF7B267, 0xFFE07A1F,
    0xFFFFF4BF, 0xFFF2D04B, 0xFFE1F3DC, 0xFF7CC47F, 0xFF2E7D4F, 0xFFD7EEF7, 0xFF62B6D9,
    0xFF1F6FA8, 0xFFE2E4FB, 0xFF8B93E8, 0xFF3451C7, 0xFFEADCF7, 0xFFA77BD8, 0xFF5B2A86,
)
