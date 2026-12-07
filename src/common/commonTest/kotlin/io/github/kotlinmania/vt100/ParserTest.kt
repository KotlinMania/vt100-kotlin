// port-lint: tests parser.rs
package io.github.kotlinmania.vt100

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ParserTest {
    @Test
    fun synopsisDocTest() {
        val parser = Parser.create(24, 80, 0)

        val screen = parser.screen().copy()
        parser.process("this text is \u001b[31mRED\u001b[m")
        assertEquals("", screen.contents())
        assertEquals(
            Color.Idx(1),
            parser.screen().cell(0, 13)?.fgcolor(),
        )

        val screen2 = parser.screen().copy()
        parser.process("\u001b[3D\u001b[32mGREEN")
        assertEquals(
            "\u001b[?25h\u001b[m\u001b[H\u001b[Jthis text is \u001b[32mGREEN",
            parser.screen().contentsFormatted().decodeToString(),
        )
        assertEquals(
            "\u001b[1;14H\u001b[32mGREEN",
            parser.screen().contentsDiff(screen2).decodeToString(),
        )
    }

    @Test
    fun parserHandlesCsiMoveAndColors() {
        val parser = Parser.create(10, 20, 0)
        parser.process("Hello\r\n\u001b[34mWorld\u001b[0m")

        assertEquals("Hello", parser.screen().rows(0, 5).first())
        val worldRow =
            parser
                .screen()
                .rows(0, 5)
                .drop(1)
                .first()
        assertEquals("World", worldRow)

        val cell = parser.screen().cell(1, 0)
        assertNotNull(cell)
        assertEquals(Color.Idx(4), cell.fgcolor())
    }

    @Test
    fun parserHandlesOscWindowTitleCallbacks() {
        var recordedTitle: String? = null
        val callbacks =
            object : Callbacks {
                override fun setWindowTitle(screen: Screen, title: ByteArray) {
                    recordedTitle = title.decodeToString()
                }
            }
        val parser = Parser(24, 80, 0, callbacks)
        parser.process("\u001b]2;My Terminal Window\u0007")

        assertEquals("My Terminal Window", recordedTitle)
    }

    @Test
    fun parserHandlesBellCallback() {
        var bellCount = 0
        val callbacks =
            object : Callbacks {
                override fun audibleBell(screen: Screen) {
                    bellCount++
                }
            }
        val parser = Parser(24, 80, 0, callbacks)
        parser.process("Alert\u0007\u0007")

        assertEquals(2, bellCount)
    }

    @Test
    fun parserDefaultAndWriteTrait() {
        val parser = Parser.default()
        assertEquals(Pair(24, 80), parser.screen().size())
        assertEquals(Pair(24, 80), parser.screenMut().size())
        assertNotNull(parser.callbacks())
        assertNotNull(parser.callbacksMut())

        val written = parser.write("Test".encodeToByteArray())
        assertEquals(4, written)
        parser.flush()
        assertEquals("Test", parser.screen().rows(0, 80).first())
    }

    @Test
    fun parserNewWithCallbacks() {
        val parser = Parser.newWithCallbacks(10, 20, 5, DefaultCallbacks)
        assertEquals(Pair(10, 20), parser.screen().size())
    }

    @Test
    fun parserHandlesSupplementaryUnicodeAndFormattedRoundtrip() {
        val emoji = "\uD83D\uDE00" // U+1F600 GRINNING FACE
        val parser = Parser.new(rows = 2, cols = 10, scrollbackLen = 0)
        parser.process("A${emoji}B")

        val screen = parser.screen()
        assertEquals("A${emoji}B", screen.contents())
        val emojiCell = screen.cell(0, 1)
        assertNotNull(emojiCell)
        assertEquals(emoji, emojiCell.contents())
        assertEquals(true, emojiCell.isWide())
        assertEquals(true, screen.cell(0, 2)?.isWideContinuation())
        assertEquals("B", screen.cell(0, 3)?.contents())

        val formatted = screen.contentsFormatted()
        val replay = Parser.new(rows = 2, cols = 10, scrollbackLen = 0)
        replay.process(formatted)
        assertEquals("A${emoji}B", replay.screen().contents())
    }

    @Test
    fun parserRejectsInvalidUtf8AndRecoversForFollowingAscii() {
        val unhandled = mutableListOf<Char>()
        val callbacks =
            object : Callbacks {
                override fun unhandledChar(screen: Screen, c: Char) {
                    unhandled.add(c)
                }
            }
        val parser = Parser.newWithCallbacks(rows = 2, cols = 20, scrollbackLen = 0, callbacks = callbacks)
        // Overlong 3-byte, UTF-16 surrogate, >U+10FFFF, and truncated 3-byte sequence followed by 'A'
        val invalid =
            byteArrayOf(
                0xE0.toByte(),
                0x80.toByte(),
                0xAF.toByte(),
                0xED.toByte(),
                0xA0.toByte(),
                0x80.toByte(),
                0xF4.toByte(),
                0x90.toByte(),
                0x80.toByte(),
                0x80.toByte(),
                0xE2.toByte(),
                0x82.toByte(),
                'A'.code.toByte(),
            )
        parser.process(invalid)

        assertEquals("A", parser.screen().contents())
        assertEquals(true, unhandled.isNotEmpty())
        assertEquals(true, unhandled.all { it == '\uFFFD' })
    }

    @Test
    fun parserHandlesSplitBufferOscStringTerminator() {
        val titles = mutableListOf<String>()
        val callbacks =
            object : Callbacks {
                override fun setWindowTitle(screen: Screen, title: ByteArray) {
                    titles.add(title.decodeToString())
                }
            }
        val parser = Parser.newWithCallbacks(rows = 2, cols = 10, scrollbackLen = 0, callbacks = callbacks)
        parser.process("\u001B]2;split-title\u001B")
        parser.process("\\ok")

        assertEquals(listOf("split-title"), titles)
        assertEquals("ok", parser.screen().contents())
    }

    @Test
    fun parserSaturatesHugeCsiParameters() {
        var capturedParam = -1
        val callbacks =
            object : Callbacks {
                override fun unhandledCsi(
                    screen: Screen,
                    intermediate1: Byte?,
                    intermediate2: Byte?,
                    params: List<IntArray>,
                    c: Char,
                ) {
                    capturedParam = params.firstOrNull()?.firstOrNull() ?: -1
                }
            }
        val parser = Parser.newWithCallbacks(rows = 2, cols = 10, scrollbackLen = 0, callbacks = callbacks)
        parser.process("\u001B[999999999999999999999z")
        assertEquals(65535, capturedParam)
    }
}
