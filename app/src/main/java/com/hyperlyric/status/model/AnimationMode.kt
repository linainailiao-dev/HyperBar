package com.hyperlyric.status.model

enum class AnimationMode(
    val id: String,
    val label: String,
    val description: String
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
    NONE("none", "无动画瞬切", "直接替换文本，零过渡开销");

    companion object {
        fun fromId(id: String?): AnimationMode =
            entries.firstOrNull { it.id == id } ?: SLIDE_UP
    }
}

enum class IslandAvoidanceMode(
    val id: String,
    val label: String,
    val description: String
) {
    SHRINK("shrink", "自动缩窄避让", "超级岛显示时自动缩窄歌词最大宽度"),
    HIDE("hide", "显示岛时暂隐", "超级岛激活时临时隐藏歌词并恢复时钟"),
    NONE("none", "不避让", "保持当前歌词宽度与显隐状态");

    companion object {
        fun fromId(id: String?): IslandAvoidanceMode =
            entries.firstOrNull { it.id == id } ?: SHRINK
    }
}
