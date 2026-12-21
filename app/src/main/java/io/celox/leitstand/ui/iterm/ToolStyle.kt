package io.celox.leitstand.ui.iterm

import android.graphics.Path as AndroidPath
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import io.celox.leitstand.iterm.Tool

/**
 * Official brand mark and accessible colour of a coding tool: one tone for the dark and one for
 * the light scheme, each at least 3:1 against `surfaceContainer` (pinned in ToolStyleTest).
 */
data class ToolStyle(val icon: ImageVector, val dark: Color, val light: Color)

fun toolStyle(tool: Tool): ToolStyle = when (tool) {
    Tool.Claude -> ToolStyle(ClaudeLogo, dark = Color(0xFFF0965A), light = Color(0xFFB4501C))
    Tool.Codex -> ToolStyle(CodexLogo, dark = Color(0xFF6FD39A), light = Color(0xFF1F7A45))
    Tool.Agy -> ToolStyle(AntigravityLogo, dark = Color(0xFF8AB4F8), light = Color(0xFF2F5FC4))
    Tool.Shell -> ToolStyle(Icons.Filled.Terminal, dark = Color(0xFFBFC8CB), light = Color(0xFF5A6366))
}

/** The tool's colour for the current scheme (dark when the surface is dark). */
@Composable
fun toolColor(tool: Tool): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return toolStyle(tool).let { if (dark) it.dark else it.light }
}

fun toolGlyphTag(tabId: String) = "tool-glyph-$tabId"

private val Ink = SolidColor(Color.Black)

private fun svgVector(
    name: String,
    pathData: String,
    fillType: PathFillType = PathFillType.NonZero,
): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
    addPath(
        pathData = PathParser().parsePathString(pathData).toNodes(),
        pathFillType = fillType,
        fill = Ink,
    )
}.build()

private const val CLAUDE_PATH_DATA =
    "M4.709 15.955 l4.72 -2.647 .08 -.23 -.08 -.128 H9.2 l-.79 -.048 -2.698 -.073 -2.339 -.097 " +
    "-2.266 -.122 -.571 -.121 L0 11.784 l.055 -.352 .48 -.321 .686 .06 1.52 .103 2.278 .158 1.6" +
    "52 .097 2.449 .255 h.389 l.055 -.157 -.134 -.098 -.103 -.097 -2.358 -1.596 -2.552 -1.688 -" +
    "1.336 -.972 -.724 -.491 -.364 -.462 -.158 -1.008 .656 -.722 .881 .06 .225 .061 .893 .686 1" +
    ".908 1.476 2.491 1.833 .365 .304 .145 -.103 .019 -.073 -.164 -.274 -1.355 -2.446 -1.446 -2" +
    ".49 -.644 -1.032 -.17 -.619 a2.97 2.97 0 0 1 -.104 -.729 L6.283 .134 6.696 0 l.996 .134 .4" +
    "2 .364 .62 1.414 1.002 2.229 1.555 3.03 .456 .898 .243 .832 .091 .255 h.158 V9.01 l.128 -1" +
    ".706 .237 -2.095 .23 -2.695 .08 -.76 .376 -.91 .747 -.492 .584 .28 .48 .685 -.067 .444 -.2" +
    "86 1.851 -.559 2.903 -.364 1.942 h.212 l.243 -.242 .985 -1.306 1.652 -2.064 .73 -.82 .85 -" +
    ".904 .547 -.431 h1.033 l.76 1.129 -.34 1.166 -1.064 1.347 -.881 1.142 -1.264 1.7 -.79 1.36" +
    " .073 .11 .188 -.02 2.856 -.606 1.543 -.28 1.841 -.315 .833 .388 .091 .395 -.328 .807 -1.9" +
    "69 .486 -2.309 .462 -3.439 .813 -.042 .03 .049 .061 1.549 .146 .662 .036 h1.622 l3.02 .225" +
    " .79 .522 .474 .638 -.079 .485 -1.215 .62 -1.64 -.389 -3.829 -.91 -1.312 -.329 h-.182 v.11" +
    " l1.093 1.068 2.006 1.81 2.509 2.33 .127 .578 -.322 .455 -.34 -.049 -2.205 -1.657 -.851 -." +
    "747 -1.926 -1.62 h-.128 v.17 l.444 .649 2.345 3.521 .122 1.08 -.17 .353 -.608 .213 -.668 -" +
    ".122 -1.374 -1.925 -1.415 -2.167 -1.143 -1.943 -.14 .08 -.674 7.254 -.316 .37 -.729 .28 -." +
    "607 -.461 -.322 -.747 .322 -1.476 .389 -1.924 .315 -1.53 .286 -1.9 .17 -.632 -.012 -.042 -" +
    ".14 .018 -1.434 1.967 -2.18 2.945 -1.726 1.845 -.414 .164 -.717 -.37 .067 -.662 .401 -.589" +
    " 2.388 -3.036 1.44 -1.882 .93 -1.086 -.006 -.158 h-.055 L4.132 18.56 l-1.13 .146 -.487 -.4" +
    "56 .061 -.746 .231 -.243 1.908 -1.312 -.006 .006z"

