package dev.clintdoes.pocketeditor.ui

import dev.clintdoes.pocketeditor.core.CaptionStyle
import dev.clintdoes.pocketeditor.core.TextStyle
import dev.clintdoes.pocketeditor.core.WordFocus

class TextLook(val id: String, val name: String, val style: TextStyle)

/** Ready-made text designs. Each is only a starting point: every part can be changed afterwards. */
object TextLooks {
    private const val BLACK = 0xFF000000.toInt(); private const val WHITE = -1; private const val WAX = 0xFFFFCB2E.toInt()
    val all = listOf(
        TextLook("plain", "Plain", TextStyle(shadow = .5f, shadowColor = 0x99000000.toInt())),
        TextLook("outline", "Outline", TextStyle(font = "montserrat", stroke = .16f)),
        TextLook("label", "Label", TextStyle(font = "poppins600", size = .06f, color = BLACK, box = WHITE, boxRound = .22f)),
        TextLook("tape", "Tape", TextStyle(font = "mona", size = .062f, color = BLACK, box = WAX, boxRound = .04f, boxPad = .4f)),
        TextLook("headline", "Headline", TextStyle(font = "anton", size = .15f, upper = true, leading = .92f)),
        TextLook("poster", "Poster", TextStyle(font = "bigshoulders", size = .19f, color = WAX, upper = true, leading = .82f)),
        TextLook("sticker", "Sticker", TextStyle(font = "luckiest", size = .11f, color = 0xFFFF5470.toInt(), stroke = .3f, strokeColor = WHITE, shadow = .7f, shadowBlur = .3f)),
        TextLook("comic", "Comic", TextStyle(font = "bangers", size = .13f, color = 0xFFFFE14A.toInt(), stroke = .14f, shadow = 1f, shadowBlur = 0f, shadowColor = 0xFFE0342B.toInt(), upper = true, slant = true)),
        TextLook("sunset", "Sunset", TextStyle(font = "unbounded", size = .085f, color = 0xFFFFD36B.toInt(), color2 = 0xFFFF4D6D.toInt(), shadow = .4f)),
        TextLook("ice", "Ice", TextStyle(font = "syne", size = .1f, color = WHITE, color2 = 0xFF7FD6FF.toInt(), shadow = .4f)),
        TextLook("neon", "Neon", TextStyle(font = "monoton", size = .1f, color = 0xFFFFE3F6.toInt(), glow = .9f, glowColor = 0xFFFF2FA6.toInt())),
        TextLook("glow", "Glow", TextStyle(font = "poppins", glow = .8f, glowColor = 0xFF39D0FF.toInt())),
        TextLook("marker", "Marker", TextStyle(font = "marker", size = .1f, color = WHITE, shadow = .3f)),
        TextLook("note", "Note", TextStyle(font = "caveat", size = .11f, color = BLACK, box = 0xFFFFF1A6.toInt(), boxRound = .05f)),
        TextLook("script", "Script", TextStyle(font = "pacifico", size = .1f, shadow = .5f)),
        TextLook("editorial", "Editorial", TextStyle(font = "instrument", size = .13f, leading = .95f)),
        TextLook("serif", "Serif", TextStyle(font = "gloock", size = .1f, leading = .98f)),
        TextLook("typed", "Typed", TextStyle(font = "typewriter", size = .062f, color = BLACK, box = 0xFFF3EEDF.toInt(), boxRound = 0f, boxPad = .35f)),
        TextLook("terminal", "Terminal", TextStyle(font = "vt323", size = .1f, color = 0xFF5CFF8A.toInt(), box = 0xE6000000.toInt(), boxRound = .05f, glow = .3f, glowColor = 0xFF5CFF8A.toInt())),
        TextLook("arcade", "Arcade", TextStyle(font = "pixel", size = .05f, color = 0xFFFFE14A.toInt(), shadow = 1f, shadowBlur = 0f, shadowColor = 0xFF3B1E9E.toInt())),
        TextLook("groovy", "Groovy", TextStyle(font = "shrikhand", size = .12f, color = 0xFFFF8A3D.toInt(), stroke = .1f, strokeColor = 0xFFFFF3D9.toInt(), shadow = .8f, shadowBlur = 0f, shadowColor = 0xFF7A2E1D.toInt())),
        TextLook("danfo", "Danfo", TextStyle(font = "danfo", size = .12f, color = BLACK, box = 0xFFFFC21A.toInt(), boxRound = 0f, boxPad = .3f, upper = true)),
        TextLook("horror", "Horror", TextStyle(font = "creepster", size = .13f, color = 0xFFD9282F.toInt(), stroke = .06f, glow = .3f, glowColor = 0xFF7A0008.toInt())),
        TextLook("old", "Old English", TextStyle(font = "blackletter", size = .13f)),
    )
}

