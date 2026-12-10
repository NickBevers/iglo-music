import assert from 'node:assert/strict';
import test from 'node:test';
import { readStack, keepBelow, drawerSize, drawerSteps, libraryLayer, layerHistory } from './layers.mjs';

const album = { kind: 'library', type: 'albums', id: 'a1' };

test('only well formed stacks in layer order are read from history', () => {
  assert.deepEqual(readStack(null), []);
  assert.deepEqual(readStack({ stack: [album] }), []);
  assert.deepEqual(readStack({ iglo: 1, stack: [album, { kind: 'playing' }] }), [album, { kind: 'playing' }]);
  assert.deepEqual(readStack({ iglo: 1, stack: [{ kind: 'playing' }, album] }), [{ kind: 'playing' }]);
  assert.deepEqual(readStack({ iglo: 1, stack: [{ kind: 'bogus' }] }), []);
  assert.deepEqual(readStack({ iglo: 1, stack: [{ kind: 'library', type: 'albums', id: 4 }] }), []);
});

test('the drawer moves one history entry per height', () => {
  const playing = [album, { kind: 'playing' }];
  assert.equal(drawerSize(playing), 'closed');
  assert.deepEqual(drawerSteps(playing, 'partial'), { back: 0, push: [{ kind: 'partial' }] });
  assert.deepEqual(drawerSteps(playing, 'expanded'), { back: 0, push: [{ kind: 'partial' }, { kind: 'expanded' }] });
  const expanded = [...playing, { kind: 'partial' }, { kind: 'expanded' }];
  assert.equal(drawerSize(expanded), 'expanded');
  assert.deepEqual(drawerSteps(expanded, 'partial'), { back: 1, push: [] });
  assert.deepEqual(drawerSteps(expanded, 'closed'), { back: 2, push: [] });
  assert.deepEqual(drawerSteps([...expanded, { kind: 'menu', id: 1 }], 'closed'), { back: 3, push: [] });
  assert.deepEqual(drawerSteps(expanded, 'expanded'), { back: 0, push: [] });
});

test('going to the Library keeps its detail level', () => {
  const stack = [album, { kind: 'library', type: 'artists', id: 'r' }, { kind: 'playing' }, { kind: 'partial' }];
  assert.equal(keepBelow(stack, 'playing'), 2);
  assert.equal(libraryLayer(stack).type, 'artists');
  assert.equal(keepBelow([album], 'playing'), 1);
});

// A small stand-in for window and history with asynchronous traversal.
function fakeWindow(entries = [null], index = entries.length - 1) {
  const win = new EventTarget();
  const history = {
    entries, index,
    get state() { return this.entries[this.index]; },
    get length() { return this.entries.length; },
    pushState(state) { this.entries.splice(this.index + 1, Infinity, state); this.index++; },
    replaceState(state) { this.entries[this.index] = state; },
    go(delta) {
      setTimeout(() => {
        this.index = Math.max(0, Math.min(this.entries.length - 1, this.index + delta));
        win.dispatchEvent(Object.assign(new Event('popstate'), { state: this.state }));
      }, 1);
    },
  };
  win.history = history;
  return win;
}

test('layers push, pop in order and report every change', async () => {
  const win = fakeWindow();
  const seen = [];
  const layers = layerHistory((stack, scroll, how) => seen.push([stack.map(layer => layer.kind).join('>'), how]), win);
  await layers.push(album);
  await layers.push({ kind: 'playing' });
  await layers.push({ kind: 'partial' }, { kind: 'expanded' });
  assert.equal(win.history.length, 5);
  await layers.back(2);
  assert.equal(layers.stack.length, 2);
  await layers.unwindTo(1);
  assert.deepEqual(layers.stack, [album]);
  assert.deepEqual(seen.map(entry => entry[0]), ['library', 'library>playing', 'library>playing>partial>expanded', 'library>playing', 'library']);
  assert.equal(seen.at(-1)[1], 'pop');
});

test('a push asked during a traversal waits for it', async () => {
  const win = fakeWindow();
  const layers = layerHistory(() => {}, win);
  await layers.push({ kind: 'playing' });
  layers.unwindTo(0);
  await layers.push(album);
  assert.deepEqual(layers.stack, [album]);
  assert.equal(win.history.index, 1);
  assert.deepEqual(win.history.entries.length, 2);
});

test('a fresh page with old layers returns to the base entry', async () => {
  const base = { iglo: 1, stack: [] };
  const old = { iglo: 1, stack: [{ kind: 'playing' }] };
  const win = fakeWindow([base, old, { iglo: 1, stack: [{ kind: 'playing' }, { kind: 'partial' }] }]);
  const layers = layerHistory(() => {}, win);
  assert.deepEqual(layers.stack, []);
  await layers.settled();
  assert.equal(win.history.index, 0);
  await layers.push(album);
  assert.equal(win.history.entries.length, 2);
});

test('a foreign entry counts as the Library list', () => {
  const win = fakeWindow([{ other: true }]);
  layerHistory(() => {}, win);
  assert.deepEqual(win.history.state, { iglo: 1, stack: [] });
});
