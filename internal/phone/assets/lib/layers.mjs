// Every screen layer above the Library list is one history entry, so the
// Android Back button (WebView goBack) and the browser Back button peel one
// layer at a time. The page changes what it shows only from this stack.
//
// Layers, from the bottom: library details, then Now Playing, then the queue
// drawer at partial and then expanded height, then a menu or a dialog.

const ranks = { library: 1, playing: 2, partial: 3, expanded: 4, menu: 5, dialog: 5 };
const rankOf = layer => ranks[layer?.kind] || 0;

export function validLayer(layer) {
  if (!layer || typeof layer !== 'object' || !ranks[layer.kind]) return false;
  if (layer.kind === 'library') return typeof layer.type === 'string' && typeof layer.id === 'string';
  return true;
}

// Read the stack from a history state. Anything malformed counts as none.
export function readStack(state) {
  if (!state?.iglo || !Array.isArray(state.stack)) return [];
  const stack = [];
  for (const layer of state.stack) {
    if (!validLayer(layer) || rankOf(layer) < rankOf(stack.at(-1))) break;
    stack.push(layer);
  }
  return stack;
}

// How many layers stay when everything from the first layer of this kind's
// rank or above is removed.
export function keepBelow(stack, kind) {
  const rank = ranks[kind];
  const index = stack.findIndex(layer => rankOf(layer) >= rank);
  return index < 0 ? stack.length : index;
}

export const hasLayer = (stack, kind) => stack.some(layer => layer.kind === kind);

export function drawerSize(stack) {
  if (hasLayer(stack, 'expanded')) return 'expanded';
  return hasLayer(stack, 'partial') ? 'partial' : 'closed';
}

export const libraryLayer = stack => stack.filter(layer => layer.kind === 'library').at(-1) || null;

// The layers a stack must add or remove to reach a drawer size. Collapsing
// returns a negative count of entries to go back.
export function drawerSteps(stack, size) {
  const current = drawerSize(stack);
  const order = ['closed', 'partial', 'expanded'];
  const from = order.indexOf(current);
  const to = order.indexOf(size);
  if (to < from) return { back: stack.length - keepBelow(stack, order[to + 1]), push: [] };
  return { back: 0, push: order.slice(from + 1, to + 1).map(kind => ({ kind })) };
}

export function layerHistory(onChange, win = globalThis) {
  const history = win.history;
  let stack = [];
  // The stack length expected once traversals already asked for arrive.
  let expected = 0;
  let waiters = [];
  let timer;
  const entry = (layers, extra = {}) => ({ iglo: 1, stack: layers, ...extra });

  if ('scrollRestoration' in history) history.scrollRestoration = 'manual';
  const stale = readStack(history.state).length;
  if (stale) {
    // A reload kept old layers. Return to the base entry so Back does not
    // reopen screens this page never showed.
    expected = 0;
    stack = [];
    waiters.push(() => {});
    wait();
    history.go(-stale);
  } else {
    history.replaceState(entry([]), '');
  }

  function settle() {
    clearTimeout(timer);
    expected = stack.length;
    const ready = waiters;
    waiters = [];
    for (const resolve of ready) resolve();
  }

  function wait() {
    clearTimeout(timer);
    // A traversal that never reports back must not block the page.
    timer = setTimeout(settle, 700);
  }

  win.addEventListener('popstate', event => {
    const known = event.state?.iglo;
    stack = readStack(event.state);
    if (!known) history.replaceState(entry([]), '');
    if (stack.length <= expected || !waiters.length) settle();
    onChange(stack, event.state?.scroll || 0, 'pop');
  });

  const settled = () => waiters.length ? new Promise(resolve => waiters.push(resolve)) : Promise.resolve();

  function go(count) {
    if (count <= 0) return settled();
    const promise = new Promise(resolve => waiters.push(resolve));
    expected = Math.max(0, expected - count);
    wait();
    history.go(-count);
    return promise;
  }

  return {
    get stack() { return stack; },
    async push(...layers) {
      await settled();
      stack = [...stack, ...layers];
      for (let i = layers.length - 1; i >= 0; i--) {
        history.pushState(entry(stack.slice(0, stack.length - i)), '');
      }
      expected = stack.length;
      onChange(stack, 0, 'push');
    },
    async replaceTop(layer) {
      await settled();
      if (!stack.length) return;
      stack = [...stack.slice(0, -1), layer];
      history.replaceState(entry(stack, { scroll: history.state?.scroll || 0 }), '');
      onChange(stack, 0, 'replace');
    },
    back(count = 1) {
      return go(Math.min(count, expected));
    },
    unwindTo(length) {
      return go(expected - Math.max(0, length));
    },
    saveScroll(y) {
      history.replaceState({ ...(history.state || entry(stack)), scroll: Math.round(y) }, '');
    },
    settled,
  };
}
