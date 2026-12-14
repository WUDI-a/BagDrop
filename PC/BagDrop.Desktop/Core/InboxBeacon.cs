using System.Net;
using System.Net.Sockets;
using System.Text;

namespace BagDrop;

/// <summary>
/// UDP 8851：手机广播找电脑，电脑报出自己的接件端口和机器名。
/// 手机在热点里当网关，电脑是 DHCP 客户端，IP 不固定，所以靠这个让手机找到我们。
/// </summary>
public sealed class InboxBeacon : IDisposable
{
    public const int Port = 8851;
    private const string FindMagic = "BAGDROP_FIND_PC_V1";
    private const string ReplyMagic = "BAGDROP_PC_HERE_V1";

    private readonly int _inboxPort;
    private UdpClient? _udp;
    private CancellationTokenSource? _cts;

    public bool Running { get; private set; }

    public InboxBeacon(int inboxPort)
    {
        _inboxPort = inboxPort;
    }

    public bool Start()
    {
        try
        {
            _udp = new UdpClient();
            _udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            _udp.Client.Bind(new IPEndPoint(IPAddress.Any, Port));
            _cts = new CancellationTokenSource();
            Running = true;
            _ = LoopAsync(_cts.Token);
            return true;
        }
        catch
        {
            Running = false;
            return false;
        }
    }

    public void Stop()
    {
        Running = false;
        try { _cts?.Cancel(); } catch { }
        try { _udp?.Dispose(); } catch { }
        _udp = null;
    }

    public void Dispose() => Stop();

    private async Task LoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                var packet = await _udp!.ReceiveAsync(ct);
                var text = Encoding.UTF8.GetString(packet.Buffer);
                if (!text.StartsWith(FindMagic, StringComparison.Ordinal)) continue;

                var reply = Encoding.UTF8.GetBytes($"{ReplyMagic} {_inboxPort} {Environment.MachineName}");
                await _udp.SendAsync(reply, new IPEndPoint(packet.RemoteEndPoint.Address, packet.RemoteEndPoint.Port));
            }
            catch (OperationCanceledException) { break; }
            catch (ObjectDisposedException) { break; }
            catch (SocketException) { break; }
            catch { /* 单条异常继续等 */ }
        }
    }
}
