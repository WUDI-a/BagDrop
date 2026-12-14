using System.IO;
using System.Windows;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using Microsoft.Win32;

namespace BagDrop;

public partial class MainWindow : Window
{
    private static readonly SolidColorBrush Amber = Freeze(Color.FromRgb(0xF5, 0x9E, 0x0B));
    private static readonly SolidColorBrush Green = Freeze(Color.FromRgb(0x22, 0xC5, 0x5E));
    private static readonly SolidColorBrush Red = Freeze(Color.FromRgb(0xEF, 0x44, 0x44));
    private static readonly SolidColorBrush Blue = Freeze(Color.FromRgb(0x5B, 0x8D, 0xEF));
    private static readonly SolidColorBrush AccentStroke = Freeze(Color.FromArgb(0xCC, 0x5B, 0x8D, 0xEF));
    private static readonly SolidColorBrush IdleStroke = Freeze(Color.FromArgb(0x2E, 0xFF, 0xFF, 0xFF));
    private static readonly SolidColorBrush DimFoot = Freeze(Color.FromRgb(0x5B, 0x65, 0x74));
    private static readonly SolidColorBrush WarnFoot = Freeze(Color.FromRgb(0xF0, 0x8A, 0x8A));

    private readonly AppConfig _cfg;
    private readonly CancellationTokenSource _cts = new();
    private readonly Queue<string> _queue = new();
    private readonly string _clipTempDir = Path.Combine(Path.GetTempPath(), "BagDrop");

    private PhoneInfo? _phone;
    private LinkState _state = LinkState.Searching;
    private bool _pumping;
    private int _sentCount;
    private int _inboxCount;
    private DispatcherTimer? _flashTimer;

    public event Action<LinkState>? LinkStateChanged;

    public MainWindow(AppConfig cfg)
    {
        _cfg = cfg;
        InitializeComponent();

        Width = Math.Max(220, cfg.WinWidth);
        Height = Math.Max(170, cfg.WinHeight);
        Opacity = Math.Clamp(cfg.Opacity, 0.35, 1.0);

        Loaded += OnLoaded;
        Closing += (_, e) => { e.Cancel = true; SavePosition(); Hide(); };

        try { foreach (var f in Directory.GetFiles(_clipTempDir)) File.Delete(f); } catch { }
    }

    // ───────────────────────── 启动 / 定位 ─────────────────────────

    private async void OnLoaded(object sender, RoutedEventArgs e)
    {
        RestorePosition();
        UpdateTooltip();
        UpdateStatus(LinkState.Searching);
        await Task.Run(() => LocateLoopAsync(_cts.Token));
    }

    private async Task LocateLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            PhoneInfo? found = null;
            try { found = await PhoneLocator.FindAsync(_phone?.Host ?? _cfg.PhoneHost, _cfg.Port, ct); }
            catch (OperationCanceledException) { return; }
            catch { /* 单次失败继续轮询 */ }

            if (ct.IsCancellationRequested) return;

            if (found != null)
            {
                _phone = found;
                _cfg.PhoneHost = found.Host;
                if (_state != LinkState.Sending) UpdateStatus(LinkState.Connected);
                UpdateTooltip();
            }
            else
            {
                _phone = null;
                if (_state != LinkState.Sending) UpdateStatus(LinkState.Offline);
                UpdateTooltip();
            }