/** Caption designs. The two to five word phrases and the moving highlight are what keep people reading. */
object CaptionLooks {
    private const val BLACK = 0xFF000000.toInt(); private const val WAX = 0xFFFFCB2E.toInt()
    private fun c(id: String, t: TextStyle, f: WordFocus, color: Int, y: Float = .7f, words: Int = 4, pop: Boolean = true, strong: Int = 0xFFFF7A3D.toInt()) = CaptionStyle(id, t, f, color, strong, y, words, pop)
    val all: List<Pair<String, CaptionStyle>> = listOf(
        "Punch" to c("punch", TextStyle(font = "montserrat", size = .082f, stroke = .17f, upper = true), WordFocus.COLOR, WAX),
        "Box" to c("box", TextStyle(font = "poppins", size = .075f, shadow = .3f), WordFocus.BOX, 0xFF7B4DFF.toInt()),
        "Big word" to c("bigword", TextStyle(font = "anton", size = .17f, stroke = .1f, upper = true), WordFocus.ONE_BY_ONE, WAX, .6f, 3),
        "Grow" to c("grow", TextStyle(font = "poppins", size = .078f, stroke = .14f), WordFocus.GROW, 0xFF4DFFA6.toInt()),
        "Clean" to c("clean", TextStyle(font = "poppins600", size = .056f, shadow = .5f), WordFocus.NONE, WAX, .82f, 7, false),
        "Bar" to c("bar", TextStyle(font = "mona", size = .05f, color = -1, box = 0xD9000000.toInt(), boxRound = .12f, boxPad = .4f), WordFocus.COLOR, WAX, .8f, 5, false),
        "Build" to c("build", TextStyle(font = "bebas", size = .13f, stroke = .08f, upper = true, leading = .9f), WordFocus.BUILD, WAX, .62f, 5),
        "Tape" to c("tape", TextStyle(font = "archivo", size = .062f, color = BLACK, box = WAX, boxRound = .02f, boxPad = .35f, upper = true), WordFocus.NONE, WAX, .74f, 4),
        "Comic" to c("comic", TextStyle(font = "bangers", size = .105f, stroke = .18f, upper = true), WordFocus.COLOR, 0xFFFF4D6D.toInt()),
        "Underline" to c("underline", TextStyle(font = "poppins600", size = .068f, shadow = .5f), WordFocus.UNDERLINE, 0xFF5CD6FF.toInt(), .74f, 5, false),
        "Story" to c("story", TextStyle(font = "instrument", size = .09f, shadow = .6f), WordFocus.NONE, WAX, .72f, 5, false),
        "Typed" to c("typed", TextStyle(font = "typewriter", size = .062f, color = BLACK, box = 0xFFF3EEDF.toInt(), boxRound = 0f, boxPad = .3f), WordFocus.BUILD, BLACK, .76f, 5, false, strong = 0xFFC0261F.toInt()),
    )
    fun style(id: String): CaptionStyle = (all.find { it.second.preset == id } ?: all.first()).second
}
