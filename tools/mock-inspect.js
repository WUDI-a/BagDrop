const http = require('http');
http.createServer((req, res) => {
  console.log('--- request ---');
  console.log(req.method, req.url);
  console.log(JSON.stringify(req.headers, null, 2));
  let bytes = 0;
  req.on('data', (c) => { bytes += c.length; });
  req.on('end', () => {
    console.log('body bytes', bytes);
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end('{"ok":true}');
  });
}).listen(8850, '127.0.0.1', () => console.log('inspect on 8850'));
