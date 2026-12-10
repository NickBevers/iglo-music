import { el, button, field, clock } from '../../lib/dom.mjs';
import { post, authHeaders } from '../../lib/api.mjs';

export function nowPlaying(root, run) {
  let state = null;
  let coverAlbum;
  let coverURL;
  let coverRequest;
  let generation = 0;
  let received = performance.now();
  const image = el('img', { alt: '', hidden: true, width: 360, height: 360 });
  const fallback = el('span', { class: 'cover-placeholder', 'aria-hidden': 'true' }, '♪');
  image.addEventListener('error', () => {
    image.hidden = true;
    fallback.hidden = false;
    if (coverURL) URL.revokeObjectURL(coverURL);
    coverURL = null;
  });
  const title = el('h1', {}, 'Ready when you are');
  const artist = el('p', { class: 'muted' }, 'Choose something from your library.');
  const badge = el('p', { class: 'play-status' }, 'Stopped');
  const toggle = button('Play', () => run(() => post('toggle')), { class: 'primary play-button' });
  const previous = button('Previous', () => run(() => post('previous')));
  const next = button('Next', () => run(() => post('next')));
  const stop = button('Stop', () => run(() => post('stop')));
  const seek = el('input', { type: 'range', min: 0, max: 0, step: 1, value: 0, 'aria-label': 'Seek position', onchange: () => run(() => post('seek', { position: Number(seek.value) })) });
  const elapsed = el('span', {}, '0:00');
  const duration = el('span', {}, '0:00');
  const shuffle = button('Shuffle', () => run(() => post('shuffle', { on: !state?.shuffle })), { 'aria-pressed': 'false' });
  const repeat = el('select', { 'aria-label': 'Repeat', onchange: () => run(() => post('repeat', { mode: repeat.value })) }, ['off', 'one', 'all'].map(mode => el('option', { value: mode }, `Repeat ${mode}`)));
  const volume = el('input', { type: 'range', min: 0, max: 100, value: 100, 'aria-label': 'Volume', onchange: () => run(() => post('volume', { volume: Number(volume.value) })) });
  const volumeValue = el('output', {}, '100%');
  volume.addEventListener('input', () => { volumeValue.textContent = `${volume.value}%`; });
  seek.addEventListener('input', () => { elapsed.textContent = clock(seek.value); });
  root.append(el('div', { class: 'player-card' }, el('div', { class: 'cover' }, fallback, image), el('div', { class: 'player-details' }, badge, title, artist, el('div', { class: 'seek' }, seek, el('div', { class: 'time' }, elapsed, duration)), el('div', { class: 'transport' }, previous, toggle, next), el('div', { class: 'actions playback-options' }, shuffle, repeat, stop), field('Volume', el('div', { class: 'volume-control' }, volume, volumeValue)))));
  async function cover(album) {
    coverRequest?.abort();
    const ticket = ++generation;
    if (coverURL) URL.revokeObjectURL(coverURL);
    coverURL = null; image.removeAttribute('src'); image.hidden = true; fallback.hidden = false;
    if (!album) return;
    coverRequest = new AbortController();
    try {
      const response = await fetch(`/library/api/albums/${encodeURIComponent(album)}/cover`, { headers: authHeaders(), signal: coverRequest.signal, credentials: 'omit', redirect: 'error' });
      if (!response.ok) return;
      const blob = await response.blob();
      if (ticket !== generation) return;
      coverURL = URL.createObjectURL(blob); image.src = coverURL; image.hidden = false; fallback.hidden = true;
    } catch { /* A missing cover leaves the music note visible. */ }
  }
  function update(value) {
    state = value; received = performance.now();
    const track = state.track;
    title.textContent = track?.title || 'Ready when you are';
    artist.textContent = track ? `${track.artist} · ${track.album}` : 'Choose something from your library.';
    badge.textContent = ({ playing: 'Playing now', paused: 'Paused', loading: 'Loading', stopped: 'Stopped' })[state.state] || state.state;
    toggle.textContent = state.state === 'playing' || state.state === 'loading' ? 'Pause' : 'Play';
    [toggle, previous, next, stop, seek].forEach(node => { node.disabled = !track; });
    seek.max = track?.duration || 0;
    if (document.activeElement !== seek) seek.value = state.position || 0;
    elapsed.textContent = clock(state.position); duration.textContent = clock(track?.duration);
    shuffle.setAttribute('aria-pressed', String(state.shuffle));
    if (document.activeElement !== repeat) repeat.value = state.repeat;
    if (document.activeElement !== volume) { volume.value = state.volume; volumeValue.textContent = `${state.volume}%`; }
    if (coverAlbum !== track?.albumId) { coverAlbum = track?.albumId; cover(coverAlbum); }
  }
  const timer = setInterval(() => {
    if (!state?.track || document.activeElement === seek) return;
    const position = Math.min(state.track.duration, state.position + (state.state === 'playing' ? (performance.now() - received) / 1000 : 0));
    seek.value = position; elapsed.textContent = clock(position);
  }, 1000);
  return { update, resetCover: () => { coverAlbum = undefined; cover(null); }, destroy: () => { clearInterval(timer); cover(null); } };
}