private const val CODEX_PATH_DATA =
    "M8.086 .457 a6.105 6.105 0 0 1 3.046 -.415 c1.333 .153 2.521 .72 3.564 1.7 a.117 .117 0 0 " +
    "0 .107 .029 c1.408 -.346 2.762 -.224 4.061 .366 l.063 .03 .154 .076 c1.357 .703 2.33 1.77 " +
    "2.918 3.198 .278 .679 .418 1.388 .421 2.126 a5.655 5.655 0 0 1 -.18 1.631 .167 .167 0 0 0 " +
    ".04 .155 5.982 5.982 0 0 1 1.578 2.891 c.385 1.901 -.01 3.615 -1.183 5.14 l-.182 .22 a6.06" +
    "3 6.063 0 0 1 -2.934 1.851 .162 .162 0 0 0 -.108 .102 c-.255 .736 -.511 1.364 -.987 1.992 " +
    "-1.199 1.582 -2.962 2.462 -4.948 2.451 -1.583 -.008 -2.986 -.587 -4.21 -1.736 a.145 .145 0" +
    " 0 0 -.14 -.032 c-.518 .167 -1.04 .191 -1.604 .185 a5.924 5.924 0 0 1 -2.595 -.622 6.058 6" +
    ".058 0 0 1 -2.146 -1.781 c-.203 -.269 -.404 -.522 -.551 -.821 a7.74 7.74 0 0 1 -.495 -1.28" +
    "3 6.11 6.11 0 0 1 -.017 -3.064 .166 .166 0 0 0 .008 -.074 .115 .115 0 0 0 -.037 -.064 5.95" +
    "8 5.958 0 0 1 -1.38 -2.202 5.196 5.196 0 0 1 -.333 -1.589 6.915 6.915 0 0 1 .188 -2.132 c." +
    "45 -1.484 1.309 -2.648 2.577 -3.493 .282 -.188 .55 -.334 .802 -.438 .286 -.12 .573 -.22 .8" +
    "61 -.304 a.129 .129 0 0 0 .087 -.087 A6.016 6.016 0 0 1 5.635 2.31 C6.315 1.464 7.132 .846" +
    " 8.086 .457zM7.532 7.494 L10.615 12.000 L7.532 16.506 A1.25 1.25 0 0 1 5.468 15.094 L7.585" +
    " 12.000 L5.468 8.906 A1.25 1.25 0 0 1 7.532 7.494ZM12.600 14.450 H17.900 A1.15 1.15 0 0 1 " +
    "17.900 16.750 H12.600 A1.15 1.15 0 0 1 12.600 14.450Z"

private const val AGY_PATH_DATA =
    "M21.751 22.607 c1.34 1.005 3.35 .335 1.508 -1.508 C17.73 15.74 18.904 1 12.037 1 5.17 1 6." +
    "342 15.74 .815 21.1 c-2.01 2.009 .167 2.511 1.507 1.506 5.192 -3.517 4.857 -9.714 9.715 -9" +
    ".714 4.857 0 4.522 6.197 9.714 9.715z"

/** Official Claude starburst mark (24x24). */
internal val ClaudeLogo: ImageVector = svgVector(
    name = "Leitstand.ClaudeLogo",
    pathData = CLAUDE_PATH_DATA,
)

/**
 * OpenAI Codex mark (scalloped blossom cloud with a `>_` prompt cutout, 24x24). The cutout is
 * drawn heavier than the original (2.5 instead of ~1.7 units) so it stays readable at the
 * 20 dp of the tab list; the cloud outline is unchanged.
 */
internal val CodexLogo: ImageVector = svgVector(
    name = "Leitstand.CodexLogo",
    fillType = PathFillType.EvenOdd,
    pathData = CODEX_PATH_DATA,
)

/** Official Google Antigravity A-arch swoosh mark (24x24). */
internal val AntigravityLogo: ImageVector = svgVector(
    name = "Leitstand.AntigravityLogo",
    pathData = AGY_PATH_DATA,
)

/**
 * Returns a 24×24 native [AndroidPath] for [tool]'s official brand emblem (with [AndroidPath.FillType.EVEN_ODD]
 * on Codex so its `>_` prompt cutout stays crisp at any scale), or null for [Tool.Shell].
 */
fun toolAndroidPath(tool: Tool): AndroidPath? {
    val (data, evenOdd) = when (tool) {
        Tool.Claude -> CLAUDE_PATH_DATA to false
        Tool.Codex -> CODEX_PATH_DATA to true
        Tool.Agy -> AGY_PATH_DATA to false
        Tool.Shell -> return null
    }
    return AndroidPath(PathParser().parsePathString(data).toPath().asAndroidPath()).apply {
        fillType = if (evenOdd) AndroidPath.FillType.EVEN_ODD else AndroidPath.FillType.WINDING
    }
}
