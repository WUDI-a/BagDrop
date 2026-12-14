using System.IO;
using System.Runtime.InteropServices;

namespace BagDrop;

/// <summary>
/// 命令行模式：--probe / --send / --serve，方便脚本和排查问题时不开界面。
/// 例：BagDrop.exe --send "D:\a.jpg" --host 192.168.43.1
/// </summary>
internal static class Cli
{
    [DllImport("kernel32.dll")]
    private static extern bool AttachConsole(int dwProcessId);

    private const int AttachParentProcess = -1;

    private static string _logPath = "";

    public static int Run(string[] args)
    {
        try { AttachConsole(AttachParentProcess); } catch { }
        try { Console.OutputEncoding = System.Text.Encoding.UTF8; } catch { }

        _logPath = Path.Combine(AppContext.BaseDirectory, "bagdrop-cli.log");
        try { File.WriteAllText(_logPath, ""); } catch { }

        var cfg = AppConfig.Load();

        string mode = args[0].ToLowerInvariant();
        string? host = null;
        string? imgDir = null;
        string? mediaDir = null;
        int port = cfg.Port;
        int inboxPort = cfg.InboxPort;
        var files = new List<string>();

        for (int i = 1; i < args.Length; i++)
        {
            var a = args[i];
            if (a == "--host" && i + 1 < args.Length) { host = args[++i]; }
            else if (a == "--port" && i + 1 < args.Length) { int.TryParse(args[++i], out port); }
            else if (a == "--inbox-port" && i + 1 < args.Length) { int.TryParse(args[++i], out inboxPort); }
            else if (a == "--img-dir" && i + 1 < args.Length) { imgDir = args[++i]; }
            else if (a == "--media-dir" && i + 1 < args.Length) { mediaDir = args[++i]; }
            else files.Add(a);
        }

        try
        {
            return mode switch
            {
                "--probe" => Probe(host, port),
                "--send" => Send(files, host, port).GetAwaiter().GetResult(),
                "--serve" => Serve(imgDir, mediaDir, inboxPort),
                _ => Usage()
            };
        }
        catch (Exception ex)
        {
            Write("错误：" + ex.Message);
            return 1;
        }
    }

    private static int Probe(string? host, int port)
    {
        Write($"本机地址：{PhoneLocator.LocalAddressList()}");
        var phone = PhoneLocator.FindAsync(host, port, CancellationToken.None).GetAwaiter().GetResult();
        if (phone is null)
        {
            Write("没有找到手机（确认手机开着热点、APP 里接收开关是开的）");
            return 2;
        }
        Write($"找到手机：{phone.Name} @ {phone.Host}:{phone.Port}");
        return 0;
    }

    private static async Task<int> Send(List<string> files, string? host, int port)
    {
        if (files.Count == 0) return Usage();

        var phone = await PhoneLocator.FindAsync(host, port, CancellationToken.None);
        if (phone is null)
        {
            Write("没有找到手机");
            return 2;
        }
        Write($"目标：{phone.Name} @ {phone.Host}:{phone.Port}");

        int failed = 0;
        foreach (var f in files)
        {
            if (!File.Exists(f)) { Write($"跳过（不存在）：{f}"); failed++; continue; }
            if (MediaKinds.AlbumKind(f) is null) { Write($"跳过（不是图片/视频）：{f}"); failed++; continue; }

            long total = new FileInfo(f).Length;
            int lastBucket = -1;
            var progress = new Progress<double>(v =>
            {
                int p = (int)(v * 100);
                if (p / 10 != lastBucket / 10) { Write($"  {Path.GetFileName(f)} {p}%"); lastBucket = p; }
            });

            try
            {
                await Uploader.UploadAsync(phone, f, progress, CancellationToken.None);
                Write($"已发送：{Path.GetFileName(f)}（{MediaKinds.FormatSize(total)}）");
            }
            catch (Exception ex)
            {
                Write($"失败：{Path.GetFileName(f)} → {ex.Message}");
                failed++;
            }
        }

        Write(failed == 0 ? $"全部完成，共 {files.Count} 个" : $"完成，失败 {failed} 个");
        return failed == 0 ? 0 : 3;
    }

    /// <summary>只开收件口跑着（前台），方便 curl / 手机联调。</summary>
    private static int Serve(string? imgDir, string? mediaDir, int port)
    {
        var cfg = AppConfig.Load();
        imgDir ??= cfg.InboxImageDir;
        mediaDir ??= cfg.InboxMediaDir;

        using var server = new InboxServer(port, imgDir, mediaDir,
            item => Write($"收到 {item.Name} ({item.Kind}) {MediaKinds.FormatSize(item.Bytes)} → {item.FullPath}"),
            msg => Write("问题：" + msg));
        using var beacon = new InboxBeacon(port);

        if (!server.Start()) return 5;
        beacon.Start();

        Write($"接件口 0.0.0.0:{port}");
        Write($"  图片 → {imgDir}");
        Write($"  视频/音频 → {mediaDir}");
        Write($"本机 IP：{PhoneLocator.LocalAddressList()}");
        Write($"UDP {InboxBeacon.Port} 应答手机查找");

        Thread.Sleep(Timeout.Infinite);
        return 0;
    }

    private static int Usage()
    {
        Write("BagDrop 命令行");
        Write("  BagDrop.exe --probe [--host IP] [--port 8848]                查找手机");
        Write("  BagDrop.exe --send 文件1 [文件2 ...] [--host IP]              发送到手机");
        Write("  BagDrop.exe --serve [--inbox-port 8850] [--img-dir X] [--media-dir Y]  只开收件口");
        return 64;
    }

    private static void Write(string line)
    {
        var entry = $"{DateTime.Now:HH:mm:ss} {line}";
        try { Console.WriteLine(line); } catch { }
        try { File.AppendAllText(_logPath, entry + Environment.NewLine); } catch { }
    }
}
