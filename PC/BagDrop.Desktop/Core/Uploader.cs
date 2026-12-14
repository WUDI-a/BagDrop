using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;

namespace BagDrop;

public static class Uploader
{
    private static readonly HttpClient Http = new() { Timeout = Timeout.InfiniteTimeSpan };

    /// <summary>把文件原始字节 POST 到手机，手机端直接写进相册。返回手机的回执文本。</summary>
    public static async Task<string> UploadAsync(PhoneInfo phone, string path, IProgress<double> progress, CancellationToken ct)
    {
        var kind = MediaKinds.AlbumKind(path) ?? throw new InvalidOperationException("只支持图片和视频");
        var fi = new FileInfo(path);
        var total = Math.Max(1, fi.Length);

        using var req = new HttpRequestMessage(HttpMethod.Post, phone.UploadUrl(fi.Name, kind));
        req.Headers.ExpectContinue = false; // 手机端是极简服务，不要 100-continue 协商
        req.Content = new FileProgressContent(path, sent => progress.Report((double)sent / total));
        req.Content.Headers.ContentType = new MediaTypeHeaderValue("application/octet-stream");
        req.Content.Headers.ContentLength = fi.Length;

        using var resp = await Http.SendAsync(req, HttpCompletionOption.ResponseContentRead, ct);
        var body = await resp.Content.ReadAsStringAsync(ct);

        if (!resp.IsSuccessStatusCode)
        {
            var hint = resp.StatusCode == HttpStatusCode.NotFound
                ? "手机端没在监听（APP 服务被系统停了？打开 BagDrop 重新开启）"
                : body;
            throw new IOException($"{(int)resp.StatusCode} {hint}");
        }

        progress.Report(1);
        return body;
    }

    /// <summary>边读边报进度的上传内容。</summary>
    private sealed class FileProgressContent : HttpContent
    {
        private readonly string _path;
        private readonly Action<long> _report;

        public FileProgressContent(string path, Action<long> report)
        {
            _path = path;
            _report = report;
        }

        protected override async Task SerializeToStreamAsync(Stream stream, TransportContext? context)
            => await SerializeToStreamAsync(stream, context, CancellationToken.None);

        protected override async Task SerializeToStreamAsync(Stream stream, TransportContext? context, CancellationToken ct)
        {
            await using var fs = new FileStream(_path, FileMode.Open, FileAccess.Read, FileShare.Read, 1 << 16, true);
            var buffer = new byte[1 << 16];
            long sent = 0;
            int n;
            while ((n = await fs.ReadAsync(buffer, ct)) > 0)
            {
                await stream.WriteAsync(buffer.AsMemory(0, n), ct);
                sent += n;
                _report(sent);
            }
        }

        protected override bool TryComputeLength(out long length)
        {
            length = new FileInfo(_path).Length;
            return true;
        }
    }
}
