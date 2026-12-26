package net.perfectdreams.butterscotch.android.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import net.perfectdreams.butterscotch.android.settings.GamepadStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

// Pixel art look for the on-screen gamepad (GamepadStyle.PIXEL_ART): tall gray keycaps with dark outlines that sink
// in when pressed, while their label lights up. Everything is drawn on a cell grid scaled up to the element's size,
// with hard cell edges. Elements with a custom sprite keep their sprite in either style.

/** Which look the gamepad elements below use, provided by GameControls from the app settings. */
val LocalGamepadStyle = compositionLocalOf { GamepadStyle.NORMAL }

internal object PixelColors {
    val face = Color(0xFF797979)
    /** The thickness below a face. */
    val side = Color(0xFF3F3F3F)
    /** Outlines, idle labels and the joystick's base. */
    val edge = Color(0xFF2A2A2A)
    /** Labels while pressed. */
    val lit = Color(0xFFF7FF59)
    /** The hole the joystick's thumb moves in. */
    val hole = Color.Black
}

// ===[ Grid drawing ]===

/**
 * Lays a [cols]x[rows] cell grid centered in the draw area (square cells) and lets [block] paint cells.
 * Cell edges are snapped to whole pixels, so neighbouring translucent cells never overlap or leave seams.
 */
internal class CellPainter(private val scope: DrawScope, val cols: Int, val rows: Int) {
    val cellSize: Float = min(scope.size.width / cols, scope.size.height / rows)
    private val originX = (scope.size.width - cellSize * cols) / 2f
    private val originY = (scope.size.height - cellSize * rows) / 2f

    /** Paints the cells [x0]..[x1] of row [y]. May lie outside of the grid (a joystick thumb at its limit). */
    fun run(x0: Int, x1: Int, y: Int, color: Color) {
        val left = floor(originX + x0 * cellSize)
        val top = floor(originY + y * cellSize)
        val right = floor(originX + (x1 + 1) * cellSize)
        val bottom = floor(originY + (y + 1) * cellSize)
        scope.drawRect(color, Offset(left, top), Size(right - left, bottom - top))
    }

    /** Paints [shape] with its top left corner at [x], [y]. */
    fun shape(shape: PixelShape, x: Int, y: Int, color: Color) {
        for (run in shape.runs) run(x + run.x0, x + run.x1, y + run.y, color)
    }
}

/** A set of cells, kept as horizontal runs so that drawing takes a few dozen rectangles instead of thousands. */
class PixelShape(val width: Int, val height: Int, isSet: (x: Int, y: Int) -> Boolean) {
    class Run(val x0: Int, val x1: Int, val y: Int)

    val runs: List<Run> = buildList {
        for (y in 0 until height) {
            var x = 0
            while (x < width) {
                if (!isSet(x, y)) { x++; continue }
                val start = x
                while (x < width && isSet(x, y)) x++
                add(Run(start, x - 1, y))
            }
        }
    }
}

internal inline fun DrawScope.paintCells(cols: Int, rows: Int, block: CellPainter.() -> Unit) {
    CellPainter(this, cols, rows).block()
}

private fun inCircle(x: Int, y: Int, diameter: Int): Boolean {
    val c = (diameter - 1) / 2f
    val r = diameter / 2f
    val dx = x - c
    val dy = y - c
    return dx * dx + dy * dy <= r * r - r * 0.35f
}

private fun circle(diameter: Int) = PixelShape(diameter, diameter) { x, y -> inCircle(x, y, diameter) }

/** The outermost cells of the shape that [isSet] describes. It must be false outside of the grid. */
private fun outline(width: Int, height: Int, isSet: (x: Int, y: Int) -> Boolean) = PixelShape(width, height) { x, y ->
    isSet(x, y) && !(isSet(x - 1, y) && isSet(x + 1, y) && isSet(x, y - 1) && isSet(x, y + 1))
}

