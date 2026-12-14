using System.IO;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace BagDrop;

/// <summary>本地配置，落在 exe 同目录（便携），不可写时退回 %LOCALAPPDATA%。</summary>
public sealed class AppConfig
{
    public string? PhoneHost { get; set; }
    public int Port { get; set; } = 8848;

    // 手机 → 电脑
    public int InboxPort { get; set; } = 8850;
    public string InboxImageDir { get; set; } = @"D:\System\Video\Terraria";
    public string InboxMediaDir { get; set; } = @"D:\System\Video";

    public double WinLeft { get; set; } = double.NaN;
    public double WinTop { get; set; } = double.NaN;
    public double WinWidth { get; set; } = 252;
    public double WinHeight { get; set; } = 196;
    public double Opacity { get; set; } = 1.0;

    public bool StartWithWindows { get; set; }
    public bool PlaySound { get; set; } = true;

    [JsonIgnore]
    public string ConfigPath { get; private set; } = "";

    public static AppConfig Load()
    {
        var exeDir = Path.Combine(AppContext.BaseDirectory, "bagdrop.config.json");
        var fallback = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "BagDrop", "config.json");

        foreach (var candidate in new[] { exeDir, fallback })
        {
            try
            {
                if (!File.Exists(candidate)) continue;
                var cfg = JsonSerializer.Deserialize<AppConfig>(File.ReadAllText(candidate));
                if (cfg is null) continue;
                cfg.ConfigPath = candidate;
                return cfg;
            }
            catch { /* 配置损坏就用默认值，别影响启动 */ }
        }

        var fresh = new AppConfig { ConfigPath = exeDir };
        try
        {
            var probe = Path.Combine(AppContext.BaseDirectory, ".wtest");
            File.WriteAllText(probe, "x");
            File.Delete(probe);
        }
        catch
        {
            fresh.ConfigPath = fallback;
        }
        return fresh;
    }

    public void Save()
    {
        try
        {
            var target = string.IsNullOrEmpty(ConfigPath)
                ? Path.Combine(AppContext.BaseDirectory, "bagdrop.config.json")
                : ConfigPath;

            var dir = Path.GetDirectoryName(target);
            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);

            File.WriteAllText(target,
                JsonSerializer.Serialize(this, new JsonSerializerOptions { WriteIndented = true }));
        }
        catch { /* 配置写不进去不影响使用 */ }
    }
}
