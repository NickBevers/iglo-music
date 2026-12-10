import assert from 'node:assert/strict';
import test from 'node:test';
import { onSwipe } from './swipe.mjs';

function gestureTarget(axis) {
  const target = new EventTarget();
  const swipes = [];
  onSwipe(target, axis, direction => swipes.push(direction));
  const fire = (type, options = {}) => target.dispatchEvent(Object.assign(
    new Event(type, { cancelable: true }),
    { pointerType: 'touch', isPrimary: true, pointerId: 1, clientX: 100, clientY: 100, ...options },
  ));
  return { fire, swipes };
}

test('horizontal touch swipes recognize direction without treating scrolling as a skip', () => {
  const { fire, swipes } = gestureTarget('x');
  for (const [clientX, clientY] of [[30, 104], [175, 104], [70, 104], [110, 30], [30, 50]]) {
    fire('pointerdown');
    fire('pointerup', { clientX, clientY });
  }
  assert.deepEqual(swipes, [-1, 1]);
});

test('vertical swipes suppress the tap but leave keyboard clicks and new taps available', () => {
  const { fire, swipes } = gestureTarget('y');
  fire('pointerdown');
  fire('pointerup', { clientY: 20 });
  assert.deepEqual(swipes, [-1]);
  assert.equal(fire('click', { detail: 0 }), true);
  assert.equal(fire('click', { detail: 1 }), false);
  fire('pointerdown');
  fire('pointerup', { clientY: 98 });
  assert.equal(fire('click', { detail: 1 }), true);
});

test('mouse drags, cancelled touches and multi-touch do not trigger swipe actions', () => {
  const { fire, swipes } = gestureTarget('x');
  fire('pointerdown', { pointerType: 'mouse' });
  fire('pointerup', { pointerType: 'mouse', clientX: 20 });
  fire('pointerdown');
  fire('pointercancel');
  fire('pointerup', { clientX: 20 });
  fire('pointerdown');
  fire('pointerdown', { isPrimary: false, pointerId: 2 });
  fire('pointerup', { clientX: 20 });
  assert.deepEqual(swipes, []);
});

test('a swipe can leave its starting zone and keeps its original target', () => {
  const root = new EventTarget();
  const coverMargin = {};
  const slider = {};
  const swipes = [];
  onSwipe(root, 'x', (direction, target) => swipes.push([direction, target]), target => target !== slider);
  const pointer = (type, target, clientX) => {
    const event = Object.assign(new Event(type), { pointerId: 1, pointerType: 'touch', isPrimary: true, clientX, clientY: 0 });
    Object.defineProperty(event, 'target', { value: target });
    root.dispatchEvent(event);
  };
  pointer('pointerdown', slider, 150);
  pointer('pointerup', coverMargin, 25);
  pointer('pointerdown', coverMargin, 150);
  pointer('pointerup', slider, 25);
  assert.deepEqual(swipes, [[-1, coverMargin]]);
});

test('a released sheet rests at the nearest place or follows a fling', async () => {
  const { snapSheet } = await import('./swipe.mjs');
  const snaps = { expanded: 0, partial: 300, closed: 700 };
  assert.equal(snapSheet(100, 0, snaps), 'expanded');
  assert.equal(snapSheet(260, 0, snaps), 'partial');
  assert.equal(snapSheet(600, 0, snaps), 'closed');
  assert.equal(snapSheet(280, -.8, snaps), 'expanded');
  assert.equal(snapSheet(60, .8, snaps), 'partial');
  assert.equal(snapSheet(320, .8, snaps), 'closed');
  assert.equal(snapSheet(40, 2.5, snaps), 'closed');
  assert.equal(snapSheet(650, -2.5, snaps), 'expanded');
  assert.equal(snapSheet(0, -1, snaps), 'expanded');
});
