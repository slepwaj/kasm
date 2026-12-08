package app.kasm.inputmethod.settings.page

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import app.kasm.inputmethod.R
import app.kasm.inputmethod.core.store.ThemeChoice
import app.kasm.inputmethod.core.store.Themes
import app.kasm.inputmethod.settings.Settings
import app.kasm.inputmethod.settings.widget.ThemePreview
import app.kasm.inputmethod.theme.Appearance
import app.kasm.inputmethod.theme.CustomBackground
import app.kasm.inputmethod.theme.KeyShape
import app.kasm.inputmethod.theme.KeyStyle
import app.kasm.inputmethod.theme.Palette
import app.kasm.inputmethod.theme.TextSize

/**
 * 外观二级页（对应 PC 设置程序的「外观」页）：当前主题的预览、深浅色、主题卡片、候选字号。
 * 主题与键盘配色都来自 PC 的主题库，键盘、候选条、面板与浮动编辑条一起换。改了马上写设置，开着的键盘跟着重建。
 */
class AppearanceActivity : PageActivity() {
    override val title = R.string.page_appearance

    private var picking: String? = null

    override fun content(): List<View> {
        val settings = Settings.load(this)
        val dark = settings.appearance.dark(this)
        return listOf(
            spaced(preview(settings, dark), 8),
            ui.sectionTitle(R.string.section_appearance),
            ui.card(
                *Appearance.entries.map { appearance ->
                    ui.choice(appearance.label, appearance == settings.appearance) {
                        prefs.edit().putString(Settings.KEY_APPEARANCE, appearance.key).apply()
                        rebuild()
                    }
                }.toTypedArray(),
                ui.note(R.string.appearance_note),
            ),
            ui.sectionTitle(R.string.section_theme),
            themeGrid(settings, dark),
            ui.sectionTitle(R.string.section_text_size),
            ui.card(
                *TextSize.entries.map { size ->
                    ui.choice(size.label, size == settings.textSize) {
                        prefs.edit().putString(Settings.KEY_TEXT_SIZE, size.key).apply()
                        rebuild()
                    }
                }.toTypedArray(),
                ui.note(R.string.text_size_note),
            ),
            ui.sectionTitle(R.string.section_key_shape),
            ui.card(
                *KeyShape.entries.map { shape ->
                    ui.choice(shape.label, shape == settings.keyShape) {
                        prefs.edit().putString(Settings.KEY_KEY_SHAPE, shape.key).apply()
                        rebuild()
                    }
                }.toTypedArray(),
                ui.note(R.string.key_shape_note),
            ),
            ui.sectionTitle(R.string.section_key_style),
            ui.card(
                *KeyStyle.entries.map { style ->
                    ui.choice(style.label, style == settings.keyStyle) {
                        prefs.edit().putString(Settings.KEY_KEY_STYLE, style.key).apply()
                        rebuild()
                    }
                }.toTypedArray(),
                ui.note(R.string.key_style_note),
            ),
            ui.sectionTitle(R.string.section_custom_background),
            customBackgroundCard(),
        )
    }

    private fun customBackgroundCard(): View {
        val keyboard = CustomBackground.isSet(this, Settings.KEY_KEYBOARD_BACKGROUND)
        val keys = CustomBackground.isSet(this, Settings.KEY_KEY_BACKGROUND)
        val rows = mutableListOf<View>(
            backgroundRow(R.string.custom_keyboard_background, Settings.KEY_KEYBOARD_BACKGROUND, keyboard),
            backgroundRow(R.string.custom_key_background, Settings.KEY_KEY_BACKGROUND, keys),
        )
        if (keyboard || keys) {
            rows += ui.action(R.string.custom_background_clear, null) {
                CustomBackground.clear(this, Settings.KEY_KEYBOARD_BACKGROUND)
                CustomBackground.clear(this, Settings.KEY_KEY_BACKGROUND)
                rebuild()
            }
        }
        rows += ui.note(R.string.custom_background_note)
        return ui.card(*rows.toTypedArray())
    }

    private fun backgroundRow(title: Int, key: String, set: Boolean): View =
        ui.action(
            title,
            getString(if (set) R.string.custom_background_set else R.string.custom_background_unset),
        ) {
            pickImage(key)
        }

    private fun pickImage(key: String) {
        picking = key
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, REQUEST_IMAGE)
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_IMAGE) return
        val key = picking ?: return
        picking = null
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        if (CustomBackground.save(this, key, uri) == null) {
            Toast.makeText(this, R.string.custom_background_failed, Toast.LENGTH_SHORT).show()
        }
        rebuild()
    }


    /** 当前主题、外观与字号下的候选条和键盘，候选条按实际大小画。 */
    private fun preview(settings: Settings, dark: Boolean): View {
        val density = resources.displayMetrics.density
        val strip = Themes.preview(settings.theme, dark, density, settings.textSize.scale)
        return framed(ThemePreview(this, strip, Palette.of(settings.theme, dark), aspect = 0.42f, keyRadiusDp = 6f), selected = false)
    }

    /** 主题卡片两列排：缩小的预览加名字，选中的描品牌色边。 */
    private fun themeGrid(settings: Settings, dark: Boolean): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(4))
        }
        Themes.choices.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { i, theme ->
                row.addView(themeCard(theme, theme.id == settings.theme, dark), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (i == 1) marginStart = ui.dp(12)
                })
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = ui.dp(12) })
            column.addView(row)
        }
        return ui.card(column)
    }

    private fun themeCard(theme: ThemeChoice, selected: Boolean, dark: Boolean): View {
        val strip = Themes.preview(theme.id, dark, resources.displayMetrics.density * 0.62f, 1f)
        val preview = ThemePreview(this, strip, Palette.of(theme.id, dark), aspect = 0.4f, keyRadiusDp = 3f)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, ui.dp(14))
            setOnClickListener {
                prefs.edit().putString(Settings.KEY_THEME, theme.id).apply()
                rebuild()
            }
            addView(framed(preview, selected), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(ui.text(theme.name, 14f, if (selected) ui.colors.brand else ui.colors.text, bold = selected).apply {
                setPadding(0, ui.dp(8), 0, 0)
            })
        }
    }

    /** 圆角裁好的预览；选中时外面一圈品牌色。 */
    private fun framed(preview: View, selected: Boolean): View {
        val radius = 12f * resources.displayMetrics.density
        val border = if (selected) ui.dp(2) else maxOf(1, ui.dp(1) / 2)
        return FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = radius
                setColor(ui.colors.surface)
                setStroke(border, if (selected) ui.colors.brand else ui.colors.divider)
            }
            setPadding(border, border, border, border)
            clipToOutline = true
            addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private companion object {
        const val REQUEST_IMAGE = 701
    }
}
