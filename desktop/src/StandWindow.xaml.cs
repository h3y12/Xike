using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;

namespace Xike;

/// <summary>
/// 久坐提醒的悬浮窗。独立于挂件：挂件可能被收起、最小化到托盘、白天本来就不显示，
/// 而到点提醒必须有东西在屏幕正中让人看见。
///
/// 它自己**不管业务**（不知道 SedentaryReminder 是什么）：用户点了按钮就抛事件，
/// 由 MainWindow 决定「开始站立」还是「跳过本次 / 提前结束」，判断逻辑只有一处。
///
/// 两个态共用一个窗口，避免收一个再 show 一个时闪一下：
/// · Prompt   —— 标题 + 说明 + [跳过本次] [开始站立]，大字隐藏
/// · Standing —— 标题改成「站立中」+ 大字倒计时 + [提前结束]，到点由 MainWindow 收起
/// </summary>
public partial class StandWindow : Window
{
    /// <summary>窗口宽度。XAML 用 x:Static 引用，只此一处定义（和另外几个窗口一致）。</summary>
    public const double CardWidth = 340;

    public event EventHandler? StartRequested;

    public event EventHandler? SkipRequested;

    /// <summary>当前是不是「等用户点开始」那一态（自检 / 快捷键判断用）。</summary>
    public bool IsPrompt { get; private set; } = true;

    public StandWindow()
    {
        InitializeComponent();
    }

    /// <summary>弹出的那一刻：告诉用户坐了多久、要站多久。</summary>
    public void ShowPrompt(int intervalMinutes, int standMinutes)
    {
        IsPrompt = true;
        TxtTitle.Text = "该站起来啦";
        TxtClock.Visibility = Visibility.Collapsed;
        TxtNote.Text = $"已经坐了 {intervalMinutes} 分钟，起来站 {standMinutes} 分钟吧。\n"
                     + "点「开始站立」才开始计时，不会自己偷偷走完。";
        BtnStart.Visibility = Visibility.Visible;
        BtnSkip.Content = "跳过本次";
        Grid.SetColumnSpan(BtnSkip, 1);
        TxtHint.Text = "回车 = 开始站立　Esc = 跳过本次";
    }

    /// <summary>切到站立倒计时。大字由 <see cref="UpdateCountdown"/> 每帧刷。</summary>
    public void SetStanding(int standMinutes)
    {
        IsPrompt = false;
        TxtTitle.Text = "站立中";
        TxtClock.Visibility = Visibility.Visible;
        TxtNote.Text = $"站起来活动一下，{standMinutes} 分钟后自动收起。";
        BtnStart.Visibility = Visibility.Collapsed;
        BtnSkip.Content = "提前结束";
        Grid.SetColumnSpan(BtnSkip, 3);
        TxtHint.Text = "Esc = 提前结束";
        UpdateCountdown(TimeSpan.FromMinutes(standMinutes));
    }

    /// <summary>站立期间每帧只刷这一个数字。</summary>
    public void UpdateCountdown(TimeSpan left)
    {
        TxtClock.Text = SedentaryReminder.FormatClock(left);
    }

    private void BtnStart_Click(object sender, RoutedEventArgs e)
    {
        if (IsPrompt) StartRequested?.Invoke(this, EventArgs.Empty);
    }

    private void BtnSkip_Click(object sender, RoutedEventArgs e)
        => SkipRequested?.Invoke(this, EventArgs.Empty);

    private void Win_PreviewKeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.Enter && IsPrompt)
        {
            e.Handled = true;
            BtnStart_Click(this, new RoutedEventArgs());
        }
        else if (e.Key == Key.Escape)
        {
            e.Handled = true;
            BtnSkip_Click(this, new RoutedEventArgs());
        }
    }

    private void Card_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        try { DragMove(); } catch { /* 未按住左键时 DragMove 会抛，忽略 */ }
    }

    /// <summary>
    /// 自检用：**真开一次窗口**读实际宽度，确认 XAML 没另写一份数字。
    /// 离屏 Measure 量的是「按常量摆出来的宽度」，XAML 里写错照样全绿（项目里踩过）。
    /// 窗口挪到屏幕外，不打扰用户。
    /// </summary>
    internal static string WidthCheck()
    {
        var w = new StandWindow
        {
            WindowStartupLocation = WindowStartupLocation.Manual,
            Left = -6000,
            Top = -6000
        };
        w.Show();
        w.Dispatcher.Invoke(() => { }, System.Windows.Threading.DispatcherPriority.Loaded);
        double actual = w.ActualWidth;
        w.Close();

        bool ok = Math.Abs(actual - CardWidth) < 0.5;
        return (ok ? "PASS  " : "FAIL  ") + "久坐提醒悬浮窗实际宽度 = " + actual.ToString("0.#")
             + "（应为 " + CardWidth.ToString("0.#") + "）";
    }
}
