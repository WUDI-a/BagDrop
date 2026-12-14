using System.Diagnostics;
using System.Drawing;
using System.Windows;
using System.Windows.Forms;
using Microsoft.Win32;

namespace BagDrop;

/// <summary>托盘：后台常驻入口。</summary>
public sealed class TrayHost : IDisposable
{
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string RunValue = "BagDrop";

    private readonly MainWindow _win;
    private readonly AppConfig _cfg;
    private NotifyIcon? _icon;
    private ToolStripMenuItem? _statusItem;
    private ToolStripMenuItem? _autoItem;

    public TrayHost(MainWindow win, AppConfig cfg)
    {
        _win = win;
        _cfg = cfg;
    }

    public void Install()
    {
        var menu = new ContextMenuStrip { ShowImageMargin = false, Font = new Font("Microsoft YaHei UI", 9f) };

        _statusItem = new ToolStripMenuItem("正在寻找手机…") { Enabled = false };

        var show = new ToolStripMenuItem("显示悬浮窗", null, (_, _) => _win.ShowFromTray());
        var rescan = new ToolStripMenuItem("重新连接手机", null, async (_, _) => await _win.RescanAsync());
        var setIp = new ToolStripMenuItem("指定手机 IP…", null, (_, _) => _win.AskPhoneIp());
        _autoItem = new ToolStripMenuItem("开机自动启动", null, (_, _) => ToggleAutostart())
        {
            Checked = IsAutostartOn()
        };

        var openVideo = new ToolStripMenuItem(_cfg.InboxMediaDir, null, (_, _) => OpenFolder(_cfg.InboxMediaDir));
        var openTerraria = new ToolStripMenuItem(_cfg.InboxImageDir, null, (_, _) => OpenFolder(_cfg.InboxImageDir));
        var openInbox = new ToolStripMenuItem("打开收件文件夹");
        openInbox.DropDownItems.Add(openVideo);
        openInbox.DropDownItems.Add(openTerraria);

        var firewall = new ToolStripMenuItem("允许手机连电脑（防火墙）", null, (_, _) => AllowFirewall());

        var exit = new ToolStripMenuItem("退出", null, (_, _) => App.Quit());

        menu.Items.AddRange(new ToolStripItem[]
        {
            _statusItem, new ToolStripSeparator(),
            show, rescan, setIp, new ToolStripSeparator(),
            openInbox, firewall, _autoItem, new ToolStripSeparator(), exit
        });

        _icon = new NotifyIcon
        {
            Icon = LoadIcon(),
            Text = "BagDrop · 桌面投递",
            Visible = true,
            ContextMenuStrip = menu
        };
        _icon.MouseClick += (_, e) =>
        {
            if (e.Button == MouseButtons.Left) _win.ShowFromTray();
        };
        _icon.DoubleClick += (_, _) => _win.ShowFromTray();
    }

    public void UpdateState(LinkState state)
    {
        if (_statusItem is null) return;
        _statusItem.Text = state switch
        {
            LinkState.Connected => "● 手机已连接",
            LinkState.Sending => "● 正在发送…",
            LinkState.Offline => "○ 未连接手机",
            _ => "○ 正在寻找手机…"
        };
        if (_icon != null)
            _icon.Text = state switch
            {
                LinkState.Connected => "BagDrop · 已连接手机",
                LinkState.Sending => "BagDrop · 发送中",
                LinkState.Offline => "BagDrop · 未连接",
                _ => "BagDrop · 寻找手机中"
            };
    }

    private static void OpenFolder(string dir)
    {
        try
        {
            System.IO.Directory.CreateDirectory(dir);
            Process.Start(new ProcessStartInfo("explorer.exe", $"\"{dir}\"") { UseShellExecute = true });
        }
        catch { /* 打不开就算了 */ }
    }

    /// <summary>收件口要监听，Windows 防火墙默认拦入站；这里给 exe 加一条放行规则（需 UAC）。</summary>
    private static void AllowFirewall()
    {
        var answer = System.Windows.MessageBox.Show(
            "会为 BagDrop.exe 添加一条 Windows 防火墙「入站放行」规则，需要管理员权限（会弹 UAC）。\n\n"
            + "如果开机时 Windows 已经弹过「允许访问」并且点了允许，就不用再点这个。\n\n继续吗？",
            "允许手机连电脑",
            System.Windows.MessageBoxButton.OKCancel,
            System.Windows.MessageBoxImage.Question);

        if (answer != System.Windows.MessageBoxResult.OK) return;

        try
        {
            var exe = Environment.ProcessPath ?? "";
            var cmd = "/c netsh advfirewall firewall delete rule name=\"BagDrop\" >nul 2>&1 & "
                      + $"netsh advfirewall firewall add rule name=\"BagDrop\" dir=in action=allow "
                      + $"program=\"{exe}\" enable=yes profile=any";

            Process.Start(new ProcessStartInfo("cmd.exe", cmd)
            {
                UseShellExecute = true,
                Verb = "runas",
                WindowStyle = ProcessWindowStyle.Hidden
            });
        }
        catch (Exception ex)
        {
            System.Windows.MessageBox.Show("没加上：" + ex.Message, "BagDrop",
                System.Windows.MessageBoxButton.OK, System.Windows.MessageBoxImage.Warning);
        }
    }

    private void ToggleAutostart()
    {
        var on = !IsAutostartOn();
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunKey, true);
            if (key is null) return;
            if (on) key.SetValue(RunValue, $"\"{Environment.ProcessPath}\"");
            else key.DeleteValue(RunValue, false);

            _cfg.StartWithWindows = on;
            _cfg.Save();
        }
        catch { /* 注册表被策略挡了就算了 */ }

        if (_autoItem != null) _autoItem.Checked = IsAutostartOn();
    }

    private static bool IsAutostartOn()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunKey, false);
            return key?.GetValue(RunValue) is string s && s.Length > 0;
        }
        catch { return false; }
    }

    private static Icon LoadIcon()
    {
        try
        {
            var stream = System.Windows.Application.GetResourceStream(new Uri("pack://application:,,,/Resources/app.ico"))?.Stream;
            if (stream != null) return new Icon(stream, 32, 32);
        }
        catch { }

        try
        {
            if (Environment.ProcessPath is { } p)
            {
                var ico = Icon.ExtractAssociatedIcon(p);
                if (ico != null) return ico;
            }
        }
        catch { }

        return SystemIcons.Application;
    }

    public void Dispose()
    {
        if (_icon != null)
        {
            _icon.Visible = false;
            _icon.Dispose();
            _icon = null;
        }
    }
}
