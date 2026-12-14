using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;

namespace BagDrop;

public sealed record InboxItem(string Name, string Kind, string FullPath, long Bytes);

/// <summary>
/// 手机 → 电脑的收件口：极简 HTTP（TCP），运行时不需要管理员权限，也绕开 HttpListener 的 URL ACL。
/// 图片进 InboxImageDir，视频/音频进 InboxMediaDir。
/// </summary>
public sealed class InboxServer : IDisposable
{
    private readonly int _port;
    private readonly string _imageDir;
    private readonly string _mediaDir;
    private readonly Action<InboxItem> _onReceived;
    private readonly Action<string> _onProblem;

    private TcpListener? _listener;
    private CancellationTokenSource? _cts;

    public bool Running { get; private set; }
    public string ImageDir => _imageDir;
    public string MediaDir => _mediaDir;

    public InboxServer(int port, string imageDir, string mediaDir,
        Action<InboxItem> onReceived, Action<string> onProblem)
    {
        _port = port;
        _imageDir = imageDir;
        _mediaDir = mediaDir;
        _onReceived = onReceived;
        _onProblem = onProblem;
    }

    public bool Start()
    {
        try
        {
            Directory.CreateDirectory(_imageDir);
            Directory.CreateDirectory(_mediaDir);
        }
        catch (Exception e)
        {
            _onProblem($"收件目录建不出来：{_imageDir} / {_mediaDir}（{e.Message}）");
            return false;
        }

        try
        {
            _cts = new CancellationTokenSource();
            _listener = new TcpListener(IPAddress.Any, _port);
            _listener.Start();
            Running = true;
            _ = AcceptLoopAsync(_cts.Token);
            return true;
        }
        catch (Exception e)
        {
            _onProblem($"收件端口 {_port} 起不来：{e.Message}");
            return false;
        }
    }

    public void Stop()
    {
        Running = false;
        try { _cts?.Cancel(); } catch { }
        try { _listener?.Stop(); } catch { }
        _listener = null;
    }

    public void Dispose() => Stop();

    private async Task AcceptLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            TcpClient client;
            try
            {
                client = await _listener!.AcceptTcpClientAsync(ct);
            }
            catch (OperationCanceledException) { break; }
            catch (ObjectDisposedException) { break; }
            catch (SocketException) { break; }