private fun ring(diameter: Int) = outline(diameter, diameter) { x, y -> inCircle(x, y, diameter) }

// ===[ Glyphs ]===

/** A 1-bit pixel picture, rows of '#' (set) and '.' (empty). */
class PixelGlyph(val rows: List<String>) {
    val shape = PixelShape(rows.maxOf { it.length }, rows.size) { x, y -> rows[y].getOrNull(x) == '#' }
    val width get() = shape.width
    val height get() = shape.height

    /** Every cell as a 2x2 block. */
    fun doubled() = PixelGlyph(rows.flatMap { row -> row.map { "$it$it" }.joinToString("").let { listOf(it, it) } })
}

object PixelIcons {
    val MENU = PixelGlyph(listOf(
        "#############",
        "#############",
        ".............",
        ".............",
        "#############",
        "#############",
        ".............",
        ".............",
        "#############",
        "#############",
    ))
    val FAST_FORWARD = PixelGlyph(listOf(
        "#...#...",
        "##..##..",
        "###.###.",
        "##..##..",
        "#...#...",
    )).doubled()
    val MOUSE = PixelGlyph(listOf(
        ".###.",
        "#.#.#",
        "#.#.#",
        "#####",
        "#...#",
        "#...#",
        ".###.",
    )).doubled()
    val DPAD = PixelGlyph(List(13) { y -> if (y in 4..8) "#".repeat(13) else "....#####...." })
    val JOYSTICK = PixelGlyph(listOf(
        "....#####....",
        "..##.....##..",
        ".#.........#.",
        ".#.........#.",
        "#.....#.....#",
        "#.....#.....#",
        "#...#####...#",
        "#.....#.....#",
        "#.....#.....#",
        ".#.........#.",
        ".#.........#.",
        "..##.....##..",
        "....#####....",
    ))
}

// 3x5 font for long labels (arrows and the home glyph are 5 wide). Labels are upper-cased first; Turkish letters fall
// back to their base letter, anything else unknown is drawn as '?'
private val SMALL_FONT: Map<Char, PixelGlyph> = mapOf(
    'A' to listOf(".#.", "#.#", "###", "#.#", "#.#"),
    'B' to listOf("##.", "#.#", "##.", "#.#", "##."),
    'C' to listOf(".##", "#..", "#..", "#..", ".##"),
    'D' to listOf("##.", "#.#", "#.#", "#.#", "##."),
    'E' to listOf("###", "#..", "##.", "#..", "###"),
    'F' to listOf("###", "#..", "##.", "#..", "#.."),
    'G' to listOf(".##", "#..", "#.#", "#.#", ".##"),
    'H' to listOf("#.#", "#.#", "###", "#.#", "#.#"),
    'I' to listOf("###", ".#.", ".#.", ".#.", "###"),
    'J' to listOf("..#", "..#", "..#", "#.#", ".#."),
    'K' to listOf("#.#", "#.#", "##.", "#.#", "#.#"),
    'L' to listOf("#..", "#..", "#..", "#..", "###"),
    'M' to listOf("#.#", "###", "###", "#.#", "#.#"),
    'N' to listOf("##.", "#.#", "#.#", "#.#", "#.#"),
    'O' to listOf(".#.", "#.#", "#.#", "#.#", ".#."),
    'P' to listOf("##.", "#.#", "##.", "#..", "#.."),
    'Q' to listOf(".#.", "#.#", "#.#", "##.", ".##"),
    'R' to listOf("##.", "#.#", "##.", "#.#", "#.#"),
    'S' to listOf(".##", "#..", ".#.", "..#", "##."),
    'T' to listOf("###", ".#.", ".#.", ".#.", ".#."),
    'U' to listOf("#.#", "#.#", "#.#", "#.#", "###"),
    'V' to listOf("#.#", "#.#", "#.#", "#.#", ".#."),
    'W' to listOf("#.#", "#.#", "###", "###", "#.#"),
    'X' to listOf("#.#", "#.#", ".#.", "#.#", "#.#"),
    'Y' to listOf("#.#", "#.#", ".#.", ".#.", ".#."),
    'Z' to listOf("###", "..#", ".#.", "#..", "###"),
    '0' to listOf("###", "#.#", "#.#", "#.#", "###"),
    '1' to listOf(".#.", "##.", ".#.", ".#.", "###"),
    '2' to listOf("##.", "..#", ".#.", "#..", "###"),
    '3' to listOf("##.", "..#", ".#.", "..#", "##."),
    '4' to listOf("#.#", "#.#", "###", "..#", "..#"),
    '5' to listOf("###", "#..", "##.", "..#", "##."),
    '6' to listOf(".##", "#..", "###", "#.#", "###"),
    '7' to listOf("###", "..#", ".#.", ".#.", ".#."),
    '8' to listOf("###", "#.#", "###", "#.#", "###"),
    '9' to listOf("###", "#.#", "###", "..#", "##."),
    '-' to listOf("...", "...", "###", "...", "..."),
    '+' to listOf("...", ".#.", "###", ".#.", "..."),
    '.' to listOf(".", ".", ".", ".", "#"),
    '/' to listOf("..#", "..#", ".#.", "#..", "#.."),
    '?' to listOf("##.", "..#", ".#.", "...", ".#."),
    ' ' to listOf("..", "..", "..", "..", ".."),
    '←' to listOf("..#..", ".#...", "#####", ".#...", "..#.."),
    '→' to listOf("..#..", "...#.", "#####", "...#.", "..#.."),
    '↑' to listOf("..#..", ".###.", "#.#.#", "..#..", "..#.."),
    '↓' to listOf("..#..", "..#..", "#.#.#", ".###.", "..#.."),
    '⌂' to listOf("..#..", ".#.#.", "#...#", "#...#", "#####"),
).mapValues { PixelGlyph(it.value) }

