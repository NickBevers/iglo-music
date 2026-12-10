import assert from 'node:assert/strict';
import test from 'node:test';
import { trackIndex } from './cover-carousel.mjs';

test('neighboring covers follow queue order and wrap only when repeating the queue', () => {
  assert.equal(trackIndex(1, -1, 3, 'off'), 0);
  assert.equal(trackIndex(1, 1, 3, 'off'), 2);
  assert.equal(trackIndex(0, -1, 3, 'off'), -1);
  assert.equal(trackIndex(2, 1, 3, 'one'), -1);
  assert.equal(trackIndex(0, -1, 3, 'all'), 2);
  assert.equal(trackIndex(2, 1, 3, 'all'), 0);
  assert.equal(trackIndex(0, -1, 1, 'all'), -1);
  assert.equal(trackIndex(-1, 0, 0, 'all'), -1);
});
