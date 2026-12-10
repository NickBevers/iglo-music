import assert from 'node:assert/strict';
import test from 'node:test';
import { nextRepeat, repeatLabel, livePosition, progress, trackCount, clearQueueText, upNext } from './playback.mjs';

test('repeat cycles off, all, one and names the current mode', () => {
  assert.equal(nextRepeat('off'), 'all');
  assert.equal(nextRepeat('all'), 'one');
  assert.equal(nextRepeat('one'), 'off');
  assert.equal(nextRepeat(undefined), 'off');
  assert.deepEqual(['off', 'all', 'one'].map(repeatLabel), ['Repeat off', 'Repeat all', 'Repeat one']);
});

test('the live position moves only while playing and stays within the track', () => {
  const track = { duration: 100 };
  assert.equal(livePosition({ track, position: 10, state: 'playing' }, 5000), 15);
  assert.equal(livePosition({ track, position: 10, state: 'paused' }, 5000), 10);
  assert.equal(livePosition({ track, position: 98, state: 'playing' }, 5000), 100);
  assert.equal(livePosition({ track: null, position: 10 }, 5000), 0);
  assert.equal(progress(25, 100), .25);
  assert.equal(progress(5, 0), 0);
  assert.equal(progress(200, 100), 1);
});

test('queue copy uses the singular for one track', () => {
  assert.equal(trackCount(1), '1 track');
  assert.equal(trackCount(3), '3 tracks');
  assert.equal(clearQueueText(1), 'This removes the 1 queued track and stops playback.');
  assert.equal(clearQueueText(4), 'This removes all 4 queued tracks and stops playback.');
});

test('up next follows the queue and wraps only when repeating all', () => {
  const queue = [{ id: 'a' }, { id: 'b' }];
  assert.equal(upNext({ queue, index: 0, repeat: 'off' }).id, 'b');
  assert.equal(upNext({ queue, index: 1, repeat: 'off' }), null);
  assert.equal(upNext({ queue, index: 1, repeat: 'all' }).id, 'a');
  assert.equal(upNext({ queue: [{ id: 'a' }], index: 0, repeat: 'all' }), null);
  assert.equal(upNext({ queue: [], index: -1 }), null);
});
