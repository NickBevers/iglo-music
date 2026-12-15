import assert from 'node:assert/strict';
import test from 'node:test';
import { revealOffset } from './focus-scroll.mjs';

// A list 520 px high whose bottom 92 px lie under the mini player.
const view = { viewTop: 0, viewBottom: 428, max: 1000 };

test('a row that is already in view keeps the offset', () => {
  assert.equal(revealOffset({ ...view, offset: 330, top: 242, bottom: 278 }), 330);
  assert.equal(revealOffset({ ...view, offset: 330, top: 0, bottom: 44 }), 330);
});

test('a row below the view scrolls just far enough to show its bottom edge', () => {
  assert.equal(revealOffset({ ...view, offset: 27, top: 544, bottom: 580 }), 179);
  assert.equal(revealOffset({ ...view, offset: 0, top: 435, bottom: 479 }), 51);
});

test('a row above the view scrolls just far enough to show its top edge', () => {
  assert.equal(revealOffset({ ...view, offset: 330, top: -33, bottom: 11 }), 297);
});

test('a bar over the top of the list counts as outside the view', () => {
  assert.equal(revealOffset({ ...view, viewTop: 56, offset: 330, top: 40, bottom: 84 }), 314);
});

test('a row taller than the view lines up with its top', () => {
  assert.equal(revealOffset({ ...view, offset: 100, top: 300, bottom: 900 }), 400);
});

test('the offset stays inside the content', () => {
  assert.equal(revealOffset({ ...view, offset: 10, top: -200, bottom: -150 }), 0);
  assert.equal(revealOffset({ ...view, max: 60, offset: 50, top: 600, bottom: 640 }), 60);
});
