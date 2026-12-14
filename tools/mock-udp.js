// 只做 UDP 发现应答的模拟端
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
udp.bind(8849, () => console.log('udp beacon listening 8849'));
