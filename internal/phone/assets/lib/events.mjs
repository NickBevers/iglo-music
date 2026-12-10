import { authHeaders } from './api.mjs';

// Keep partial frames across reads. Comments and other event types are ignored.
export function eventParser(onState) {
  let buffer = '';
  let event = '';
  return chunk => {
    buffer += chunk;
    let match;
    while ((match = /\r\n|\r|\n/.exec(buffer))) {
      // A CR at the end may be the first half of a CRLF.
      if (match[0] === '\r' && match.index === buffer.length - 1) break;
      const line = buffer.slice(0, match.index);
      buffer = buffer.slice(match.index + match[0].length);
      if (!line) { if (event === 'state') onState(); event = ''; }
      else if (line.startsWith('event:')) event = line.slice(6).trim();
    }
    if (buffer.length > 65536) throw new Error('The event stream sent a frame that was too large.');
  };
}

export function connectEvents(refresh, status) {
  let stopped = false;
  let timer;
  const controller = new AbortController();
  let retry = 1000;
  const poll = setInterval(() => refresh(), 60000);
  async function connect() {
    if (stopped) return;
    try {
      const response = await fetch('/api/events', { headers: authHeaders(), signal: controller.signal, credentials: 'omit', redirect: 'error', cache: 'no-store' });
      if (!response.ok || !response.body) throw new Error('No event stream');
      status('Connected'); retry = 1000;
      // Refresh after opening too, to cover a change between the first read and subscription.
      refresh();
      const parse = eventParser(refresh);
      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      try {
        while (!stopped) { const { value, done } = await reader.read(); if (done) break; parse(decoder.decode(value, { stream: true })); }
      } finally { await reader.cancel().catch(() => {}); reader.releaseLock(); }
    } catch { /* The minute poll keeps working while the stream reconnects. */ }
    if (!stopped) { status('Reconnecting'); timer = setTimeout(connect, retry); retry = Math.min(retry * 2, 30000); }
  }
  connect();
  return () => { stopped = true; clearInterval(poll); clearTimeout(timer); controller.abort(); };
}
