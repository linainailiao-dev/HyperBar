package com.hyperlyric.status.lyric.model

enum class AnimationMode(
    val id: String,
    val label: String,
    val description: String,
    val accent3d: Int? = null
) {
    SLIDE_UP("slide-up", "上滑交叉", "旧句上滑淡出，新句从下方滑入"),
    SLIDE_DOWN("slide-down", "下滑落入", "旧句下滑淡出，新句从上方落入"),
    BLUR_FOCUS("blur-focus", "柔光模糊聚焦", "HyperOS 风格高斯模糊+缩放聚焦"),
    STAGGER_BILINGUAL("stagger-bilingual", "双语错峰上浮", "主歌词先上浮，翻译行延迟 22% 跟进"),
    SPRING_SCALE("spring-scale", "弹性微缩回弹", "旧句微缩淡出，新句 Q 弹过冲回弹"),
    SLIDE_LEFT("slide-left", "横向推入", "旧句向左滑离，新句从右侧推入"),
    FLIP_X("flip-x", "3D 滚轮翻转", "沿 X 轴 3D 立体翻牌滚动切换"),
    WIPE_RIGHT("wipe-right", "左向右展开", "从左向右平滑揭幕裁切展开"),
    CROSS_FADE("cross-fade", "柔和渐变", "纯透明度交叉溶解"),
    MARQUEE_INFINITE("marquee-infinite", "横向无限跑马灯", "所有歌词首尾无缝持续横向跑马灯"),
    VERTICAL_INFINITE("vertical-infinite", "纵向无限滚屏", "整首双语歌词首尾衔接连续向上滚屏"),
    NONE("none", "无动画瞬切", "直接替换文本，零过渡开销"),
    DRUM_3D("drum-3d", "立体滚筒", "歌词沿滚筒向上转动，单行空间足够时可看到前后句", 0xFF3176EE.toInt()),
    FLOAT_3D("float-3d", "逐字浮起", "唱到的字向前浮起，再轻轻落回原位", 0xFF8C56E6.toInt()),
    DEPTH_3D("depth-3d", "纵深飞入", "新句从远处飞近，旧句向前放大淡出", 0xFF059B8D.toInt()),
    PAGE_3D("page-3d", "侧翻书页", "以左侧为书脊，前后两句像书页一样侧翻", 0xFFD74D83.toInt()),
    WAVE_3D("wave-3d", "波浪翻字", "切句时从左到右逐字翻转，演唱时字随进度起伏", 0xFFDF7434.toInt());

    val is3d: Boolean get() = accent3d != null
    val movesGlyphs: Boolean get() = this == FLOAT_3D || this == WAVE_3D

    companion object {
        fun fromId(id: String?): AnimationMode =
            entries.firstOrNull { it.id == id } ?: SLIDE_UP
    }
}
