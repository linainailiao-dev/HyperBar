package com.hyperlyric.status.lyric

import com.hyperlyric.status.model.AnimationMode
import com.hyperlyric.status.model.IslandAvoidanceMode
import com.hyperlyric.status.model.TrackMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricEngineUnitTest {

    @Test
    fun parseCombined_mergesSeparateLrcAndTlyricWithTolerance() {
        val mainLrc = """
            [00:10.00]夢ならばどれほどよかったでしょう
            [00:15.20]未だにあなたのことを夢にみる
            [00:20.00]忘れた物を取りに帰るように
        """.trimIndent()
        val transLrc = """
            [00:10.12]如果这一切都是梦境该有多好
            [00:15.10]至今我仍会时常在梦中见到你
            [00:20.05]就像回家取回遗落的东西一般
        """.trimIndent()

        val track = LrcParser.parseCombined(
            trackKey = "lemon|kenshi",
            title = "Lemon",
            artist = "米津玄師",
            source = "网易云双语词库",
            mainLrc = mainLrc,
            transLrc = transLrc,
            durationMs = 255_000L
        )

        assertNotNull(track)
        assertEquals(3, track!!.lines.size)
        assertEquals("夢ならばどれほどよかったでしょう", track.lines[0].main)
        assertEquals("如果这一切都是梦境该有多好", track.lines[0].sub)
        assertEquals(15_200L, track.lines[0].endTimeMs)

        assertEquals(-1, track.findLineIndexAt(5_000L))
        assertEquals(0, track.findLineIndexAt(12_000L))
        assertEquals(1, track.findLineIndexAt(15_200L))
        assertEquals(2, track.findLineIndexAt(22_000L))
    }

    @Test
    fun parseCombined_supportsYrcWordKaraokeAndTranslation() {
        val yrc = """
            [1000,3000](1000,1000,0)Hello (2000,2000,0)World
            [4000,2000](4000,2000,0)Again
        """.trimIndent()
        val trans = """
            [00:01.05]你好世界
            [00:04.00]再一次
        """.trimIndent()

        val track = LrcParser.parseCombined(
            trackKey = "k",
            title = "Test",
            artist = "Artist",
            source = "网易云逐字双语",
            mainLrc = null,
            transLrc = trans,
            yrcLrc = yrc
        )

        assertNotNull(track)
        assertEquals(2, track!!.lines.size)
        assertEquals("Hello World", track.lines[0].main)
        assertEquals("你好世界", track.lines[0].sub)
        assertEquals(2, track.lines[0].words.size)

        val pMid = track.computeKaraokeProgress(0, 2000L)
        assertTrue("Expected karaoke progress near 0.545, got $pMid", pMid in 0.50f..0.60f)
    }

    @Test
    fun parseCombined_handlesEmbeddedDuplicateTimestampBilingualLrc() {
        val embedded = """
            [00:05.00]Look at the stars
            [00:05.00]看那满天繁星
            [00:09.50]Look how they shine for you
            [00:09.50]看它们如何为你闪耀
        """.trimIndent()

        val track = LrcParser.parseCombined("k", "Yellow", "Coldplay", "LRC", embedded)
        assertNotNull(track)
        assertEquals(2, track!!.lines.size)
        assertEquals("Look at the stars", track.lines[0].main)
        assertEquals("看那满天繁星", track.lines[0].sub)
    }

    @Test
    fun parseCombined_handlesOffsetAndMultiTimestampTags() {
        val lrc = """
            [offset:500]
            [00:10.00][01:00.00]Chorus line
        """.trimIndent()
        val track = LrcParser.parseCombined("k", "Title", "Artist", "LRC", lrc)
        assertNotNull(track)
        assertEquals(2, track!!.lines.size)
        assertEquals(9_500L, track.lines[0].timeMs)
        assertEquals(59_500L, track.lines[1].timeMs)
    }

    @Test
    fun splitBilingualInline_splitsMultilineAndKeepsSingleLine() {
        val (m1, s1) = LrcParser.splitBilingualInline("Look at the stars\n看那满天繁星")
        assertEquals("Look at the stars", m1)
        assertEquals("看那满天繁星", s1)

        val (m2, s2) = LrcParser.splitBilingualInline("单行车载歌词测试")
        assertEquals("单行车载歌词测试", m2)
        assertEquals("", s2)
    }

    @Test
    fun lyricMatcher_computesAutoCalibrationOffsetAndRejectsFarMatches() {
        val mainLrc = """
            [00:10.00]夢ならばどれほどよかったでしょう
            [00:15.00]未だにあなたのことを夢にみる
            [00:20.00]忘れた物を取りに帰るように
        """.trimIndent()
        val track = LrcParser.parseCombined("k", "Lemon", "米津玄師", "LRC", mainLrc)!!

        val delta = LyricMatcher.computeCalibrationOffsetMs(
            track = track,
            liveText = "未だにあなたのことを夢にみる！",
            currentPositionMs = 13_200L
        )
        assertNotNull(delta)
        assertEquals(1800L, delta!!)

        val tooFar = LyricMatcher.computeCalibrationOffsetMs(
            track = track,
            liveText = "未だにあなたのことを夢にみる",
            currentPositionMs = 45_000L
        )
        assertNull(tooFar)
    }

    @Test
    fun onlineFetcher_cleansNoisySongTitlesAndMapsEnums() {
        assertEquals("Lemon", OnlineLyricFetcher.cleanSongTitle("Lemon (Live Ver.)"))
        assertEquals("Yellow", OnlineLyricFetcher.cleanSongTitle("Yellow - feat. Someone"))
        assertEquals("夜曲", OnlineLyricFetcher.cleanSongTitle("夜曲 [Remastered]"))

        assertEquals(12, AnimationMode.entries.size)
        assertEquals(AnimationMode.VERTICAL_INFINITE, AnimationMode.fromId("vertical-infinite"))
        assertEquals(AnimationMode.MARQUEE_INFINITE, AnimationMode.fromId("marquee-infinite"))
        assertEquals(AnimationMode.SLIDE_UP, AnimationMode.fromId("unknown"))
        assertEquals(IslandAvoidanceMode.HIDE, IslandAvoidanceMode.fromId("hide"))

        val meta = TrackMetadata("com.netease.cloudmusic", " Lemon ", " 米津玄師 ", durationMs = 255_400L)
        assertEquals("com.netease.cloudmusic|lemon|米津玄師|255", meta.stableKey)
    }

    @Test
    fun parseKrc_decryptsAndTracksNonUniformRealVocalTimings() {
        val rawKrc = """
            [offset:0]
            [29234,3050]<0,330,0>故<330,530,0>事<860,260,0>的<1120,1020,0>小<2140,490,0>黄<2630,420,0>花
            [36000,3120]<0,490,0>从<490,360,0>出<850,550,0>生<1400,470,0>那<1870,150,0>年
        """.trimIndent()

        // Encrypt using exact Kugou KRC scheme (zlib + 16-byte XOR + "krc1" header + Base64)
        val deflater = java.util.zip.Deflater()
        deflater.setInput(rawKrc.toByteArray(Charsets.UTF_8))
        deflater.finish()
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
        deflater.end()
        val compressed = out.toByteArray()
        val key = byteArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206.toByte(), 210.toByte(), 110, 105)
        val payload = ByteArray(4 + compressed.size)
        "krc1".toByteArray().copyInto(payload, 0)
        for (i in compressed.indices) {
            payload[4 + i] = (compressed[i].toInt() xor key[i % 16].toInt()).toByte()
        }
        val b64 = java.util.Base64.getEncoder().encodeToString(payload)

        val decrypted = LrcParser.decryptKrcBase64(b64)
        assertNotNull(decrypted)
        assertEquals(rawKrc, decrypted)

        val track = LrcParser.parseKrc("k", "晴天", "周杰伦", decrypted!!, durationMs = 269_000L)
        assertNotNull(track)
        assertEquals(2, track!!.lines.size)
        assertEquals("故事的小黄花", track.lines[0].main)
        assertEquals(6, track.lines[0].words.size)
        // Exact vocal end is 29234 + 3050 = 32284, NOT next line start 36000!
        assertEquals(32_284L, track.lines[0].singEndTimeMs)

        // At 29234 + 1120 = 30354ms, exactly 3 characters ("故事的") are done -> charProgress == 3.0f
        val sampleAtChar3 = track.computeLineProgress(0, 30_354L)
        assertEquals(3.0f, sampleAtChar3.charProgress, 0.05f)

        // Halfway through the long-held "小" (duration 1020ms -> +510ms = 30864ms) -> charProgress == 3.5f
        val sampleMidHeld = track.computeLineProgress(0, 30_864L)
        assertEquals(3.5f, sampleMidHeld.charProgress, 0.05f)

        // At 32300ms (after vocal finished, during silence before 36000ms) -> already 100% done!
        val sampleAfterVocal = track.computeLineProgress(0, 32_300L)
        assertEquals(1.0f, sampleAfterVocal.ratio, 0.01f)
    }

    @Test
    fun parseCombined_respectsEmptyEndMarkerAndCapsInterludeStretch() {
        val lrcWithEndMarker = """
            [00:10.00]第一句唱完就停
            [00:13.50]
            [00:25.00]第二句很晚才来
            [00:40.00]第三句
        """.trimIndent()

        val track = LrcParser.parseCombined("k", "Test", "Singer", "LRC", lrcWithEndMarker)
        assertNotNull(track)
        assertEquals(3, track!!.lines.size)
        // Line 0 has explicit empty marker at 13500ms -> vocal ends at 13500ms, NOT 25000ms!
        assertEquals(13_500L, track.lines[0].singEndTimeMs)
        // Line 1 has 15s interlude gap without marker -> capped by vocal estimate (~2910ms), NOT 15000ms!
        val line1SingDur = track.lines[1].singDurationMs
        assertTrue("Expected interlude-capped singDurationMs < 5000ms, got $line1SingDur", line1SingDur in 2000L..5000L)
    }

    @Test
    fun alignWordTrackToReference_shiftsConstantOffsetAndRejectsMismatchedTempo() {
        // Official NetEase LRC (0ms exact master)
        val refLrc = """
            [00:10.00]夢ならばどれほどよかったでしょう
            [00:15.50]未だにあなたのことを夢にみる
            [00:21.00]忘れた物を取りに帰るように
            [00:26.50]古びた思い出の埃を払う
        """.trimIndent()
        val refTrans = """
            [00:10.00]如果这一切都是梦境该有多好
            [00:15.50]至今我仍会时常在梦中见到你
            [00:21.00]就像回家取回遗落的东西一般
            [00:26.50]轻轻拂去陈旧回忆上的尘埃
        """.trimIndent()
        val refTrack = LrcParser.parseCombined("k", "Lemon", "米津玄師", "网易云官方双语词库", refLrc, refTrans)!!

        // Kugou KRC of the exact same recording, but shifted +1200ms later (intro padding difference)
        val krcShifted = """
            [11200,3000]<0,1000,0>夢ならば<1000,2000,0>どれほどよかったでしょう
            [16710,3000]<0,1000,0>未だに<1000,2000,0>あなたのことを夢にみる
            [22190,3000]<0,1000,0>忘れた物を<1000,2000,0>取りに帰るように
            [27700,3000]<0,1000,0>古びた<1000,2000,0>思い出の埃を払う
        """.trimIndent()
        val wordTrack = LrcParser.parseKrc("k", "Lemon", "米津玄師", krcShifted)!!

        val aligned = LyricMatcher.alignWordTrackToReference(wordTrack, refTrack)
        assertNotNull("Expected constant-offset KRC to align cleanly", aligned)
        assertEquals(10_000L, aligned!!.lines[0].timeMs)
        assertEquals(10_000L, aligned.lines[0].words[0].startMs)
        // Inherited NetEase official Chinese translation cleanly!
        assertEquals("如果这一切都是梦境该有多好", aligned.lines[0].sub)

        // Now test a mismatched tempo/live KRC (drifts unevenly across lines -> MUST be rejected!)
        val krcWrongCut = """
            [10000,3000]<0,3000,0>夢ならばどれほどよかったでしょう
            [17500,3000]<0,3000,0>未だにあなたのことを夢にみる
            [25000,3000]<0,3000,0>忘れた物を取りに帰るように
            [32500,3000]<0,3000,0>古びた思い出の埃を払う
        """.trimIndent()
        val wrongTrack = LrcParser.parseKrc("k", "Lemon", "米津玄師", krcWrongCut)!!
        val rejected = LyricMatcher.alignWordTrackToReference(wrongTrack, refTrack)
        assertNull("Expected mismatched-tempo KRC to be rejected", rejected)
    }

    @Test
    fun parseCombined_parsesEnhancedLrcWordTagsAndStripsAngleBrackets() {
        val enhancedLrc = """
            [00:00.00]<00:00.000>妈<00:02.100>妈<00:02.345><00:02.346>的<00:02.565>话<00:03.602>
            [00:48.40]<00:48.401>外<00:48.840>面<00:49.201>的<00:49.559>世<00:50.000>界<00:50.459>
        """.trimIndent()

        val track = LrcParser.parseCombined(
            trackKey = "k",
            title = "妈妈的话",
            artist = "Zyboy忠宇",
            source = "LRCLIB 同步词库",
            mainLrc = enhancedLrc,
            durationMs = 170_000L
        )
        assertNotNull(track)
        assertEquals(2, track!!.lines.size)

        // Must have zero angle-bracket tags remaining in display text!
        assertEquals("妈妈的话", track.lines[0].main)
        assertEquals("外面的世界", track.lines[1].main)
        assertTrue(track.lines[0].hasWordTimings)
        assertTrue(track.lines[1].hasWordTimings)
        assertEquals(4, track.lines[0].words.size)
        assertEquals("的", track.lines[0].words[2].text)
        assertEquals(2_346L, track.lines[0].words[2].startMs)
        assertEquals(3_602L, track.lines[0].singEndTimeMs)
        assertEquals(50_459L, track.lines[1].singEndTimeMs)

        // Verify mid-word karaoke progress on line 1
        val midSample = track.computeLineProgress(1, 49_201L)
        assertEquals(2.0f, midSample.charProgress, 0.05f)

        // Verify splitBilingualInline strips stray enhanced tags as well
        val (cleanMain, cleanSub) = LrcParser.splitBilingualInline("<00:48.401>外<00:48.840>面\n译文")
        assertEquals("外面", cleanMain)
        assertEquals("译文", cleanSub)
    }

    @Test
    fun alignWordTrackToReference_preservesExactKrcTimingOnSmallLrcPreRoll() {
        // QQ LRC typically pre-rolls 150ms before the actual vocal starts
        val refLrc = """
            [00:28.75]从小的时候就经常听我妈妈讲
            [00:31.90]长大以后不会遇上童话中的姑娘
            [00:35.27]而我依然坚定这个世界温暖着
            [00:38.55]直到经历过往才知是我幻想的
        """.trimIndent()
        val refTrack = LrcParser.parseCombined("k", "妈妈的话", "Zyboy忠宇", "QQ官方词库", refLrc)!!

        val krcExact = """
            [28900,3028]<0,265,0>从<265,202,0>小<467,183,0>的<650,2378,0>时候就经常听我妈妈讲
            [32100,3118]<0,243,0>长<243,244,0>大<487,2631,0>以后不会遇上童话中的姑娘
            [35450,2989]<0,184,0>而<184,181,0>我<365,2624,0>依然坚定这个世界温暖着
            [38730,3171]<0,184,0>直<184,183,0>到<367,2804,0>经历过往才知是我幻想的
        """.trimIndent()
        val wordTrack = LrcParser.parseKrc("k", "妈妈的话", "Zyboy忠宇", krcExact)!!

        val aligned = LyricMatcher.alignWordTrackToReference(wordTrack, refTrack)
        assertNotNull(aligned)
        // Small <=350ms LRC pre-roll must NOT distort KRC's exact vocal start time!
        assertEquals(28_900L, aligned!!.lines[0].timeMs)
        assertEquals(28_900L, aligned.lines[0].words[0].startMs)
    }

    @Test
    fun notifGridConfig_modesAndDefaultsRemainIndependentFromLyrics() {
        assertEquals(com.hyperlyric.status.model.NotifGridMode.CLEAN_2X2, com.hyperlyric.status.model.NotifGridMode.fromId("clean_2x2"))
        assertEquals(com.hyperlyric.status.model.NotifGridMode.PILL_2X2, com.hyperlyric.status.model.NotifGridMode.fromId("pill_2x2"))
        assertEquals(com.hyperlyric.status.model.NotifGridMode.SMART_HYBRID, com.hyperlyric.status.model.NotifGridMode.fromId("smart_hybrid"))
        assertEquals(com.hyperlyric.status.model.NotifGridMode.SINGLE_BADGE, com.hyperlyric.status.model.NotifGridMode.fromId("single_badge"))
        assertEquals(com.hyperlyric.status.model.NotifGridMode.CLEAN_2X2, com.hyperlyric.status.model.NotifGridMode.fromId("unknown"))

        // Lyrics disabled while 2x2 notification grid enabled -> fully independent state
        val cfg = com.hyperlyric.status.model.LyricConfig(
            enabled = false,
            hideNotificationIcons = false,
            notifGrid = com.hyperlyric.status.model.NotifGridConfig(
                enabled = true,
                mode = com.hyperlyric.status.model.NotifGridMode.PILL_2X2,
                miniIconSizeDp = 9.5f,
                cellGapDp = 2.0f,
                groupGapDp = 6.0f,
                maxGroups = 3,
                compactTwoIcons = true
            )
        )
        assertEquals(false, cfg.enabled)
        assertEquals(false, cfg.hideNotificationIcons)
        assertEquals(true, cfg.notifGrid.enabled)
        assertEquals(com.hyperlyric.status.model.NotifGridMode.PILL_2X2, cfg.notifGrid.mode)
        assertEquals(9.5f, cfg.notifGrid.miniIconSizeDp, 0.01f)
        assertEquals(3, cfg.notifGrid.maxGroups)
        assertEquals(true, cfg.notifGrid.compactTwoIcons)

        // Null JSON fallback must safely default to disabled notifGrid
        val fallback = com.hyperlyric.status.model.NotifGridConfig.fromJsonObject(null)
        assertEquals(false, fallback.enabled)
        assertEquals(com.hyperlyric.status.model.NotifGridMode.CLEAN_2X2, fallback.mode)
    }

    @Test
    fun appThemeConfig_defaultsToSystemDynamicColorAndParsesModes() {
        val defaultTheme = com.hyperlyric.status.model.AppThemeConfig()
        assertEquals(com.hyperlyric.status.model.AppThemeMode.SYSTEM, defaultTheme.themeMode)
        assertEquals(true, defaultTheme.dynamicColor)
        assertEquals(com.hyperlyric.status.model.AppColorSeed.HYPER_BLUE, defaultTheme.colorSeed)

        assertEquals(com.hyperlyric.status.model.AppThemeMode.LIGHT, com.hyperlyric.status.model.AppThemeMode.fromId("light"))
        assertEquals(com.hyperlyric.status.model.AppThemeMode.DARK, com.hyperlyric.status.model.AppThemeMode.fromId("dark"))
        assertEquals(com.hyperlyric.status.model.AppThemeMode.SYSTEM, com.hyperlyric.status.model.AppThemeMode.fromId("invalid"))
        assertEquals(com.hyperlyric.status.model.AppColorSeed.MINT_TEAL, com.hyperlyric.status.model.AppColorSeed.fromId("mint_teal"))
    }
}
