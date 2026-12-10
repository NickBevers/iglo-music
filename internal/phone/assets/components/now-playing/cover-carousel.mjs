import { authHeaders } from '../../lib/api.mjs';
import { el } from '../../lib/dom.mjs';
import { icon } from '../../lib/icons.mjs';

export function trackIndex(index, offset, length, repeat) {
  const target = index + offset;
  if (index < 0 || !length) return -1;
  if (target >= 0 && target < length) return target;
  return repeat === 'all' && length > 1 ? (target + length) % length : -1;
}

export function coverCarousel() {
  const cache = new Map();
  const slides = [-1, 0, 1].map(offset => {
    const image = el('img', { alt: '', hidden: true, draggable: 'false' });
    image.addEventListener('error', () => { image.hidden = true; });
    return {
      image,
      album: '',
      element: el('div', { class: offset === 0 ? 'cover-slide is-current' : 'cover-slide',
        'aria-hidden': 'true', 'data-offset': offset },
      el('span', { class: 'cover-placeholder' }, icon('mark', 96)), image),
    };
  });
  const strip = el('div', { class: 'cover-strip' }, slides.map(slide => slide.element));
  const element = el('div', { class: 'cover' }, strip);
  // A sliver of the next cover at the edge, as decoration only.
  const peekImage = el('img', { alt: '', draggable: 'false' });
  const peek = el('div', { class: 'cover-peek', 'aria-hidden': 'true', hidden: true }, peekImage);
  let lineup = [];
  let activeIndex = -1;
  let transition;
  let timer;

  function showImage(slide, url) {
    if (slide === slides[2]) {
      if (url) peekImage.src = url; else peekImage.removeAttribute('src');
      peek.hidden = !url;
    }
    if (url) {
      slide.image.src = url;
      slide.image.hidden = false;
    } else {
      slide.image.removeAttribute('src');
      slide.image.hidden = true;
    }
  }

  function preload(album) {
    if (!album || cache.has(album)) return;
    const controller = new AbortController();
    const entry = { controller, url: '' };
    cache.set(album, entry);
    fetch(`/library/api/albums/${encodeURIComponent(album)}/cover`, {
      headers: authHeaders(), signal: controller.signal, credentials: 'omit', redirect: 'error',
    }).then(response => response.ok ? response.blob() : null).then(blob => {
      if (!blob || cache.get(album) !== entry) return;
      entry.url = URL.createObjectURL(blob);
      for (const slide of slides) if (slide.album === album) showImage(slide, entry.url);
    }).catch(() => {});
  }

  function render() {
    const keep = new Set(lineup);
    for (const [album, entry] of cache) {
      if (keep.has(album)) continue;
      entry.controller.abort();
      if (entry.url) URL.revokeObjectURL(entry.url);
      cache.delete(album);
    }
    for (const [index, slide] of slides.entries()) {
      const album = lineup[index] || '';
      slide.element.hidden = index !== 1 && lineup[index] == null;
      if (slide.album !== album) {
        slide.album = album;
        showImage(slide, cache.get(album)?.url);
      }
      preload(album);
    }
  }

  function center() {
    strip.classList.add('is-direct');
    strip.style.setProperty('--cover-x', '0px');
  }

  function settle() {
    if (!transition?.finished || activeIndex !== transition.index) return;
    transition = null;
    center();
    render();
  }

  function update(tracks, index, repeat) {
    activeIndex = index;
    lineup = [-1, 0, 1].map(offset => {
      const position = trackIndex(index, offset, tracks.length, repeat);
      return position < 0 ? null : tracks[position]?.albumId || '';
    });
    if (transition) settle();
    else render();
  }

  function drag(distance) {
    if (transition) return;
    strip.classList.toggle('is-direct', distance !== null);
    if (distance === null) {
      strip.style.setProperty('--cover-x', '0px');
      return;
    }
    const available = lineup[distance < 0 ? 2 : 0] !== null;
    const width = element.clientWidth;
    const offset = Math.max(-width, Math.min(width, distance * (available ? 1 : .22)));
    strip.style.setProperty('--cover-x', `${offset}px`);
  }

  function advance(direction, index) {
    if (transition) return false;
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) return true;
    transition = { index, finished: false };
    strip.classList.remove('is-direct');
    strip.style.setProperty('--cover-x', `${direction * (element.clientWidth + 10)}px`);
    timer = setTimeout(() => {
      transition.finished = true;
      settle();
    }, 215);
    return true;
  }

  function cancel() {
    clearTimeout(timer);
    transition = null;
    strip.classList.remove('is-direct');
    strip.style.setProperty('--cover-x', '0px');
    render();
  }

  function reset() {
    clearTimeout(timer);
    transition = null;
    lineup = [];
    activeIndex = -1;
    center();
    render();
  }

  return { element, peek, update, drag, advance, cancel, reset };
}