            try { await Task.Delay(found != null ? 7000 : 3500, ct); }
            catch (OperationCanceledException) { return; }
        }
    }

    public async Task RescanAsync()
    {
        UpdateStatus(LinkState.Searching);
        _phone = null;
        var found = await PhoneLocator.FindAsync(_cfg.PhoneHost, _cfg.Port, _cts.Token);
        _phone = found;
        UpdateStatus(found != null ? LinkState.Connected : LinkState.Offline);
        UpdateTooltip();
        Flash(found != null ? $"已连上 {found.Name}" : "没找到手机，确认热点和 APP 已开启", found == null);
    }

    public void AskPhoneIp()
    {
        var dlg = new InputDialog("指定手机 IP",
            $"手机开热点时通常是网关地址（如 192.168.43.1）。端口 {_cfg.Port}。\n本机地址：{PhoneLocator.LocalAddressList()}",
            _cfg.PhoneHost ?? "") { Owner = this };
        if (dlg.ShowDialog() == true && dlg.Value.Length > 0)
        {
            _cfg.PhoneHost = dlg.Value;
            _cfg.Save();
            _ = RescanAsync();
        }
    }

    // ───────────────────────── 拖拽 / 粘贴 ─────────────────────────

    private void Window_DragOver(object sender, DragEventArgs e)
    {
        if (!e.Data.GetDataPresent(DataFormats.FileDrop))
        {
            e.Effects = DragDropEffects.None;
            e.Handled = true;
            return;
        }

        var paths = (string[])e.Data.GetData(DataFormats.FileDrop)!;
        var ok = paths.Any(p => !Directory.Exists(p) && MediaKinds.AlbumKind(p) != null);
        e.Effects = ok ? DragDropEffects.Copy : DragDropEffects.None;
        SetHighlight(ok);
        e.Handled = true;
    }

    private void Window_DragLeave(object sender, DragEventArgs e) => SetHighlight(false);

    private void Window_Drop(object sender, DragEventArgs e)
    {
        SetHighlight(false);
        if (!e.Data.GetDataPresent(DataFormats.FileDrop)) return;

        var paths = (string[])e.Data.GetData(DataFormats.FileDrop)!;
        var accepted = new List<string>();
        int skipped = 0;

        foreach (var p in paths)
        {
            if (Directory.Exists(p) || MediaKinds.AlbumKind(p) == null) { skipped++; continue; }
            accepted.Add(p);
        }

        if (accepted.Count == 0)
        {
            Flash("只认图片和视频，其它文件先不收", true);
            return;
        }

        foreach (var a in accepted) _queue.Enqueue(a);
        HintText.Text = _queue.Count > 1 ? $"排队 {_queue.Count} 个文件…" : "拖入图片 / 视频";
        if (skipped > 0) Flash($"跳过 {skipped} 个非图片/视频文件", true);

        _ = PumpAsync();
    }

    private void Window_KeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.V && Keyboard.Modifiers.HasFlag(ModifierKeys.Control))
        {
            TryQueueClipboardImage();
            e.Handled = true;
        }
        else if (e.Key == Key.Escape)
        {
            Hide();
        }
    }

    private void TryQueueClipboardImage()
    {
        try
        {
            if (Clipboard.ContainsFileDropList())
            {
                var files = Clipboard.GetFileDropList().Cast<string>().ToList();
                foreach (var f in files.Where(f => MediaKinds.AlbumKind(f) != null)) _queue.Enqueue(f);
                if (_queue.Count > 0) { _ = PumpAsync(); return; }
            }

            if (!Clipboard.ContainsImage()) { Flash("剪贴板里没有图片", true); return; }

            var src = Clipboard.GetImage();
            if (src is null) { Flash("剪贴板图片读不出来", true); return; }

            Directory.CreateDirectory(_clipTempDir);
            var path = Path.Combine(_clipTempDir, $"粘贴_{DateTime.Now:HHmmss}.png");
            var encoder = new PngBitmapEncoder();
            encoder.Frames.Add(BitmapFrame.Create(src));
            using (var fs = File.Create(path)) encoder.Save(fs);

            _queue.Enqueue(path);
            _ = PumpAsync();
        }
        catch (Exception ex)
        {
            Flash("读剪贴板失败：" + ex.Message, true);
        }
    }

    // ───────────────────────── 发送队列 ─────────────────────────

    private async Task PumpAsync()
    {
        if (_pumping) return;
        _pumping = true;

        try
        {
            while (_queue.Count > 0)
            {
                var path = _queue.Peek();
                var kind = MediaKinds.AlbumKind(path);
                if (kind == null || !File.Exists(path)) { _queue.Dequeue(); continue; }

                var phone = _phone ?? await PhoneLocator.FindAsync(_cfg.PhoneHost, _cfg.Port, _cts.Token);
                if (phone is null)
                {
                    Flash("没找到手机，文件先留在队列里", true);
                    break;
                }

                _phone = phone;
                var name = Path.GetFileName(path);

                ShowProgress($"发送中 {name}", 0);
                UpdateStatus(LinkState.Sending);

                try
                {
                    var progress = new Progress<double>(v => ShowProgress($"发送中 {name} · {v * 100:0}%", v));
                    await Uploader.UploadAsync(phone, path, progress, _cts.Token);

                    _sentCount++;
                    _queue.Dequeue();
                    FootText.Foreground = DimFoot;
                    FootText.Text = DefaultFoot();
                    HintText.Text = _queue.Count > 0 ? $"排队 {_queue.Count} 个文件…" : "拖入图片 / 视频";
                }
                catch (OperationCanceledException)
                {
                    break;
                }
                catch (Exception ex)
                {
                    _queue.Dequeue();
                    Flash("发送失败：" + ex.Message, true);
                    _phone = null;
                }
                finally
                {
                    HideProgress();
                    UpdateStatus(_phone != null ? LinkState.Connected : LinkState.Offline);
                }

                if (path.StartsWith(_clipTempDir, StringComparison.OrdinalIgnoreCase))
                {
                    try { File.Delete(path); } catch { }
                }
            }
        }
        finally
        {
            _pumping = false;
        }
    }

    // ───────────────────────── 界面状态 ─────────────────────────

    private void UpdateStatus(LinkState state)
    {
        _state = state;
        Dispatcher.Invoke(() =>
        {
            (Dot.Fill, StatusText.Text, StatusText.Foreground) = state switch
            {
                LinkState.Connected => (Green, _phone?.Name ?? "手机已连接", Freeze(Color.FromRgb(0xBB, 0xE7, 0xCD))),
                LinkState.Sending => (Blue, "发送中…", Freeze(Color.FromRgb(0xC3, 0xD4, 0xF7))),
                LinkState.Offline => (Red, "未连接 · 点我重试", Freeze(Color.FromRgb(0xE8, 0xB4, 0xB4))),
                _ => (Amber, "正在寻找手机…", Freeze(Color.FromRgb(0xB9, 0xC3, 0xD1)))
            };
            Dot.Effect = new System.Windows.Media.Effects.DropShadowEffect
            {
                BlurRadius = 10,
                ShadowDepth = 0,
                Opacity = 0.85,
                Color = ((SolidColorBrush)Dot.Fill).Color
            };
            // 托盘图标是 WinForms 对象，必须在 UI 线程动它
            LinkStateChanged?.Invoke(state);
        });
    }

    private void UpdateTooltip()
    {
        Dispatcher.Invoke(() =>
        {
            var phone = _phone is null ? "未连接" : $"{_phone.Name} · {_phone.Host}:{_phone.Port}";
            ToolTip = $"手机：{phone}\n本机：{PhoneLocator.LocalAddressList()}\n"
                      + $"收件口 {_cfg.InboxPort}：图片→{_cfg.InboxImageDir}，视频/音频→{_cfg.InboxMediaDir}\n"
                      + "拖入图片/视频即发送；双击可粘剪贴板图片";
        });
    }

    private void ShowProgress(string text, double value)
    {
        ProgressLayer.Visibility = Visibility.Visible;
        ProgressText.Text = text;
        Bar.Value = Math.Clamp(value, 0, 1);
    }

    private void HideProgress() => ProgressLayer.Visibility = Visibility.Collapsed;

    private void SetHighlight(bool on)
    {
        Dash.Stroke = on ? AccentStroke : IdleStroke;
        DropZone.Background = on
            ? Freeze(Color.FromArgb(0x1A, 0x5B, 0x8D, 0xEF))
            : Freeze(Color.FromArgb(0x0C, 0xFF, 0xFF, 0xFF));
        DropZone.CornerRadius = new CornerRadius(12);
    }

    private void Flash(string message, bool warn)
    {
        FootText.Text = message;
        FootText.Foreground = warn ? WarnFoot : DimFoot;

        _flashTimer?.Stop();
        _flashTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(3.2) };
        _flashTimer.Tick += (_, _) =>
        {
            _flashTimer?.Stop();
            FootText.Foreground = DimFoot;
            FootText.Text = DefaultFoot();
        };
        _flashTimer.Start();
    }

    /// <summary>底栏常态文案：两个方向的计数都报。</summary>
    private string DefaultFoot()
    {
        var parts = new List<string>();
        if (_sentCount > 0) parts.Add($"↑{_sentCount} 到手机");
        if (_inboxCount > 0) parts.Add($"↓{_inboxCount} 到电脑");
        return parts.Count == 0 ? "拖入即存进手机相册" : string.Join(" · ", parts);
    }

    // ───────────────────────── 手机 → 电脑 ─────────────────────────

    /// <summary>收件回调（线程池线程），转到 UI 线程刷底栏。</summary>
    public void OnInboxReceived(InboxItem item)
    {
        Dispatcher.BeginInvoke(() =>
        {
            _inboxCount++;
            FootText.Foreground = DimFoot;
            FootText.Text = $"↓ {item.Name} → {(item.Kind == "image" ? "Terraria" : "Video")}";
            HintText.Text = "拖入图片 / 视频";

            _flashTimer?.Stop();
            _flashTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(4) };
            _flashTimer.Tick += (_, _) =>
            {
                _flashTimer?.Stop();
                FootText.Foreground = DimFoot;
                FootText.Text = DefaultFoot();
            };
            _flashTimer.Start();
            UpdateTooltip();
        });
    }

    public void OnInboxProblem(string message) => Dispatcher.BeginInvoke(() => Flash(message, true));

    // ───────────────────────── 窗口位置 ─────────────────────────

    private void RestorePosition()
    {
        if (!double.IsNaN(_cfg.WinLeft) && !double.IsNaN(_cfg.WinTop))
        {
            Left = _cfg.WinLeft;
            Top = _cfg.WinTop;
        }
        else
        {
            var wa = SystemParameters.WorkArea;
            Left = wa.Right - Width - 18;
            Top = wa.Bottom - Height - 18;
        }

        var vx = SystemParameters.VirtualScreenLeft;
        var vy = SystemParameters.VirtualScreenTop;
        var vw = SystemParameters.VirtualScreenWidth;
        var vh = SystemParameters.VirtualScreenHeight;

        if (Left < vx - 20 || Left > vx + vw - 60) Left = vx + 60;
        if (Top < vy - 20 || Top > vy + vh - 60) Top = vy + 60;
    }

    public void SavePosition()
    {
        if (WindowState == WindowState.Normal && IsVisible)
        {
            _cfg.WinLeft = Left;
            _cfg.WinTop = Top;
        }
        _cfg.WinWidth = Width;
        _cfg.WinHeight = Height;
        _cfg.Save();
    }

    public void ShowFromTray()
    {
        Show();
        if (WindowState == WindowState.Minimized) WindowState = WindowState.Normal;
        Topmost = false;
        Topmost = true;
        Activate();
        Focus();
    }

    private void Header_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ClickCount == 2) { SavePosition(); Hide(); return; }
        if (e.ButtonState == MouseButtonState.Pressed)
        {
            try { DragMove(); } catch { }
            SavePosition();
        }
    }

    private void HideBtn_Click(object sender, RoutedEventArgs e)
    {
        SavePosition();
        Hide();
        Flash("已收进托盘，后台继续收文件", false);
    }

    private static SolidColorBrush Freeze(Color c)
    {
        var b = new SolidColorBrush(c);
        b.Freeze();
        return b;
    }
}
