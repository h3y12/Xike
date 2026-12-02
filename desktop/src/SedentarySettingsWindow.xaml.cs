using System;
using System.Windows;
using System.Windows.Input;

namespace Xike;

/// <summary>
/// 久坐提醒的两个时长。做成独立小窗口，不去挤「早睡健康分设置」那张已经量过每行余量的卡片。
///
/// 校验走**严格口径**：填的不是整数、或者超出范围，就明确报错并拒绝保存 ——
/// 不静默改成 60/5 再落盘，否则用户下次打开会看到一份自己没填过的设置
/// （这个坑在 SettingsWindow 的 validatedRules 注释里写过一次）。
/// </summary>
public partial class SedentarySettingsWindow : Window
{
    /// <summary>窗口宽度。XAML 用 x:Static 引用，只此一处定义。</summary>
    public const double CardWidth = 360;

    /// <summary>点「保存」且校验通过后才有值；(间隔, 站立)，单位分钟。</summary>
    public (int Interval, int Stand)? Result { get; private set; }

    public SedentarySettingsWindow(int intervalMinutes, int standMinutes)
    {
        InitializeComponent();
        TxtInterval.Text = SedentaryReminder.ClampInterval(intervalMinutes).ToString();
        TxtStand.Text = SedentaryReminder.ClampStand(standMinutes).ToString();
        UpdatePreview();
    }

    /// <summary>
    /// 从两个输入框取值并校验。抽成 static 是为了让 --selftest 不建窗口也能把取值表跑一遍。
    /// </summary>
    internal static bool TryBuild(string intervalText, string standText,
        out int interval, out int stand, out string error)
    {
        interval = 0;
        stand = 0;
        error = string.Empty;

        if (!int.TryParse(intervalText?.Trim(), out interval))
        {
            error = "「提醒间隔」要填整数分钟。";
            return false;
        }
        if (!int.TryParse(standText?.Trim(), out stand))
        {
            error = "「站立时长」要填整数分钟。";
            return false;
        }
        if (interval is < SedentaryReminder.MinIntervalMinutes or > SedentaryReminder.MaxIntervalMinutes)
        {
            error = $"「提醒间隔」要在 {SedentaryReminder.MinIntervalMinutes}–{SedentaryReminder.MaxIntervalMinutes} 分钟之间。";
            return false;
        }
        if (stand is < SedentaryReminder.MinStandMinutes or > SedentaryReminder.MaxStandMinutes)
        {
            error = $"「站立时长」要在 {SedentaryReminder.MinStandMinutes}–{SedentaryReminder.MaxStandMinutes} 分钟之间。";
            return false;
        }
        return true;
    }

    private void UpdatePreview()
    {
        bool ok = TryBuild(TxtInterval.Text, TxtStand.Text, out int interval, out int stand, out string error);
        if (ok)
        {
            LblError.Visibility = Visibility.Collapsed;
            LblPreview.Text = $"每坐 {interval} 分钟提醒一次；点「开始站立」后站 {stand} 分钟，到点自动收起。";
        }
        else
        {
            LblPreview.Text = "设置还没填好，保存前会先提示。";
        }
    }

    private void Field_TextChanged(object sender, System.Windows.Controls.TextChangedEventArgs e)
    {
        LblError.Visibility = Visibility.Collapsed;
        UpdatePreview();
    }

    /// <summary>自检用：把一组候选值填进窗口（走真实控件）。</summary>
    internal void LoadForTest(int intervalMinutes, int standMinutes)
    {
        TxtInterval.Text = intervalMinutes.ToString();
        TxtStand.Text = standMinutes.ToString();
    }

    /// <summary>自检用：走一遍「保存」的取值路径，但不关窗、不改 Result。</summary>
    internal (int Interval, int Stand)? SaveForTest()
        => TryBuild(TxtInterval.Text, TxtStand.Text, out int i, out int s, out _)
            ? (i, s) : null;

    private void BtnSave_Click(object sender, RoutedEventArgs e)
    {
        if (!TryBuild(TxtInterval.Text, TxtStand.Text, out int interval, out int stand, out string error))
        {
            LblError.Text = "⚠ " + error + "（未保存）";
            LblError.Visibility = Visibility.Visible;
            return;
        }

        Result = (interval, stand);
        Close();
    }

    private void BtnCancel_Click(object sender, RoutedEventArgs e) => Close();

    private void BtnReset_Click(object sender, RoutedEventArgs e)
    {
        TxtInterval.Text = SedentaryReminder.DefaultIntervalMinutes.ToString();
        TxtStand.Text = SedentaryReminder.DefaultStandMinutes.ToString();
        LblError.Visibility = Visibility.Collapsed;
        UpdatePreview();
    }

    private void Win_PreviewKeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.Escape) { e.Handled = true; Close(); }
        else if (e.Key == Key.Enter) { e.Handled = true; BtnSave_Click(this, new RoutedEventArgs()); }
    }

    private void Card_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        try { DragMove(); } catch { /* 未按住左键时 DragMove 会抛，忽略 */ }
    }

    /// <summary>自检用：真开一次窗口读实际宽度，确认 XAML 没另写一份数字（同 SettingsWindow.WidthCheck）。</summary>
    internal static string WidthCheck()
    {
        var w = new SedentarySettingsWindow(SedentaryReminder.DefaultIntervalMinutes,
            SedentaryReminder.DefaultStandMinutes)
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
        return (ok ? "PASS  " : "FAIL  ") + "久坐提醒设置窗实际宽度 = " + actual.ToString("0.#")
             + "（应为 " + CardWidth.ToString("0.#") + "）";
    }
}
