import { el, button, clock } from '../../lib/dom.mjs';
import { post } from '../../lib/api.mjs';
import { icon } from '../../lib/icons.mjs';
import { onSheetDrag, snapSheet } from '../../lib/swipe.mjs';
import { trackCount, clearQueueText, upNext } from '../../lib/playback.mjs';
import { confirmAction } from '../dialog/dialog.mjs';
import { onTrackHold } from './track-hold.mjs';

const reducedMotion = () => matchMedia('(prefers-reduced-motion: reduce)').matches;

// The queue is a sheet over Now Playing with two heights. The app owns the
// history: request(size) asks for a size, and show(size) draws it.
export function queueDrawer({ root, scrim, stripHost, run, covers, request, menuLayer }) {
  let signature;
  let tracks = [];
  let expanded;
  let focusIndex;
  let menuId = null;
  let size = 'closed';
  let offset = null;
  let hideTimer;
  let opener = null;

  // Up next strip on Now Playing.
  const stripThumb = covers.artwork('', 'artwork-small');
  const stripLine = el('span', { class: 'strip-line' });
  const strip = button([
    el('span', { class: 'grab', 'aria-hidden': 'true' }),
    el('span', { class: 'strip-row' },
      stripThumb,
      el('span', { class: 'strip-copy' }, el('span', { class: 'strip-label' }, 'Up next'), stripLine),
      icon('up', 22, 'strip-chevron')),
  ], () => request('partial'), { class: 'up-next', 'aria-haspopup': 'dialog', 'aria-controls': 'queue', 'aria-expanded': 'false' });
  stripHost.append(strip);

  // The sheet.
  const count = el('p', { class: 'queue-count', id: 'queue-count' });
  const clear = button(icon('bin', 22), () => askClear(), { class: 'icon-button', 'aria-label': 'Clear queue' });
  const close = button('Close', () => request('closed'), { class: 'pill-button' });
  const handle = el('div', { class: 'sheet-handle', 'aria-hidden': 'true' }, el('span', { class: 'grab' }));
  const header = el('header', { class: 'sheet-header' },
    el('div', { class: 'sheet-heading' }, el('h2', { id: 'queue-title' }, 'Queue'), count),
    el('div', { class: 'sheet-tools' }, clear, close));
  const list = el('ol', { class: 'queue-list' });
  const emptyLine = el('p', { class: 'queue-empty', hidden: true }, 'Your queue is empty. Add music from the library.');
  const scroller = el('div', { class: 'queue-scroller' }, list, emptyLine);
  const options = el('div', { class: 'queue-actions', id: 'queue-track-actions', popover: 'manual', hidden: true, role: 'group' });
  const supportsPopover = typeof options.showPopover === 'function';
  root.setAttribute('tabindex', '-1');
  root.append(handle, header, scroller, options);

  const viewport = () => window.innerHeight || 640;
  const snaps = () => {
    const height = viewport();
    const full = Math.round(height * .92);
    root.style.setProperty('--sheet-h', `${full}px`);
    return { expanded: 0, partial: Math.max(0, full - Math.round(height * .55)), closed: full + 24 };
  };
  function place(value, animate) {
    offset = value;
    root.classList.toggle('is-dragging', !animate);
    root.style.setProperty('--sheet-y', `${value}px`);
    const closed = snaps().closed;
    scrim.style.setProperty('--scrim', String(Math.max(0, Math.min(1, 1 - value / closed))));
  }
  function reveal() {
    clearTimeout(hideTimer);
    if (!root.hidden) return;
    root.hidden = false; scrim.hidden = false;
    place(snaps().closed, false);
    root.getBoundingClientRect();
  }

  // Draw a size. Called by the app from the history stack only.
  function show(next) {
    const previous = size;
    size = next;
    strip.setAttribute('aria-expanded', String(next !== 'closed'));
    scroller.dataset.size = next;
    if (next === 'closed') {
      closeOptions(false);
      if (root.hidden) return;
      place(snaps().closed, true);
      const restore = root.contains(document.activeElement) || document.activeElement === document.body;
      hideTimer = setTimeout(() => { root.hidden = true; scrim.hidden = true; }, reducedMotion() ? 0 : 200);
      if (restore) (opener?.isConnected ? opener : strip).focus({ preventScroll: true });
      return;
    }
    reveal();
    const target = snaps()[next];
    scroller.style.setProperty('--hidden', `${target}px`);
    place(target, true);
    if (previous === 'closed') {
      if (!root.contains(document.activeElement)) opener = document.activeElement;
      requestAnimationFrame(() => root.focus({ preventScroll: true }));
    }
    if (next === 'partial') scroller.scrollTop = Math.min(scroller.scrollTop, scroller.scrollHeight);
  }

  function settle(target) {
    place(snaps()[target], true);
    if (target === 'closed') {
      hideTimer = setTimeout(() => { if (size === 'closed') { root.hidden = true; scrim.hidden = true; } }, reducedMotion() ? 0 : 200);
    }
    if (target === size) return;
    request(target);
  }

  // Dragging. Each source records where the sheet was when it started.
  let base = 0;
  let scrolled = 0;
  let last = 0;
  const move = dy => place(Math.max(0, Math.min(snaps().closed, base + dy - scrolled)), false);
  const end = (dy, velocity) => settle(snapSheet(offset, velocity, snaps()));
  const cancel = () => settle(size);

  onSheetDrag(strip, {
    begin: () => { base = snaps().closed; scrolled = 0; },
    move: dy => { if (dy > 0 && root.hidden) return; reveal(); move(dy); },
    end, cancel: () => settle('closed'),
  });
  for (const grip of [handle, header]) {
    onSheetDrag(grip, {
      begin: event => {
        // A mouse on a header button clicks it. A finger may still drag.
        if (event.target.closest('button') && event.pointerType !== 'touch') return false;
        base = offset ?? snaps()[size]; scrolled = 0;
      },
      move, end, cancel,
    });
  }
  onSheetDrag(scroller, {
    begin: event => {
      if (event.pointerType === 'mouse') return false;
      if (size === 'expanded' && scroller.scrollTop > 0) return false;
      base = offset ?? snaps()[size]; scrolled = 0; last = 0;
    },
    move: dy => {
      // At partial height a downward drag first scrolls the list back to
      // its top. Upward drags always lift the sheet.
      const delta = dy - last;
      last = dy;
      if (size === 'partial' && delta > 0 && scroller.scrollTop > 0) {
        const step = Math.min(delta, scroller.scrollTop);
        scroller.scrollTop -= step;
        scrolled += step;
      }
      if (size === 'expanded' && dy < 0) return false;
      move(dy);
    },
    end, cancel,
  });
  // In the expanded sheet the list scrolls natively. At its top, a downward
  // drag belongs to the sheet, which the touch-action below allows.
  const touchMode = () => {
    scroller.style.touchAction = size === 'expanded' ? (scroller.scrollTop <= 0 ? 'pan-down' : 'pan-y') : 'none';
  };
  scroller.addEventListener('scroll', touchMode, { passive: true });
  scroller.addEventListener('pointerdown', touchMode, true);
  new MutationObserver(touchMode).observe(scroller, { attributes: true, attributeFilter: ['data-size'] });

  scrim.addEventListener('click', () => request('closed'));
  window.addEventListener('resize', () => { if (!root.hidden && size !== 'closed') place(snaps()[size], false); });

  // The menu of a queue row.
  function closeOptions(fromUser = true) {
    // Back or Escape returns focus to the row the menu belongs to.
    if (expanded && options.contains(document.activeElement)) expanded.focus({ preventScroll: true });
    expanded?.setAttribute('aria-expanded', 'false');
    expanded = undefined;
    if (supportsPopover && options.matches(':popover-open')) options.hidePopover();
    options.classList.remove('is-open');
    options.hidden = true;
    const id = menuId;
    menuId = null;
    if (fromUser && id !== null) menuLayer.close(id);
  }
  options.addEventListener('keydown', event => {
    if (event.key === 'Escape') {
      event.stopPropagation();
      const anchor = expanded;
      closeOptions();
      anchor?.focus({ preventScroll: true });
      return;
    }
    if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return;
    event.preventDefault();
    const items = [...options.querySelectorAll('button:not(:disabled)')];
    const at = items.indexOf(document.activeElement);
    items[(at + (event.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length]?.focus();
  });
  document.addEventListener('pointerdown', event => {
    if (expanded && !expanded.contains(event.target) && !options.contains(event.target)) closeOptions();
  });

  function change(action, data, nextFocus) {
    closeOptions();
    focusIndex = nextFocus;
    run(async () => {
      try { await post(action, data); }
      catch (error) { focusIndex = undefined; throw error; }
    });
  }

  function showOptions(toggle, label, ...actions) {
    if (expanded === toggle) return;
    closeOptions();
    expanded = toggle;
    expanded.setAttribute('aria-expanded', 'true');
    options.setAttribute('aria-label', label);
    options.replaceChildren(...actions);
    options.hidden = false;
    if (supportsPopover) options.showPopover();
    options.classList.add('is-open');
    menuId = menuLayer.open(() => closeOptions(false));
    const rect = toggle.getBoundingClientRect();
    const width = options.offsetWidth;
    const height = options.offsetHeight;
    options.style.left = `${Math.max(8, Math.min(rect.right - width - 8, window.innerWidth - width - 8))}px`;
    const top = rect.bottom + height + 12 <= window.innerHeight ? rect.bottom - 6 : Math.max(8, rect.top - height + 6);
    options.style.top = `${top}px`;
    options.querySelector('button:not(:disabled)')?.focus({ preventScroll: true });
  }

  const menuItem = (name, text, action, attrs = {}) => button([icon(name, 20), el('span', {}, text)], action, { class: 'menu-item', ...attrs });

  async function askClear() {
    const total = tracks.length;
    if (!total) return;
    if (await confirmAction('Clear the queue?', clearQueueText(total), 'Clear queue')) run(() => post('queue/clear'));
  }

  function updateStrip(state) {
    const next = upNext(state);
    covers.show(stripThumb, next?.albumId || '');
    stripLine.textContent = next ? `${next.title} · ${next.artist}` : (tracks.length ? 'Nothing after this track' : 'The queue is empty');
  }

  function update(state) {
    tracks = state.queue || [];
    updateStrip(state);
    const playingNow = state.state === 'playing';
    root.classList.toggle('is-playing', playingNow);
    const key = JSON.stringify([tracks.map(track => track.id), state.index]);
    if (signature === key) return;
    signature = key;
    const focused = root.contains(document.activeElement) ? document.activeElement : null;
    const index = focusIndex ?? focused?.dataset.index;
    const restoreFocus = (focused && focused !== root) || focusIndex !== undefined;
    focusIndex = undefined;
    closeOptions();
    clear.disabled = tracks.length === 0;
    count.textContent = tracks.length ? `${trackCount(tracks.length)} · Hold a track for options` : 'No tracks';
    emptyLine.hidden = tracks.length > 0;
    list.replaceChildren(...tracks.map((track, i) => {
      const current = i === state.index;
      const mark = current
        ? el('span', { class: 'queue-mark is-current', 'aria-hidden': 'true' }, icon('equalizer', 20, 'equalizer'))
        : el('span', { class: 'queue-mark', 'aria-hidden': 'true' }, String(i + 1));
      const row = button([
        mark,
        covers.artwork(track.albumId || '', 'artwork-small'),
        el('span', { class: 'queue-copy' }, el('span', { class: 'queue-title' }, track.title), el('span', { class: 'queue-artist' }, track.artist)),
        el('span', { class: 'queue-time', 'aria-hidden': 'true' }, clock(track.duration)),
      ], () => run(() => post('jump', { index: i })), {
        class: 'queue-track', 'aria-label': `Play ${track.title} by ${track.artist}`, 'aria-current': current ? 'true' : null,
        'aria-haspopup': 'true', 'aria-controls': options.id, 'aria-expanded': 'false',
        'aria-keyshortcuts': 'Shift+F10 ContextMenu', 'data-index': i,
      });
      onTrackHold(row, () => showOptions(row, `Options for ${track.title}`,
        menuItem('arrowUp', 'Move up', () => change('queue/move', { from: i, to: i - 1 }, i - 1),
          { disabled: i === 0, 'aria-label': `Move ${track.title} up` }),
        menuItem('arrowDown', 'Move down', () => change('queue/move', { from: i, to: i + 1 }, i + 1),
          { disabled: i === tracks.length - 1, 'aria-label': `Move ${track.title} down` }),
        menuItem('bin', 'Remove', () => change('queue/remove', { index: i }, i),
          { class: 'menu-item danger', 'aria-label': `Remove ${track.title}` })));
      return el('li', { class: current ? 'queue-row is-current' : 'queue-row' }, row);
    }));
    if (restoreFocus && index != null) {
      const row = list.children[Math.min(Number(index), tracks.length - 1)];
      (row?.querySelector('.queue-track') || close).focus({ preventScroll: true });
    }
  }

  return { update, show, closeOptions: () => closeOptions(false), strip };
}
