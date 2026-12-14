// 模拟手机端协议，用来在没有真机时验证 PC 上传链路
const http = require('http');
const fs = require('fs');
const path = require('path');

const out = process.argv[2] || path.join(__dirname, 'recv');
fs.mkdirSync(out, { recursive: true });

http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  if (u.pathname === '/ping') {
    res.writeHead(200, { 'content-type': 'application/json' });
    return res.end(JSON.stringify({ ok: true, app: 'bagdrop', name: 'MockPhone', port: 8848, ver: 1 }));
  }
  if (u.pathname === '/upload' && req.method === 'POST') {
    const name = path.basename(u.searchParams.get('name') || 'x.bin');
    const kind = u.searchParams.get('kind') || 'image';
    const dest = path.join(out, name);
    const ws = fs.createWriteStream(dest);
    req.pipe(ws);
    ws.on('finish', () => {
      const size = fs.statSync(dest).size;
      console.log(`recv ${name} (${kind}) ${size} bytes`);
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ ok: true, name, where: 'Pictures/BagDrop' }));
    });
    ws.on('error', (e) => { res.writeHead(500); res.end(String(e)); });
    return;
  }
  res.writeHead(404);
  res.end('not found');
}).listen(8848, '0.0.0.0', () => console.log('mock phone listening 8848 ->', out));

// UDP 发现应答
const dgram = require('dgram');
const udp = dgram.createSocket({ type: 'udp4', reuseAddr: true });
udp.on('message', (msg, rinfo) => {
  const text = msg.toString('utf8');
  if (text.startsWith('BAGDROP_DISCOVER_V1')) {
    console.log('discovery from', rinfo.address + ':' + rinfo.port);
    const reply = Buffer.from('BAGDROP_HERE_V1 8848 MockPhone');
    udp.send(reply, 0, reply.length, rinfo.port, rinfo.address);
  }
});
udp.bind(8849, () => console.log('mock phone udp 8849'));
