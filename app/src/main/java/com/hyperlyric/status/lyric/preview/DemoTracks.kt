package com.hyperlyric.status.lyric.preview

import com.hyperlyric.status.lyric.model.LyricLine
import com.hyperlyric.status.lyric.model.TimedLyricTrack

object DemoTracks {

    val tracks: List<TimedLyricTrack> = listOf(
        TimedLyricTrack(
            trackKey = "demo_lemon",
            title = "Lemon",
            artist = "米津玄師 · 日语 / 中文双语",
            source = "内置演示",
            lines = listOf(
                LyricLine(0L, 4200L, "夢ならばどれほどよかったでしょう", "如果这一切都是梦境该有多好"),
                LyricLine(4200L, 8400L, "未だにあなたのことを夢にみる", "至今我仍会时常在梦中见到你"),
                LyricLine(8400L, 12200L, "忘れた物を取りに帰るように", "就像回家取回遗落的东西一般"),
                LyricLine(12200L, 16200L, "古びた思い出の埃を払う", "轻轻拂去陈旧回忆上的尘埃")
            )
        ),
        TimedLyricTrack(
            trackKey = "demo_yellow",
            title = "Yellow",
            artist = "Coldplay · 英文 / 中文双语",
            source = "内置演示",
            lines = listOf(
                LyricLine(0L, 4500L, "Look at the stars, look how they shine for you", "看那满天繁星，看它们如何为你闪耀"),
                LyricLine(4500L, 9000L, "And everything you do, yeah they were all yellow", "你所做的一切，全都闪烁着温暖金黄"),
                LyricLine(9000L, 12800L, "I came along, I wrote a song for you", "我一路走来，为你写下了这首歌")
            )
        ),
        TimedLyricTrack(
            trackKey = "demo_through_the_night",
            title = "밤편지 (Through the Night)",
            artist = "IU · 韩语 / 中文双语",
            source = "内置演示",
            lines = listOf(
                LyricLine(0L, 4800L, "이 밤 그날의 반딧불을 당신의 창 가까이 보낼게요", "今夜我会把那天的萤火虫送到你的窗前"),
                LyricLine(4800L, 8400L, "음 사랑한다는 말이에요", "嗯，这是我想说我爱你的心意"),
                LyricLine(8400L, 12400L, "나 우리의 첫 입맞춤을 떠올려", "我又想起我们初次相吻的那一刻")
            )
        )
    )
}
