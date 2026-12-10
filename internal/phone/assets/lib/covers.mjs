import { authHeaders } from './api.mjs';
import { el } from './dom.mjs';
import { icon } from './icons.mjs';

// A bounded cache of object URLs. The oldest entry that no image on the page
// still shows is dropped first, and its URL is revoked.
export function urlCache(limit, revoke, inUse = () => false) {
  const entries = new Map();
  // The newest entry is never dropped: its image has not been shown yet.
  function trim(newest) {
    for (const [key, value] of entries) {
      if (entries.size <= limit) return;
      if (key === newest || inUse(key)) continue;
      entries.delete(key);
      if (value) revoke(value);
    }
  }
  return {
    has: key => entries.has(key),
    get(key) {
      if (!entries.has(key)) return undefined;
      const value = entries.get(key);
      entries.delete(key);
      entries.set(key, value);
      return value;
    },
    set(key, value) {
      const old = entries.get(key);
      if (old && old !== value) revoke(old);
      entries.delete(key);
      entries.set(key, value);
      trim(key);
    },
    trim: () => trim(),
    clear() {
      for (const value of entries.values()) if (value) revoke(value);
      entries.clear();
    },
    get size() { return entries.size; },
  };
}

// Album covers for the library grid, the mini player and the queue. Covers
// load with the player token, only once their image comes near the screen.
export function coverLoader({ size = 320, limit = 80, parallel = 4 } = {}) {
  const users = new Map();
  const cache = urlCache(limit, url => URL.revokeObjectURL(url), key => [...(users.get(key) || [])].some(node => node.isConnected));
  const pending = new Map();
  const waiting = [];
  let active = 0;
  let controller = new AbortController();
  const observer = typeof IntersectionObserver === 'function'
    ? new IntersectionObserver(entries => {
      for (const entry of entries) {
        if (!entry.isIntersecting) continue;
        observer.unobserve(entry.target);
        fill(entry.target);
      }
    }, { rootMargin: '240px 0px' })
    : null;

  function pump() {
    while (active < parallel && waiting.length) {
      const job = waiting.shift();
      active++;
      job().finally(() => { active--; pump(); });
    }
  }

  function load(album) {
    if (cache.has(album)) return Promise.resolve(cache.get(album));
    if (pending.has(album)) return pending.get(album);
    const signal = controller.signal;
    const promise = new Promise(resolve => {
      waiting.push(() => fetch(`/library/api/albums/${encodeURIComponent(album)}/cover?size=${size}`, {
        headers: authHeaders(), signal, credentials: 'omit', redirect: 'error',
      }).then(response => response.ok ? response.blob() : null).then(blob => {
        if (signal.aborted) return resolve(null);
        // A missing cover is remembered as null so it is not asked again.
        const url = blob ? URL.createObjectURL(blob) : null;
        cache.set(album, url);
        resolve(url);
      }).catch(() => resolve(null)).finally(() => { if (pending.get(album) === promise) pending.delete(album); }));
      pump();
    });
    pending.set(album, promise);
    return promise;
  }

  function fill(frame) {
    const album = frame.dataset.album;
    if (!album) return;
    load(album).then(url => {
      if (!url || frame.dataset.album !== album) return;
      const image = frame.querySelector('img');
      image.src = url;
      if (!users.has(album)) users.set(album, new Set());
      users.get(album).add(image);
    });
  }

  // Point an artwork frame at an album. An empty album shows the mark.
  function show(frame, album) {
    const image = frame.querySelector('img');
    if (frame.dataset.album === (album || '')) return;
    frame.dataset.album = album || '';
    frame.classList.remove('has-art');
    image.removeAttribute('src');
    if (!album) return;
    const cached = cache.has(album) ? cache.get(album) : undefined;
    if (cached === null) return;
    if (cached || !observer) fill(frame);
    else observer.observe(frame);
  }

  function artwork(album, className = '') {
    const image = el('img', { alt: '', draggable: 'false', decoding: 'async' });
    const frame = el('span', { class: `artwork ${className}`.trim(), 'aria-hidden': 'true' }, icon('mark', 24, 'artwork-mark'), image);
    image.addEventListener('load', () => frame.classList.add('has-art'));
    image.addEventListener('error', () => frame.classList.remove('has-art'));
    show(frame, album);
    return frame;
  }

  return {
    artwork,
    show,
    reset() {
      controller.abort();
      controller = new AbortController();
      waiting.length = 0;
      pending.clear();
      users.clear();
      cache.clear();
    },
  };
}
