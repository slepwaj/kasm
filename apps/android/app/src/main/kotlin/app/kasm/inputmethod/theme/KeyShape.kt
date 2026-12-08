package app.kasm.inputmethod.theme

import app.kasm.inputmethod.R

/** 键帽圆角：沿用 KASM 的圆角，或按 CyIME 的方形 / 直角皮肤收窄。 */
enum class KeyShape(val key: String, val label: Int) {
    ROUND("round", R.string.key_shape_round),
    SQUARE("square", R.string.key_shape_square),
    SHARP("sharp", R.string.key_shape_sharp);

    fun radius(density: Float, glass: Boolean): Float = when (this) {
        ROUND -> (if (glass) 10f else 7f) * density
        SQUARE -> 3f * density
        SHARP -> 1f * density
    }

    companion object {
        fun of(key: String?): KeyShape = entries.firstOrNull { it.key == key } ?: ROUND
    }
}
