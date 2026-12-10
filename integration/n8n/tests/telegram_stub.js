// Local Telegram Bot API stand-in for e2e_local.py. The rule version selects the behaviour.
const http = require('http');

let calls = [];

http.createServer((request, response) => {
  const chunks = [];
  request.on('data', (chunk) => chunks.push(chunk));
  request.on('end', () => {
    const answer = (status, body) => {
      response.writeHead(status, { 'Content-Type': 'application/json' });
      response.end(JSON.stringify(body));
    };
    if (request.url === '/calls') return answer(200, calls);
    if (!request.url.endsWith('/sendMessage')) return answer(404, { ok: false, description: 'Not Found' });
    const message = JSON.parse(Buffer.concat(chunks).toString('utf8'));
    // Every call keeps its chat_id so smoke tests can verify per-user routing (GET /calls).
    calls.push({ ...message, chat_id: String(message.chat_id) });
    const version = Number((/version (\d+) /.exec(message.text) || [])[1]);
    const failure = (status, description) => answer(status, { ok: false, error_code: status, description });
    const sent = () => answer(200, { ok: true, result: { message_id: calls.length } });
    if (version === 400) return failure(400, 'Bad Request: chat not found');
    if (version === 403) return failure(403, 'Forbidden: bot was blocked by the user');
    if (version === 429) return failure(429, 'Too Many Requests: retry after 1');
    if (version === 500) return failure(500, 'Internal Server Error');
    if (version === 502) return failure(502, 'Bad Gateway');
    if (version === 599) return request.socket.destroy();
    if (version === 700) return setTimeout(sent, 4000);
    if (version === 701) return setTimeout(sent, 7000);
    return sent();
  });
}).listen(8081, '0.0.0.0');
