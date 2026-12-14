using System.IO;
using System.Net;

namespace BagDrop;

public enum LinkState
{
    Searching,
    Connected,
    Offline,
    Sending
}

public sealed class PhoneInfo
{
    public string Host { get; init; } = "";
    public int Port { get; init; } = 8848;
    public string Name { get; init; } = "手机";

    public string UploadUrl(string fileName, string kind) =>
        $"http://{Host}:{Port}/upload?name={Uri.EscapeDataString(fileName)}&kind={kind}";

    public override string ToString() => $"{Name} ({Host}:{Port})";
}

public static class MediaKinds
{
    private static readonly HashSet<string> ImageExt = new(StringComparer.OrdinalIgnoreCase)
    {
        ".jpg", ".jpeg", ".png", ".gif", ".bmp", ".webp", ".heic", ".heif", ".avif", ".tif", ".tiff", ".jfif"
    };

    private static readonly HashSet<string> VideoExt = new(StringComparer.OrdinalIgnoreCase)
    {
        ".mp4", ".m4v", ".mov", ".mkv", ".avi", ".webm", ".3gp", ".3g2", ".ts", ".flv", ".wmv", ".mpg", ".mpeg"
    };

    private static readonly HashSet<string> AudioExt = new(StringComparer.OrdinalIgnoreCase)
    {
        ".mp3", ".m4a", ".aac", ".flac", ".wav", ".ogg", ".oga", ".opus", ".wma",
        ".amr", ".ape", ".aif", ".aiff", ".mid", ".midi", ".weba"
    };

    public static string? KindOf(string path)
    {
        var ext = Path.GetExtension(path);
        if (ImageExt.Contains(ext)) return "image";
        if (VideoExt.Contains(ext)) return "video";
        if (AudioExt.Contains(ext)) return "audio";
        return null;
    }

    /// <summary>能给手机相册的只有图片和视频；音频进不了相册，别让它走到那条路。</summary>
    public static string? AlbumKind(string path)
    {
        var kind = KindOf(path);
        return kind is "image" or "video" ? kind : null;
    }

    public static string MimeOf(string ext) => ext.ToLowerInvariant() switch
    {
        ".jpg" or ".jpeg" or ".jfif" => "image/jpeg",
        ".png" => "image/png",
        ".gif" => "image/gif",
        ".bmp" => "image/bmp",
        ".webp" => "image/webp",
        ".heic" => "image/heic",
        ".heif" => "image/heif",
        ".avif" => "image/avif",
        ".tif" or ".tiff" => "image/tiff",
        ".mp4" or ".m4v" => "video/mp4",
        ".mov" => "video/quicktime",
        ".mkv" => "video/x-matroska",
        ".avi" => "video/x-msvideo",
        ".webm" => "video/webm",
        ".3gp" => "video/3gpp",
        ".ts" => "video/mp2t",
        ".flv" => "video/x-flv",
        ".wmv" => "video/x-ms-wmv",
        ".mpg" or ".mpeg" => "video/mpeg",
        _ => "application/octet-stream"
    };

    public static string FormatSize(long bytes) => bytes switch
    {
        < 1024 => $"{bytes} B",
        < 1024 * 1024 => $"{bytes / 1024.0:0.#} KB",
        < 1024L * 1024 * 1024 => $"{bytes / 1024.0 / 1024.0:0.#} MB",
        _ => $"{bytes / 1024.0 / 1024.0 / 1024.0:0.##} GB"
    };

    public static bool IsLocalIp(IPAddress ip)
    {
        if (ip.AddressFamily != System.Net.Sockets.AddressFamily.InterNetwork) return false;
        var b = ip.GetAddressBytes();
        if (b[0] == 127) return false;
        if (b[0] == 169 && b[1] == 254) return false;
        return true;
    }
}
