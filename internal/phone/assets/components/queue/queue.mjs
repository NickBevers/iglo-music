import { el, button } from '../../lib/dom.mjs';
import { post } from '../../lib/api.mjs';

export function queue(root, run) {
  let signature;
  const count = el('p', { class: 'muted' });
  const clear = button('Clear queue', () => run(() => post('queue/clear')), { class: 'danger' });
  const list = el('ol', { class: 'track-list' });
  root.append(el('div', { class: 'section-heading' }, el('h1', {}, 'Queue'), clear), count, list);
  return state => {
    const key = JSON.stringify([state.queue, state.index]);
    if (signature === key) return;
    signature = key;
    const focus = document.activeElement;
    const action = root.contains(focus) ? focus?.dataset.action : null;
    const index = root.contains(focus) ? focus?.dataset.index : null;
    const tracks = state.queue || [];
    clear.disabled = tracks.length === 0;
    count.textContent = tracks.length ? `${tracks.length} ${tracks.length === 1 ? 'track' : 'tracks'}` : 'Your queue is empty. Add music from the library.';
    list.replaceChildren(...tracks.map((track, i) => {
      const make = (name, actionName, body, disabled = false) => button(name, () => run(() => post(actionName, body)), { disabled, 'aria-label': `${name} ${track.title}`, 'data-action': name, 'data-index': i });
      return el('li', { class: `track-row${i === state.index ? ' current-track' : ''}` }, el('div', {}, el('p', { class: 'track-title' }, `${i + 1}. ${track.title}`, i === state.index ? el('span', { class: 'current-label' }, 'Current') : null), el('p', { class: 'track-meta' }, track.artist)), el('div', { class: 'actions' }, make('Play', 'jump', { index: i }), make('Up', 'queue/move', { from: i, to: i - 1 }, i === 0), make('Down', 'queue/move', { from: i, to: i + 1 }, i === tracks.length - 1), make('Remove', 'queue/remove', { index: i })));
    }));
    if (action) {
      const target = [...list.querySelectorAll('button')].find(node => node.dataset.action === action && node.dataset.index === String(Math.min(Number(index), tracks.length - 1)));
      (target || clear).focus();
    }
  };
}
