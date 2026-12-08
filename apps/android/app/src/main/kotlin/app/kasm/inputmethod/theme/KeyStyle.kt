package app.kasm.inputmethod.theme

import app.kasm.inputmethod.R

/** 键帽材质：CyIME 的视觉样式在 KASM 这边先落成实色、描边、霓虹、磨砂四档。 */
enum class KeyStyle(val key: String, val label: Int) {
    SOLID("solid", R.string.key_style_solid),
    OUTLINE("outline", R.string.key_style_outline),
    NEON("neon", R.string.key_style_neon),
    FROST("frost", R.string.key_style_frost);

    companion object {
        fun of(key: String?): KeyStyle = entries.firstOrNull { it.key == key } ?: SOLID
    }
}