// 5x7 font for short labels
private val FONT: Map<Char, PixelGlyph> = mapOf(
    'A' to listOf(".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
    'B' to listOf("####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."),
    'C' to listOf(".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."),
    'D' to listOf("####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####."),
    'E' to listOf("#####", "#....", "#....", "####.", "#....", "#....", "#####"),
    'F' to listOf("#####", "#....", "#....", "####.", "#....", "#....", "#...."),
    'G' to listOf(".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".###."),
    'H' to listOf("#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
    'I' to listOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "#####"),
    'J' to listOf("..###", "...#.", "...#.", "...#.", "...#.", "#..#.", ".##.."),
    'K' to listOf("#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"),
    'L' to listOf("#....", "#....", "#....", "#....", "#....", "#....", "#####"),
    'M' to listOf("#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#"),
    'N' to listOf("#...#", "##..#", "#.#.#", "#.#.#", "#..##", "#...#", "#...#"),
    'O' to listOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
    'P' to listOf("####.", "#...#", "#...#", "####.", "#....", "#....", "#...."),
    'Q' to listOf(".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"),
    'R' to listOf("####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"),
    'S' to listOf(".####", "#....", "#....", ".###.", "....#", "....#", "####."),
    'T' to listOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."),
    'U' to listOf("#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
    'V' to listOf("#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#.."),
    'W' to listOf("#...#", "#...#", "#...#", "#.#.#", "#.#.#", "##.##", "#...#"),
    'X' to listOf("#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#"),
    'Y' to listOf("#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."),
    'Z' to listOf("#####", "....#", "...#.", "..#..", ".#...", "#....", "#####"),
    '0' to listOf(".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###."),
    '1' to listOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
    '2' to listOf(".###.", "#...#", "....#", "..##.", ".#...", "#....", "#####"),
    '3' to listOf(".###.", "#...#", "....#", "..##.", "....#", "#...#", ".###."),
    '4' to listOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
    '5' to listOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
    '6' to listOf(".###.", "#....", "#....", "####.", "#...#", "#...#", ".###."),
    '7' to listOf("#####", "....#", "...#.", "..#..", "..#..", "..#..", "..#.."),
    '8' to listOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
    '9' to listOf(".###.", "#...#", "#...#", ".####", "....#", "....#", ".###."),
    '←' to listOf(".....", "..#..", ".#...", "#####", ".#...", "..#..", "....."),
    '→' to listOf(".....", "..#..", "...#.", "#####", "...#.", "..#..", "....."),
    '↑' to listOf("..#..", ".###.", "#.#.#", "..#..", "..#..", "..#..", "..#.."),
    '↓' to listOf("..#..", "..#..", "..#..", "..#..", "#.#.#", ".###.", "..#.."),
).mapValues { PixelGlyph(it.value) }

/** The keys the games are played with, drawn bolder than the fonts. */
private val BIG_GLYPHS: Map<Char, PixelGlyph> = mapOf(
    'Z' to listOf(
        "#######",
        "#######",
        ".....##",
        "....##.",
        "...##..",
        "..##...",
        ".##....",
        "#######",
        "#######",
    ),
    'X' to listOf(
        "##...##",
        "##...##",
        ".##.##.",
        ".##.##.",
        "..###..",
        ".##.##.",
        ".##.##.",
        "##...##",
        "##...##",
    ),
    'C' to listOf(
        ".#####.",
        "#######",
        "##...##",
        "##.....",
        "##.....",
        "##.....",
        "##...##",
        "#######",
        ".#####.",
    ),
    '↑' to listOf(
        "....#....",
        "...###...",
        "..#####..",
        ".##.#.##.",
        "....#....",
        "....#....",
        "....#....",
        "....#....",
    ),
    '↓' to listOf(
        "....#....",
        "....#....",
        "....#....",
        "....#....",
        ".##.#.##.",
        "..#####..",
        "...###...",
        "....#....",
    ),
    '←' to listOf(
        "........",
        "...#....",
        "..##....",
        ".##.....",
        "########",
        ".##.....",
        "..##....",
        "...#....",
        "........",
    ),
    '→' to listOf(
        "........",
        "....#...",
        "....##..",
        ".....##.",
        "########",
        ".....##.",
        "....##..",
        "....#...",
        "........",
    ),
).mapValues { PixelGlyph(it.value) }

private val TURKISH_FALLBACK = mapOf('Ç' to 'C', 'Ş' to 'S', 'Ğ' to 'G', 'İ' to 'I', 'Ö' to 'O', 'Ü' to 'U')

/** [text] as one glyph, in the biggest of the fonts above that suits its length. */
fun pixelText(text: String): PixelGlyph {
    val chars = text.uppercase(Locale.ROOT).map { TURKISH_FALLBACK[it] ?: it }
    if (chars.isEmpty()) return PixelGlyph(listOf(""))
    if (chars.size == 1) (BIG_GLYPHS[chars[0]] ?: FONT[chars[0]]?.doubled())?.let { return it }
    if (chars.size == 2 && chars.all { it in FONT }) return joinGlyphs(chars.map { FONT.getValue(it) })
    val small = joinGlyphs(chars.map { SMALL_FONT[it] ?: SMALL_FONT.getValue('?') })
    return if (chars.size <= 2) small.doubled() else small
}

/** Glyphs of the same height next to each other, 1 cell apart. */
private fun joinGlyphs(glyphs: List<PixelGlyph>) =
    PixelGlyph(glyphs.first().rows.indices.map { y -> glyphs.joinToString(".") { it.rows[y] } })

// ===[ Elements ]===

private const val KEY_CELLS = 23
private const val SQUARE_CELLS = 21

/** How far keycaps stand out. Pressed ones are still [PRESSED_DEPTH] high. */
private const val DEPTH = 6
private const val PRESSED_DEPTH = 1

/** A square keycap of [size] cells: softly rounded for the game's keys, almost sharp corners for the others. */
private class Keycap(val size: Int, rounded: Boolean) {
    private val isFace = { x: Int, y: Int ->
        val dx = minOf(x, size - 1 - x)
        val dy = minOf(y, size - 1 - y)
        dx >= 0 && dy >= 0 && if (rounded) dx + dy >= 4 || (dx + dy == 3 && dx > 0 && dy > 0) else dx + dy >= 1
    }
    val face = PixelShape(size, size, isFace)
    val faceOutline = outline(size, size, isFace)
    val raised = Body(DEPTH)
    val pressed = Body(PRESSED_DEPTH)

    /** The face together with its [depth] cells of thickness. */
    inner class Body(val depth: Int) {
        private val isBody = { x: Int, y: Int -> (0..depth).any { isFace(x, y - it) } }
        val shape = PixelShape(size, size + depth, isBody)
        val outline = outline(size, size + depth, isBody)
    }
}

/** Keycap with [glyph] on it, which lights up while [pressed]. The grid grows for labels that wouldn't fit. */
@Composable
fun PixelButtonFace(
    glyph: PixelGlyph,
    pressed: Boolean,
    modifier: Modifier = Modifier.fillMaxSize(),
    // Letters and arrows are rounded, icons and longer labels aren't
    rounded: Boolean = glyph.width <= 10,
) {
    val keycap = remember(glyph, rounded) {
        val size = maxOf(if (rounded) KEY_CELLS else SQUARE_CELLS, glyph.width + 8)
        // Same parity as the glyph, so it can be centered
        Keycap(if ((size - glyph.width) % 2 == 0) size else size + 1, rounded)
    }
    Canvas(modifier) {
        paintCells(keycap.size, keycap.size + DEPTH) {
            val body = if (pressed) keycap.pressed else keycap.raised
            val top = DEPTH - body.depth
            shape(body.shape, 0, top, PixelColors.side)
            shape(keycap.face, 0, top, PixelColors.face)
            shape(body.outline, 0, top, PixelColors.edge)
            shape(keycap.faceOutline, 0, top, PixelColors.edge)
            shape(
                glyph.shape, (keycap.size - glyph.width) / 2, top + (keycap.size - glyph.height) / 2,
                if (pressed) PixelColors.lit else PixelColors.edge,
            )
        }
    }
}

private const val JOYSTICK_CELLS = 27
private const val JOYSTICK_WALL = 4
private const val THUMB_CELLS = 15
/** How many cells the thumb moves when pushed all the way. */
private const val THUMB_TRAVEL = 5
private val JOYSTICK_BASE = circle(JOYSTICK_CELLS)
private val JOYSTICK_HOLE = circle(JOYSTICK_CELLS - 2 * JOYSTICK_WALL)
private val THUMB_EDGE = circle(THUMB_CELLS)
private val THUMB = circle(THUMB_CELLS - 2)
private val THUMB_RING = ring(THUMB_CELLS - 6)

/**
 * A thumb that moves in whole cell steps over a dark hole. [thumbOffset] is the thumb displacement in pixels (as the
 * normal joystick tracks it, up to the base's radius); this thumb moves less, to stay on the base.
 */
fun DrawScope.drawPixelJoystick(thumbOffset: Offset, drawBase: Boolean, drawThumb: Boolean, holding: Boolean) {
    paintCells(JOYSTICK_CELLS, JOYSTICK_CELLS) {
        if (drawBase) {
            shape(JOYSTICK_BASE, 0, 0, PixelColors.edge)
            shape(JOYSTICK_HOLE, JOYSTICK_WALL, JOYSTICK_WALL, PixelColors.hole)
        }
        if (drawThumb) {
            val radius = cellSize * JOYSTICK_CELLS / 2f
            val x = (JOYSTICK_CELLS - THUMB_CELLS) / 2 + (thumbOffset.x / radius * THUMB_TRAVEL).roundToInt()
            val y = (JOYSTICK_CELLS - THUMB_CELLS) / 2 + (thumbOffset.y / radius * THUMB_TRAVEL).roundToInt()
            shape(THUMB_EDGE, x, y, PixelColors.edge)
            shape(THUMB, x + 1, y + 1, PixelColors.face)
            shape(THUMB_RING, x + 3, y + 3, if (holding) PixelColors.lit else PixelColors.edge)
        }
    }
}

private const val DPAD_CELLS = 27
private const val DPAD_DEPTH = 2
private const val DPAD_ARM = 9
private const val DPAD_LO = (DPAD_CELLS - DPAD_ARM) / 2
private const val DPAD_HI = DPAD_LO + DPAD_ARM - 1
private const val DPAD_DOT = 5

private fun inDPad(x: Int, y: Int): Boolean {
    fun arm(along: Int, across: Int): Boolean {
        val fromEnd = minOf(along, DPAD_CELLS - 1 - along)
        val fromSide = minOf(across - DPAD_LO, DPAD_HI - across)
        return fromEnd >= 0 && fromSide >= 0 && fromEnd + fromSide >= 1
    }
    return arm(x, y) || arm(y, x)
}

private fun inDPadBody(x: Int, y: Int) = (0..DPAD_DEPTH).any { inDPad(x, y - it) }

private val DPAD = PixelShape(DPAD_CELLS, DPAD_CELLS, ::inDPad)
private val DPAD_OUTLINE = outline(DPAD_CELLS, DPAD_CELLS, ::inDPad)
private val DPAD_BODY = PixelShape(DPAD_CELLS, DPAD_CELLS + DPAD_DEPTH, ::inDPadBody)
private val DPAD_BODY_OUTLINE = outline(DPAD_CELLS, DPAD_CELLS + DPAD_DEPTH, ::inDPadBody)
private val DPAD_CENTER = ring(DPAD_DOT)

/** An arrow near the end of an arm, pointing outwards. [cell] gives the distance from that end and the position across. */
private fun dpadArrow(cell: (x: Int, y: Int) -> Pair<Int, Int>) = PixelShape(DPAD_CELLS, DPAD_CELLS) { x, y ->
    val (fromEnd, across) = cell(x, y)
    val row = fromEnd - 3
    row in 0..2 && abs(across - DPAD_CELLS / 2) <= row
}

private val DPAD_UP = dpadArrow { x, y -> y to x }
private val DPAD_DOWN = dpadArrow { x, y -> DPAD_CELLS - 1 - y to x }
private val DPAD_LEFT = dpadArrow { x, y -> x to y }
private val DPAD_RIGHT = dpadArrow { x, y -> DPAD_CELLS - 1 - x to y }

/** Cross shaped d-pad, the arrows of held arms sink in and light up. */
fun DrawScope.drawPixelDPad(upHeld: Boolean, downHeld: Boolean, leftHeld: Boolean, rightHeld: Boolean) {
    paintCells(DPAD_CELLS, DPAD_CELLS + DPAD_DEPTH) {
        shape(DPAD_BODY, 0, 0, PixelColors.side)
        shape(DPAD, 0, 0, PixelColors.face)
        shape(DPAD_BODY_OUTLINE, 0, 0, PixelColors.edge)
        shape(DPAD_OUTLINE, 0, 0, PixelColors.edge)
        shape(DPAD_CENTER, (DPAD_CELLS - DPAD_DOT) / 2, (DPAD_CELLS - DPAD_DOT) / 2, PixelColors.edge)
        fun arrow(shape: PixelShape, held: Boolean) =
            shape(shape, 0, if (held) 1 else 0, if (held) PixelColors.lit else PixelColors.edge)
        arrow(DPAD_UP, upHeld)
        arrow(DPAD_DOWN, downHeld)
        arrow(DPAD_LEFT, leftHeld)
        arrow(DPAD_RIGHT, rightHeld)
    }
}
