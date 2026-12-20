package com.tksoft.shogigui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerNameReaderTest {
    private fun name(line: String): Pair<Boolean?, String?>? =
        PlayerNameReader.splitMark(PlayerNameReader.joinCjk(line))?.let { (side, rest) -> side to PlayerNameReader.cleanName(rest) }

    @Test fun marksDecideTheSide() {
        assertEquals(true to "miao4", name("▲ miao4"))
        assertEquals(false to "羽生善治", name("△ 羽 生 善 治"))
        assertEquals(true to "abc123", name("先手：abc123"))
        assertEquals(false to "藤井聡太", name("後手 藤 井 聡 太 (九段)"))
        // ▲ も △ も「A」に化ける: 先手か後手かは盤の上下で決める
        assertEquals(null to "pt-v0.0.3", name("A pt-v0.0.3"))
    }

    @Test fun notNames() {
        assertNull(name("持ち時間5:26"))
        assertNull(name("実戦3手詰です。将棋ウォーズで時間"))
        assertNull(name("34手目/ 127手"))
        assertEquals(true to null, name("▲ 持ち時間 5:26"))
        assertEquals(true to null, name("▲ 金 2"))
        // 盤の上の筋の数字「9 8 7 6 5 4 3 2 1」が化けたもの
        assertEquals(null to null, name("A &|F 4A 2 9"))
    }
}
