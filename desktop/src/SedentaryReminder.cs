using System;
using System.Globalization;

namespace Xike;

/// <summary>久坐提醒的四个阶段。窗口只在 Prompt / Standing 两态出现，其余时候完全隐藏。</summary>
public enum SedentaryPhase
{
    /// <summary>菜单里没开启。</summary>
    Disabled,

    /// <summary>正在等下一轮提醒，屏幕上什么都没有。</summary>
    Waiting,

    /// <summary>到点了，悬浮窗弹出来等用户「手动开启站立时间」。</summary>
    Prompt,

    /// <summary>用户已经开始站立，悬浮窗显示倒计时，到点自动收起。</summary>
    Standing
}

/// <summary>一次 Tick 对界面提出的要求。逻辑层不碰任何窗口，只回报该做什么。</summary>
public enum SedentaryEvent
{
    None,

    /// <summary>该弹悬浮窗了。</summary>
    PromptDue,

    /// <summary>站立时长走完，收起悬浮窗并开始下一轮。</summary>
    StandFinished,

    /// <summary>电脑睡过 / 进程被挂起，这一轮静默作废并重新计时；窗口要收起。</summary>
    Rearmed
}

/// <summary>
/// 久坐提醒的**纯逻辑状态机**：默认关闭，菜单开启后每 <see cref="IntervalMinutes"/> 分钟弹一次窗，
/// 用户手动点「开始站立」才走 <see cref="StandMinutes"/> 分钟，到点收起并开始下一轮。
///
/// 与 ScoreEngine / AlarmBook 一样，**本类不读系统时钟**：所有时刻由调用方传进来。
/// 于是 --selftest 可以任意快进一小时，不需要真的等，也不需要改系统时间。
///
/// 两个容易被写错的地方，特意在这里说清：
/// ① Prompt 是「等用户点」的状态，不会自己超时、也不会自己开始站立 —— 用户要的是手动开启；
/// ② 下一轮从「站立结束」或「跳过本次」那一刻起算，而不是从上次提醒起算，
///    否则站立的那 5 分钟会被算进下一轮的久坐时间里。
///
/// 状态**不落盘**：只把「开没开 + 两个时长」写进 config.json。
/// 程序每次启动从当前时刻重新起一轮 —— 隔夜开机不会立刻糊用户一脸提醒，
/// 也避开了「磁盘里存着一个三小时前的截止时刻」这种脏数据。
/// </summary>
public sealed class SedentaryReminder
{
    public const int MinIntervalMinutes = 1;
    public const int MaxIntervalMinutes = 240;
    public const int MinStandMinutes = 1;
    public const int MaxStandMinutes = 60;
    public const int DefaultIntervalMinutes = 60;
    public const int DefaultStandMinutes = 5;

    /// <summary>
    /// 两次 Tick 之间超过这个间隔，就认为中间电脑睡眠或进程被挂起过。
    /// 正常主循环 200ms 一跳，2 分钟足够宽松；这种情况下人显然没在电脑前坐着，
    /// 不该把睡过去的那一小时算成久坐、醒来立刻弹窗。
    /// </summary>
    public static readonly TimeSpan StaleGap = TimeSpan.FromMinutes(2);

    public bool Enabled { get; private set; }

    public int IntervalMinutes { get; private set; } = DefaultIntervalMinutes;

    public int StandMinutes { get; private set; } = DefaultStandMinutes;

    public SedentaryPhase Phase { get; private set; } = SedentaryPhase.Disabled;

    /// <summary>Waiting 时下一次弹窗的时刻。</summary>
    public DateTime NextPromptAt { get; private set; } = DateTime.MinValue;

    /// <summary>Standing 时站立结束的时刻。</summary>
    public DateTime StandEndsAt { get; private set; } = DateTime.MinValue;

    public static int ClampInterval(int minutes)
        => Math.Clamp(minutes, MinIntervalMinutes, MaxIntervalMinutes);

    public static int ClampStand(int minutes)
        => Math.Clamp(minutes, MinStandMinutes, MaxStandMinutes);

