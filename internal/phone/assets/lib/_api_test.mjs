import test from 'node:test';
import assert from 'node:assert/strict';
import { request, setToken, authHeaders } from './api.mjs';

test('player token stays in the bearer header and changes include the guard', async () => {
  const original = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (path, options) => { calls.push({ path, ...options }); return new Response('{}', { status: 200 }); };
  try {
    setToken(' test-token ');
    await request('/api/state');
    await request('/api/seek', 'POST', { position: 15 });
    await request('/library/api/playlists/Evening', 'PUT', { tracks: ['one'] });
    await request('/library/api/playlists/Evening', 'DELETE');
    assert.equal(calls[0].headers.Authorization, 'Bearer test-token');
    assert.equal(calls[0].headers['X-Iglo-Request'], undefined);
    for (const call of calls.slice(1)) assert.equal(call.headers['X-Iglo-Request'], '1');
    assert.equal(calls[1].body, '{"position":15}');
    for (const call of calls) {
      assert.equal(call.credentials, 'omit');
      assert.equal(call.redirect, 'error');
      assert.ok(!call.path.includes('test-token'));
      assert.ok(!call.body?.includes('test-token'));
    }
    setToken(''); assert.deepEqual(authHeaders(), {});
  } finally { globalThis.fetch = original; setToken(''); }
});

test('empty replies and authentication errors are handled without echoing a token', async () => {
  const original = globalThis.fetch;
  try {
    globalThis.fetch = async () => new Response(null, { status: 204 });
    assert.equal(await request('/api/stop', 'POST'), null);
    globalThis.fetch = async () => new Response('{"error":"secret response"}', { status: 401 });
    await assert.rejects(request('/api/state'), error =>
      error.status === 401 && error.message.includes('player token') && !error.message.includes('secret response'));
  } finally { globalThis.fetch = original; }
});
