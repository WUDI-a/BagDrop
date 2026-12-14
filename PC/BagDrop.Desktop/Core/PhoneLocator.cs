using System.Net;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;

namespace BagDrop;

/// <summary>
/// 找手机：优先用上次地址 → UDP 广播 → 网关/热点常见地址探测。
/// 手机开热点时它就是网关（192.168.43.1 / 192.168.137.1 / 172.20.10.1 …）。
/// </summary>
public static class PhoneLocator
{
    public const int DiscoveryPort = 8849;
    private const string ProbeMagic = "BAGDROP_DISCOVER_V1";
    private const string ReplyMagic = "BAGDROP_HERE_V1";

    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMilliseconds(1300) };

    public static async Task<PhoneInfo?> FindAsync(string? preferredHost, int port, CancellationToken ct)
    {
        if (!string.IsNullOrWhiteSpace(preferredHost))
        {
            var known = await TryPingAsync(preferredHost!.Trim(), port, ct);
            if (known != null) return known;
        }

        var viaUdp = await DiscoverUdpAsync(port, TimeSpan.FromMilliseconds(1500), ct);
        if (viaUdp != null) return viaUdp;

        var candidates = CandidateHosts();
        var tasks = candidates.Select(h => TryPingAsync(h, port, ct)).ToList();
        while (tasks.Count > 0)
        {
            var done = await Task.WhenAny(tasks);
            tasks.Remove(done);
            var r = await done;
            if (r != null) return r;
        }

        return null;
    }

    public static async Task<PhoneInfo?> TryPingAsync(string host, int port, CancellationToken ct)
    {
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, $"http://{host}:{port}/ping");
            using var resp = await Http.SendAsync(req, HttpCompletionOption.ResponseContentRead, ct);
            if (!resp.IsSuccessStatusCode) return null;

            var body = await resp.Content.ReadAsStringAsync(ct);
            string name = "手机";
            try
            {
                using var doc = JsonDocument.Parse(body);
                if (doc.RootElement.TryGetProperty("name", out var n) && n.GetString() is { Length: > 0 } s)
                    name = s;
            }
            catch { /* 只要通了就算连接成功 */ }

            return new PhoneInfo { Host = host, Port = port, Name = name };
        }
        catch
        {
            return null;
        }
    }

    private static async Task<PhoneInfo?> DiscoverUdpAsync(int port, TimeSpan window, CancellationToken outer)
    {
        try
        {
            using var udp = new UdpClient();
            udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            udp.Client.Bind(new IPEndPoint(IPAddress.Any, 0));
            udp.EnableBroadcast = true;

            var magic = Encoding.UTF8.GetBytes(ProbeMagic);
            foreach (var target in BroadcastAddresses())
            {
                try { await udp.SendAsync(magic, magic.Length, new IPEndPoint(target, DiscoveryPort)); }
                catch { /* 某些网卡不支持广播，跳过 */ }
            }

            using var cts = CancellationTokenSource.CreateLinkedTokenSource(outer);
            cts.CancelAfter(window);

            while (true)
            {
                var res = await udp.ReceiveAsync(cts.Token);
                var text = Encoding.UTF8.GetString(res.Buffer);
                if (!text.StartsWith(ReplyMagic, StringComparison.Ordinal)) continue;

                var parts = text.Split(' ');
                int p = parts.Length > 1 && int.TryParse(parts[1], out var parsed) ? parsed : port;
                string name = parts.Length > 2 ? string.Join(' ', parts.Skip(2)) : "手机";
                var host = res.RemoteEndPoint.Address.ToString();

                return await TryPingAsync(host, p, outer)
                       ?? new PhoneInfo { Host = host, Port = p, Name = name };
            }
        }
        catch (OperationCanceledException) { return null; }
        catch (SocketException) { return null; }
        catch (ObjectDisposedException) { return null; }
    }

    private static IEnumerable<IPAddress> BroadcastAddresses()
    {
        var list = new List<IPAddress>();
        foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (ni.OperationalStatus != OperationalStatus.Up) continue;
            if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;

            IPInterfaceProperties props;
            try { props = ni.GetIPProperties(); } catch { continue; }

            foreach (var ua in props.UnicastAddresses)
            {
                if (!MediaKinds.IsLocalIp(ua.Address)) continue;
                if (ua.IPv4Mask is null) continue;
                var ip = ua.Address.GetAddressBytes();
                var mask = ua.IPv4Mask.GetAddressBytes();
                var bc = new byte[4];
                for (int i = 0; i < 4; i++) bc[i] = (byte)(ip[i] | (mask[i] ^ 0xFF));
                list.Add(new IPAddress(bc));
            }
        }
        list.Add(IPAddress.Broadcast);
        return list.Distinct();
    }

    /// <summary>可能的手机地址：本机所在网段的网关位，加上各家热点的固定网关。</summary>
    private static IEnumerable<string> CandidateHosts()
    {
        var result = new List<string>();

        foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (ni.OperationalStatus != OperationalStatus.Up) continue;
            if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;

            IPInterfaceProperties props;
            try { props = ni.GetIPProperties(); } catch { continue; }

            foreach (var ua in props.UnicastAddresses)
            {
                if (!MediaKinds.IsLocalIp(ua.Address) || ua.IPv4Mask is null) continue;
                var ip = ua.Address.GetAddressBytes();
                var mask = ua.IPv4Mask.GetAddressBytes();
                var net = new byte[4];
                for (int i = 0; i < 4; i++) net[i] = (byte)(ip[i] & mask[i]);
                for (int host = 1; host <= 4; host++)
                {
                    var g = (byte[])net.Clone();
                    g[3] = (byte)(g[3] + host);
                    if (g[3] == ip[3] && g[0] == ip[0] && g[1] == ip[1] && g[2] == ip[2]) continue;
                    result.Add(new IPAddress(g).ToString());
                }
            }
        }

        result.AddRange(new[]
        {
            "192.168.43.1",   // Android 热点
            "192.168.137.1",  // Windows 热点 / ICS
            "192.168.42.129", // USB 网络共享
            "172.20.10.1",    // 部分共享网络
            "192.168.0.1",
            "192.168.1.1"
        });

        return result.Distinct();
    }

    public static string LocalAddressList()
    {
        var parts = new List<string>();
        foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (ni.OperationalStatus != OperationalStatus.Up) continue;
            if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
            try
            {
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                    if (MediaKinds.IsLocalIp(ua.Address)) parts.Add(ua.Address.ToString());
            }
            catch { }
        }
        return parts.Count == 0 ? "无网络" : string.Join(" / ", parts);
    }
}
