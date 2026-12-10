import test from 'node:test';
import assert from 'node:assert/strict';
import { stateReader } from './state.mjs';

const tick = () => new Promise(resolve => setImmediate(resolve));

test('notifications during a state read trigger one fresh read', async () => {
  const reads = [];
  const states = [];
  const reader = stateReader(() => new Promise(resolve => reads.push(resolve)), state => states.push(state), assert.fail);
  const first = reader.refresh();
  assert.equal(reader.refresh(), first);
  assert.equal(reader.refresh(), first);
  reads[0]('playing');
  await tick();
  assert.equal(reads.length, 2);
  reads[1]('paused');
  await first;
  assert.deepEqual(states, ['playing', 'paused']);
});

test('changing the connection discards old state without losing a new read', async () => {
  const reads = [];
  const states = [];
  const reader = stateReader(() => new Promise(resolve => reads.push(resolve)), state => states.push(state), assert.fail);
  const old = reader.refresh();
  reader.invalidate();
  const current = reader.refresh();
  reads[0]('old player');
  await old;
  assert.equal(reader.refresh(), current);
  reads[1]('new player');
  await tick();
  reads[2]('latest state');
  await current;
  assert.deepEqual(states, ['new player', 'latest state']);
});
