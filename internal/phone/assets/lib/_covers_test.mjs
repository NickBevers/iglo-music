import assert from 'node:assert/strict';
import test from 'node:test';
import { urlCache } from './covers.mjs';

test('the cover cache stays bounded and revokes what it drops', () => {
  const revoked = [];
  const cache = urlCache(2, url => revoked.push(url));
  cache.set('a', 'blob:a');
  cache.set('b', 'blob:b');
  cache.get('a');
  cache.set('c', 'blob:c');
  assert.equal(cache.size, 2);
  assert.deepEqual(revoked, ['blob:b']);
  assert.equal(cache.get('b'), undefined);
  assert.equal(cache.get('a'), 'blob:a');
});

test('missing covers are remembered without a URL to revoke', () => {
  const revoked = [];
  const cache = urlCache(1, url => revoked.push(url));
  cache.set('none', null);
  assert.equal(cache.has('none'), true);
  assert.equal(cache.get('none'), null);
  cache.set('x', 'blob:x');
  assert.deepEqual(revoked, []);
  cache.clear();
  assert.deepEqual(revoked, ['blob:x']);
});

test('covers still on screen are kept past the limit', () => {
  const revoked = [];
  const shown = new Set(['a']);
  const cache = urlCache(1, url => revoked.push(url), key => shown.has(key));
  cache.set('a', 'blob:a');
  cache.set('b', 'blob:b');
  assert.deepEqual(revoked, []);
  assert.equal(cache.size, 2);
  cache.set('c', 'blob:c');
  assert.deepEqual(revoked, ['blob:b']);
  shown.clear();
  cache.trim();
  assert.deepEqual(revoked, ['blob:b', 'blob:a']);
});
