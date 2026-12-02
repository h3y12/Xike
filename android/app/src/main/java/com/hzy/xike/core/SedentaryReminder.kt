package com.hzy.xike.core

import kotlin.math.ceil

/** 久坐提醒的四个阶段。悬浮提醒卡只在 Prompt / Standing 两态出现，其余时候完全隐藏。 */
enum class SedentaryPhase { Disabled, Waiting, Prompt, Standing }

/** 一次 tick 对界面提出的要求。逻辑层不碰 View / WindowManager，只回报该做什么。 */
enum class SedentaryEvent { None, PromptDue, StandFinished, Rearmed }

/**
 * 久坐提醒的**纯逻辑状态机**，与桌面版 `SedentaryReminder.cs` 同一套口径：
 * 默认关闭，菜单开启后每 [intervalMinutes] 分钟弹一次提醒卡，用户手动点「开始站立」
 * 才走 [standMinutes] 分钟，到点自动收起并开始下一轮。
 *
 * 时间一律用 `System.currentTimeMillis()` 由调用方传进来，本类不读系统时钟，
 * 所以 JVM 单测可以把一小时任意快进，也不需要 Robolectric。
 *
 * 两个容易被写错的地方：
 * ① Prompt 是「等用户点」的状态，不会自己超时、也不会自己开始站立 —— 用户要的是手动开启；
 * ② 下一轮从「站立结束」或「跳过本次」那一刻起算，而不是从上次提醒起算，
 *    否则站立的那几分钟会被算进下一轮的久坐时间里。
 *
 * **状态不落盘**，只把「开没开 + 两个时长」写进 SharedPreferences。
 * 服务每次启动从当前时刻重新起一轮：隔夜开机不会立刻糊用户一脸提醒，
 * 也避开了「prefs 里存着一个三小时前的截止时刻」这种脏数据。
 */
class SedentaryReminder {

    companion object {
        const val MIN_INTERVAL_MINUTES = 1
        const val MAX_INTERVAL_MINUTES = 240
        const val MIN_STAND_MINUTES = 1
        const val MAX_STAND_MINUTES = 60
        const val DEFAULT_INTERVAL_MINUTES = 60
        const val DEFAULT_STAND_MINUTES = 5

        /**
         * 两次 tick 之间超过这个间隔，就认为中间手机休眠 / 进程被挂起过。
         * 服务正常每秒一跳；这段时间人显然没在用手机，不该把睡过去的时间算成久坐、
         * 醒来立刻弹一个提醒。
         */
        const val STALE_GAP_MS = 2 * 60 * 1000L

        fun clampInterval(minutes: Int): Int =
            minutes.coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES)

        fun clampStand(minutes: Int): Int =
            minutes.coerceIn(MIN_STAND_MINUTES, MAX_STAND_MINUTES)

        /** 把剩余时间写成大字：不足一小时是 mm:ss，超过则是 h:mm:ss。 */
        fun formatClock(leftMs: Long): String {
            val seconds = ceil((leftMs.coerceAtLeast(0) / 1000.0) - 0.0001).toLong()
            val h = seconds / 3600
            val m = seconds % 3600 / 60
            val s = seconds % 60
            return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
            else String.format("%02d:%02d", m, s)
        }
    }

    var enabled: Boolean = false
        private set
    var intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES
        private set
    var standMinutes: Int = DEFAULT_STAND_MINUTES
        private set
    var phase: SedentaryPhase = SedentaryPhase.Disabled
        private set

    /** Waiting 时下一次弹窗的 epoch 毫秒。 */
    var nextPromptAt: Long = 0L
        private set

    /** Standing 时站立结束的 epoch 毫秒。 */
    var standEndsAt: Long = 0L
        private set

    /**
     * 套用菜单开关与设置页里的两个时长。
     * 刚开启、或等待中改了时长 → 从现在重新起一轮；
     * 正在提示/站立时改时长 → **不动本次**，新值从下一轮开始生效。
     */
    fun configure(enabled: Boolean, interval: Int, stand: Int, nowMs: Long) {
        val i = clampInterval(interval)
        val s = clampStand(stand)
        val wasEnabled = this.enabled
        val changed = i != intervalMinutes || s != standMinutes

        this.enabled = enabled
        intervalMinutes = i
        standMinutes = s

        if (!enabled) {
            phase = SedentaryPhase.Disabled
            nextPromptAt = 0L
            standEndsAt = 0L
            return
        }

        if (!wasEnabled || (changed && phase == SedentaryPhase.Waiting)
            || phase == SedentaryPhase.Disabled
        ) arm(nowMs)
    }

    private fun arm(nowMs: Long) {
        phase = SedentaryPhase.Waiting
        nextPromptAt = nowMs + intervalMinutes * 60_000L
        standEndsAt = 0L
    }

    /**
     * 服务每秒调一次。previousTickMs 传上一跳时刻（首跳传 null），用来识别休眠 / 挂起。
     */
    fun tick(nowMs: Long, previousTickMs: Long? = null): SedentaryEvent {
        if (previousTickMs != null && nowMs - previousTickMs > STALE_GAP_MS &&
            phase == SedentaryPhase.Waiting
        ) {
            // 等待中的休眠时间不计入久坐。
            arm(nowMs)
            return SedentaryEvent.Rearmed
        }

        return when (phase) {
            SedentaryPhase.Waiting -> {
                if (nowMs < nextPromptAt) SedentaryEvent.None
                else {
                    phase = SedentaryPhase.Prompt
                    SedentaryEvent.PromptDue
                }
            }

            SedentaryPhase.Standing -> {
                if (nowMs < standEndsAt) SedentaryEvent.None
                else {
                    arm(nowMs)
                    SedentaryEvent.StandFinished
                }
            }

            // Disabled 等菜单，Prompt 等人点按钮，都不自己推进
            else -> SedentaryEvent.None
        }
    }

    /** 用户点了「开始站立」。只有 Prompt 态接受。 */
    fun startStanding(nowMs: Long): Boolean {
        if (phase != SedentaryPhase.Prompt) return false
        phase = SedentaryPhase.Standing
        standEndsAt = nowMs + standMinutes * 60_000L
        return true
    }

    /** 「跳过本次」或「提前结束」：不弹了，从现在重新计一轮。 */
    fun skip(nowMs: Long): Boolean {
        if (!enabled || phase == SedentaryPhase.Disabled || phase == SedentaryPhase.Waiting) return false
        arm(nowMs)
        return true
    }

    fun waitRemainingMs(nowMs: Long): Long =
        if (phase == SedentaryPhase.Waiting) (nextPromptAt - nowMs).coerceAtLeast(0) else 0L

    fun standRemainingMs(nowMs: Long): Long =
        if (phase == SedentaryPhase.Standing) (standEndsAt - nowMs).coerceAtLeast(0) else 0L
}