    /// <summary>
    /// 套用菜单开关与设置窗口里的两个时长。
    /// 刚开启、或等待中改了时长 → 从现在重新起一轮（设置窗口里也写明这一点）；
    /// 正在提示/站立时改时长 → **不动本次**，新值从下一轮开始生效，
    /// 免得用户按了「开始站立」后倒计时突然跳成另一个数。
    /// </summary>
    public void Configure(bool enabled, int intervalMinutes, int standMinutes, DateTime now)
    {
        intervalMinutes = ClampInterval(intervalMinutes);
        standMinutes = ClampStand(standMinutes);

        bool wasEnabled = Enabled;
        bool changed = intervalMinutes != IntervalMinutes || standMinutes != StandMinutes;

        Enabled = enabled;
        IntervalMinutes = intervalMinutes;
        StandMinutes = standMinutes;

        if (!enabled)
        {
            Phase = SedentaryPhase.Disabled;
            NextPromptAt = DateTime.MinValue;
            StandEndsAt = DateTime.MinValue;
            return;
        }

        if (!wasEnabled || (changed && Phase == SedentaryPhase.Waiting) || Phase == SedentaryPhase.Disabled)
            Arm(now);
        // Prompt / Standing 中：保持本次状态，只把新时长留给下一轮
    }

    /// <summary>从 now 起算一轮等待。</summary>
    private void Arm(DateTime now)
    {
        Phase = SedentaryPhase.Waiting;
        NextPromptAt = now.AddMinutes(IntervalMinutes);
        StandEndsAt = DateTime.MinValue;
    }

    /// <summary>
    /// 主循环每帧调一次。previousTick 传上一帧时刻（首帧传 null），用来识别睡眠/挂起。
    /// </summary>
    public SedentaryEvent Tick(DateTime now, DateTime? previousTick = null)
    {
        if (previousTick is DateTime prev && now - prev > StaleGap
            && Phase == SedentaryPhase.Waiting)
        {
            // 等待中的休眠时间不计入久坐。
            Arm(now);
            return SedentaryEvent.Rearmed;
        }

        switch (Phase)
        {
            case SedentaryPhase.Waiting:
                if (now < NextPromptAt) return SedentaryEvent.None;
                Phase = SedentaryPhase.Prompt;
                return SedentaryEvent.PromptDue;

            case SedentaryPhase.Standing:
                if (now < StandEndsAt) return SedentaryEvent.None;
                Arm(now);
                return SedentaryEvent.StandFinished;

            default:
                // Disabled 与 Prompt 都不自己推进：前者等菜单，后者等人点按钮
                return SedentaryEvent.None;
        }
    }

    /// <summary>用户在悬浮窗上点了「开始站立」。只有 Prompt 态接受。</summary>
    public bool StartStanding(DateTime now)
    {
        if (Phase != SedentaryPhase.Prompt) return false;
        Phase = SedentaryPhase.Standing;
        StandEndsAt = now.AddMinutes(StandMinutes);
        return true;
    }

    /// <summary>「跳过本次」或「提前结束」：不弹了，从现在重新计一轮。</summary>
    public bool Skip(DateTime now)
    {
        if (!Enabled || Phase is SedentaryPhase.Disabled or SedentaryPhase.Waiting) return false;
        Arm(now);
        return true;
    }

    /// <summary>等待阶段还剩多久（托盘提示 / 自检用）。非 Waiting 返回 Zero。</summary>
    public TimeSpan WaitRemaining(DateTime now)
        => Phase == SedentaryPhase.Waiting && NextPromptAt > now
            ? NextPromptAt - now : TimeSpan.Zero;

    /// <summary>站立倒计时还剩多久。非 Standing 返回 Zero。</summary>
    public TimeSpan StandRemaining(DateTime now)
        => Phase == SedentaryPhase.Standing && StandEndsAt > now
            ? StandEndsAt - now : TimeSpan.Zero;

    /// <summary>把剩余时间写成大字：不足一小时是 mm:ss，超过则是 h:mm:ss。</summary>
    public static string FormatClock(TimeSpan left)
    {
        if (left < TimeSpan.Zero) left = TimeSpan.Zero;
        // 向上取整到整秒：5:00 那一下要显示 05:00 而不是跳成 04:59
        long seconds = (long)Math.Ceiling(left.TotalSeconds - 0.0001);
        long h = seconds / 3600;
        long m = seconds % 3600 / 60;
        long s = seconds % 60;
        return h > 0
            ? string.Format(CultureInfo.InvariantCulture, "{0}:{1:00}:{2:00}", h, m, s)
            : string.Format(CultureInfo.InvariantCulture, "{0:00}:{1:00}", m, s);
    }
}