            _ = Task.Run(() => HandleAsync(client, ct), CancellationToken.None);
        }
    }

    private async Task HandleAsync(TcpClient client, CancellationToken ct)
    {
        using (client)
        {
            client.ReceiveTimeout = 30000;
            client.NoDelay = true;

            try
            {
                using var stream = client.GetStream();

                var requestLine = await ReadLineAsync(stream, ct);
                if (requestLine is null) return;

                var parts = requestLine.Split(' ');
                if (parts.Length < 2) return;
                var method = parts[0];
                var target = parts[1];

                long contentLength = -1;
                string? header;
                while ((header = await ReadLineAsync(stream, ct)) is { Length: > 0 })
                {
                    int idx = header.IndexOf(':');
                    if (idx <= 0) continue;
                    var key = header[..idx].Trim();
                    if (key.Equals("Content-Length", StringComparison.OrdinalIgnoreCase)
                        && long.TryParse(header[(idx + 1)..].Trim(), out var len))
                    {
                        contentLength = len;
                    }
                }

                var path = target;
                var query = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
                int qm = target.IndexOf('?');
                if (qm >= 0)
                {
                    path = target[..qm];
                    ParseQuery(target[(qm + 1)..], query);
                }

                if (path.Equals("/ping", StringComparison.OrdinalIgnoreCase))
                {
                    await RespondAsync(stream, 200, JsonSerializer.Serialize(new
                    {
                        ok = true,
                        app = "bagdrop-pc",
                        name = Environment.MachineName,
                        port = _port,
                        imageDir = _imageDir,
                        mediaDir = _mediaDir
                    }), ct);
                    return;
                }

                if (path.Equals("/upload", StringComparison.OrdinalIgnoreCase) && method == "POST")
                {
                    if (contentLength <= 0)
                    {
                        await RespondAsync(stream, 411, "{\"ok\":false,\"error\":\"missing content-length\"}", ct);
                        return;
                    }

                    query.TryGetValue("name", out var rawName);
                    query.TryGetValue("kind", out var rawKind);
                    var kind = rawKind ?? "image";

                    var dir = DestDirFor(rawName ?? "", kind);
                    var safe = SanitizeName(rawName, kind);
                    var full = UniquePath(dir, safe);

                    try
                    {
                        await using (var fs = new FileStream(full, FileMode.CreateNew, FileAccess.Write,
                                         FileShare.None, 1 << 16, true))
                        {
                            await CopyExactAsync(stream, fs, contentLength, ct);
                            await fs.FlushAsync(ct);
                        }
                    }
                    catch
                    {
                        try { File.Delete(full); } catch { }
                        throw;
                    }

                    var realKind = MediaKinds.KindOf(full) ?? kind;
                    await RespondAsync(stream, 200, JsonSerializer.Serialize(new
                    {
                        ok = true,
                        name = Path.GetFileName(full),
                        where = dir
                    }), ct);

                    _onReceived(new InboxItem(Path.GetFileName(full), realKind, full, contentLength));
                    return;
                }

                await RespondAsync(stream, 404, "{\"ok\":false,\"error\":\"not found\"}", ct);
            }
            catch (OperationCanceledException) { }
            catch (Exception e)
            {
                _onProblem("收件出错：" + e.Message);
            }
        }
    }

    private string DestDirFor(string name, string kind)
    {
        var byExt = MediaKinds.KindOf(name);
        if (byExt == "image") return _imageDir;
        if (byExt is "video" or "audio") return _mediaDir;
        return kind.Equals("image", StringComparison.OrdinalIgnoreCase) ? _imageDir : _mediaDir;
    }

    private static async Task CopyExactAsync(Stream from, Stream to, long length, CancellationToken ct)
    {
        var buffer = new byte[1 << 16];
        long left = length;
        while (left > 0)
        {
            int want = (int)Math.Min(buffer.Length, left);
            int read = await from.ReadAsync(buffer.AsMemory(0, want), ct);
            if (read <= 0) throw new IOException("连接断了，文件没收全");
            await to.WriteAsync(buffer.AsMemory(0, read), ct);
            left -= read;
        }
    }

    private static async Task RespondAsync(Stream stream, int code, string json, CancellationToken ct)
    {
        var body = Encoding.UTF8.GetBytes(json);
        var head = $"HTTP/1.1 {code} {(code == 200 ? "OK" : "Error")}\r\n"
                   + "Content-Type: application/json; charset=utf-8\r\n"
                   + $"Content-Length: {body.Length}\r\n"
                   + "Connection: close\r\n\r\n";
        await stream.WriteAsync(Encoding.UTF8.GetBytes(head), ct);
        await stream.WriteAsync(body, ct);
        await stream.FlushAsync(ct);
    }

    private static async Task<string?> ReadLineAsync(Stream stream, CancellationToken ct)
    {
        var buf = new List<byte>(160);
        var one = new byte[1];
        while (true)
        {
            int n = await stream.ReadAsync(one, ct);
            if (n == 0) return buf.Count == 0 ? null : Encoding.UTF8.GetString(buf.ToArray());
            if (one[0] == (byte)'\n') break;
            if (one[0] != (byte)'\r') buf.Add(one[0]);
            if (buf.Count > 16384) break;
        }
        return Encoding.UTF8.GetString(buf.ToArray());
    }

    private static void ParseQuery(string raw, Dictionary<string, string> into)
    {
        foreach (var pair in raw.Split('&'))
        {
            if (pair.Length == 0) continue;
            int eq = pair.IndexOf('=');
            try
            {
                if (eq < 0) into[pair] = "";
                else
                {
                    var key = Uri.UnescapeDataString(pair[..eq]);
                    var value = Uri.UnescapeDataString(pair[(eq + 1)..]);
                    into[key] = value;
                }
            }
            catch { /* 参数坏了就当没有 */ }
        }
    }

    private static string SanitizeName(string? raw, string kind)
    {
        var isVideo = kind.Equals("video", StringComparison.OrdinalIgnoreCase);
        var isAudio = kind.Equals("audio", StringComparison.OrdinalIgnoreCase);
        var fallback = $"{(isVideo ? "video" : isAudio ? "audio" : "image")}_{DateTime.Now:yyyyMMdd_HHmmss}"
                       + (isVideo ? ".mp4" : isAudio ? ".m4a" : ".jpg");

        if (string.IsNullOrWhiteSpace(raw)) return fallback;

        var name = raw;
        foreach (var c in Path.GetInvalidFileNameChars())
            name = name.Replace(c, '_');
        name = name.Trim();
        if (name.Length == 0) return fallback;

        if (name.LastIndexOf('.') <= 0)
            name += isVideo ? ".mp4" : isAudio ? ".m4a" : ".jpg";

        if (name.Length > 96)
        {
            int dot = name.LastIndexOf('.');
            name = name[..Math.Max(1, 88 - (name.Length - dot))] + name[dot..];
        }
        return name;
    }

    private static string UniquePath(string dir, string fileName)
    {
        var path = Path.Combine(dir, fileName);
        if (!File.Exists(path)) return path;

        int dot = fileName.LastIndexOf('.');
        var stem = dot > 0 ? fileName[..dot] : fileName;
        var ext = dot > 0 ? fileName[dot..] : "";
        for (int i = 1; i < 5000; i++)
        {
            var candidate = Path.Combine(dir, $"{stem}_{i}{ext}");
            if (!File.Exists(candidate)) return candidate;
        }
        return Path.Combine(dir, $"{stem}_{DateTime.Now:HHmmssfff}{ext}");
    }
}
