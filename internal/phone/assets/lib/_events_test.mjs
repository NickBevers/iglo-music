import test from 'node:test';
import assert from 'node:assert/strict';
import { eventParser } from './events.mjs';

test('state frames survive every byte boundary, CRLF and comments', () => {
  const stream = ': keep alive\r\n\r\nevent: state\r\ndata: \r\n\r\nevent: other\n\nevent: state\n\n';
  for (let split = 0; split <= stream.length; split++) {
    let count = 0;
    const parse = eventParser(() => count++);
    parse(stream.slice(0, split)); parse(stream.slice(split));
    assert.equal(count, 2, `split ${split}`);
  }
});

test('incomplete frames wait and comments do not count as state', () => {
  let count = 0;
  const parse = eventParser(() => count++);
  for (const byte of ': heartbeat\n\nevent: state\n') parse(byte);
  assert.equal(count, 0);
  parse('\n');
  assert.equal(count, 1);
});

test('a stream cannot grow a partial line without a bound', () => {
  assert.throws(() => eventParser(() => {})('x'.repeat(65537)), /too large/);
});
