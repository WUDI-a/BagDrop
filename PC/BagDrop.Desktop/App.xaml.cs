using System.Windows;

namespace BagDrop;

public partial class App : Application
{
    private const string MutexName = "Global\\BagDrop-SingleInstance-9F3A";

    private Mutex? _mutex;
    private TrayHost? _tray;
    private InboxServer? _inbox;
    private InboxBeacon? _beacon;

    public static MainWindow? MainWin { get; private set; }
    public static AppConfig Config { get; private set; } = new();
    public static InboxServer? Inbox { get; private set; }

    protected override void OnStartup(StartupEventArgs e)
    {
        if (e.Args.Length >= 2 && e.Args[0] == "--shot")
        {
            RenderShot(e.Args[1]);
            return;
        }

        if (e.Args.Length > 0 && e.Args[0].StartsWith("--", StringComparison.Ordinal))
        {
            // 放到线程池跑，避免阻塞 UI 线程时 await 回来要 Dispatcher 造成死锁
            var code = Task.Run(() => Cli.Run(e.Args)).GetAwaiter().GetResult();
            Environment.ExitCode = code;
            Shutdown(code);
            return;
        }

        _mutex = new Mutex(true, MutexName, out bool isFirst);
        if (!isFirst)
        {
            Shutdown();
            return;
        }

        base.OnStartup(e);

        Config = AppConfig.Load();

        MainWin = new MainWindow(Config);
        MainWin.Show();

        _tray = new TrayHost(MainWin, Config);
        _tray.Install();

        MainWin.LinkStateChanged += s => _tray?.UpdateState(s);

        // 手机 → 电脑：收件口 + 让手机能搜到咱们的应答
        var imgDir = string.IsNullOrWhiteSpace(Config.InboxImageDir) ? @"D:\System\Video\Terraria" : Config.InboxImageDir;
        var mediaDir = string.IsNullOrWhiteSpace(Config.InboxMediaDir) ? @"D:\System\Video" : Config.InboxMediaDir;
        var inboxPort = Config.InboxPort <= 0 ? 8850 : Config.InboxPort;

        _inbox = new InboxServer(inboxPort, imgDir, mediaDir,
            item => MainWin?.OnInboxReceived(item),
            msg => MainWin?.OnInboxProblem(msg));
        Inbox = _inbox;
        _inbox.Start();

        _beacon = new InboxBeacon(inboxPort);
        _beacon.Start();
    }

    public static void Quit()
    {
        MainWin?.SavePosition();
        Config.Save();
        Current.Shutdown();
    }

    /// <summary>调试用：把悬浮窗渲染成 PNG，方便检查版式（--shot 路径）。</summary>
    private void RenderShot(string path)
    {
        var win = new MainWindow(new AppConfig { WinLeft = 200, WinTop = 200 });
        win.Show();

        var timer = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromMilliseconds(800) };
        timer.Tick += (_, _) =>
        {
            timer.Stop();
            try
            {
                win.UpdateLayout();
                var dpi = System.Windows.Media.VisualTreeHelper.GetDpi(win);
                var rtb = new System.Windows.Media.Imaging.RenderTargetBitmap(
                    (int)(win.ActualWidth * dpi.DpiScaleX),
                    (int)(win.ActualHeight * dpi.DpiScaleY),
                    96 * dpi.DpiScaleX, 96 * dpi.DpiScaleY,
                    System.Windows.Media.PixelFormats.Pbgra32);
                rtb.Render(win);

                var encoder = new System.Windows.Media.Imaging.PngBitmapEncoder();
                encoder.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(rtb));
                using (var fs = System.IO.File.Create(path)) encoder.Save(fs);
            }
            catch { /* 调试功能，失败不影响正常使用 */ }
            Shutdown();
        };
        timer.Start();
    }

    protected override void OnExit(ExitEventArgs e)
    {
        _inbox?.Dispose();
        _beacon?.Dispose();
        _tray?.Dispose();
        _mutex?.Dispose();
        base.OnExit(e);
    }
}
