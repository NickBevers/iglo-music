import { el, button, clock } from '../../lib/dom.mjs';
import { post } from '../../lib/api.mjs';
import { icon, setIcon } from '../../lib/icons.mjs';
import { onSwipe } from '../../lib/swipe.mjs';
import { livePosition, nextRepeat, repeatLabel, progress } from '../../lib/playback.mjs';
import { coverCarousel, trackIndex } from './cover-carousel.mjs';

const iconButton = (name, label, action, attrs = {}, size = 24) =>
  button(icon(name, size), action, { 'aria-label': label, ...attrs });

// Now Playing fills the screen above the Library. Its parent decides when it
// shows; this component draws the track and the controls.
export function nowPlaying(root, { run, browse, back, openArtist, openAlbum }) {
  let state = null;
  let received = performance.now();
  const covers = coverCarousel();

  const bar = el('header', { class: 'overlay-bar' },
    iconButton('down', 'Back to library', back, { class: 'icon-button' }),
    el('span', { class: 'brand' }, icon('mark', 22), 'Iglo Music'));

  const title = el('h2', { class: 'track-title-large', id: 'playing-title', tabindex: '-1' });
  const artistLink = el('a', { href: '#artist', class: 'track-link artist-link' });
  const albumLink = el('a', { href: '#album', class: 'track-link album-link' });
  const artistText = el('span', { class: 'track-link-text' });
  const albumText = el('span', { class: 'track-link-text' });
  const separator = el('span', { 'aria-hidden': 'true' }, ' · ');
  const links = el('p', { class: 'track-links' });
  artistLink.addEventListener('click', event => { event.preventDefault(); if (state?.track?.artistId) openArtist(state.track.artistId); });
  albumLink.addEventListener('click', event => { event.preventDefault(); if (state?.track?.albumId) openAlbum(state.track.albumId); });

  const seek = el('input', { type: 'range', class: 'seek-range', min: 0, max: 0, step: 1, value: 0, 'aria-label': 'Seek position',
    onchange: () => run(() => post('seek', { position: Number(seek.value) })) });
  const elapsed = el('span', {}, '0:00');
  const duration = el('span', {}, '0:00');
  seek.addEventListener('input', () => { elapsed.textContent = clock(seek.value); paintRange(seek); });

  const shuffle = iconButton('shuffle', 'Shuffle', () => run(() => post('shuffle', { on: !state?.shuffle })), { class: 'mode-button', 'aria-pressed': 'false' });
  const previous = iconButton('previous', 'Previous', () => run(() => post('previous')), { class: 'skip-button' }, 28);
  const toggleIcon = icon('play', 32);
  const toggle = button(toggleIcon, () => run(() => post('toggle')), { 'aria-label': 'Play', class: 'play-button' });
  const next = iconButton('next', 'Next', () => run(() => post('next')), { class: 'skip-button' }, 28);
  const repeatIcon = icon('repeat', 24);
  const repeat = button(repeatIcon, () => run(() => post('repeat', { mode: nextRepeat(state?.repeat) })), { class: 'mode-button', 'aria-label': 'Repeat off' });

  const volume = el('input', { type: 'range', class: 'volume-range', min: 0, max: 100, value: 100, 'aria-label': 'Volume',
    onchange: () => run(() => post('volume', { volume: Number(volume.value) })) });
  volume.addEventListener('input', () => paintRange(volume));

  const zone = el('div', { class: 'cover-gesture-zone' }, covers.element);
  const stage = el('div', { class: 'cover-stage' }, zone, covers.peek);
  const player = el('div', { class: 'player-card', hidden: true },
    stage,
    el('div', { class: 'player-details' },
      title, links,
      el('div', { class: 'seek' }, seek, el('div', { class: 'time' }, elapsed, duration)),
      el('div', { class: 'transport' }, shuffle, previous, toggle, next, repeat),
      el('div', { class: 'volume' }, icon('volume', 22), volume)));
  const empty = el('div', { class: 'player-empty', hidden: true },
    el('span', { class: 'empty-mark', 'aria-hidden': 'true' }, icon('mark', 56)),
    el('h2', {}, 'Nothing playing'),
    el('p', { class: 'muted' }, 'Pick an album or a playlist to start.'),
    button('Browse library', browse, { class: 'primary' }));
  const body = el('div', { class: 'playing-body' }, player, empty);
  root.append(bar, body);

  onSwipe(zone, 'x', direction => swipeTrack(direction), () => true, distance => covers.drag(distance));

  function paintRange(input) {
    const max = Number(input.max) || 0;
    input.style.setProperty('--fill', `${max ? (Number(input.value) - Number(input.min)) / (max - Number(input.min)) * 100 : 0}%`);
  }

  function setLink(link, text, label, id, value) {
    text.textContent = value || '';
    if (!link.contains(text)) link.append(text);
    if (id) {
      link.setAttribute('href', `#${label}`);
      link.setAttribute('aria-label', `${value}, open ${label}`);
      return link;
    }
    return text;
  }

  function update(value) {
    state = value; received = performance.now();
    const track = state.track;
    player.hidden = !track;
    empty.hidden = Boolean(track);
    title.textContent = track?.title || '';
    const parts = [];
    if (track?.artist) parts.push(setLink(artistLink, artistText, 'artist', track.artistId, track.artist));
    if (track?.album) parts.push(setLink(albumLink, albumText, 'album', track.albumId, track.album));
    links.replaceChildren(...parts.flatMap((part, i) => i ? [separator, part] : [part]));
    const active = state.state === 'playing' || state.state === 'loading';
    toggle.setAttribute('aria-label', active ? 'Pause' : 'Play');
    setIcon(toggleIcon, active ? 'pause' : 'play');
    [toggle, previous, next, seek].forEach(node => { node.disabled = !track; });
    seek.max = Math.floor(track?.duration || 0);
    if (document.activeElement !== seek) seek.value = state.position || 0;
    paintRange(seek);
    elapsed.textContent = clock(seek.value); duration.textContent = clock(track?.duration);
    shuffle.setAttribute('aria-pressed', String(Boolean(state.shuffle)));
    repeat.setAttribute('aria-label', repeatLabel(state.repeat));
    repeat.classList.toggle('is-on', state.repeat === 'all' || state.repeat === 'one');
    setIcon(repeatIcon, state.repeat === 'one' ? 'repeatOne' : 'repeat');
    if (document.activeElement !== volume) { volume.value = state.volume; paintRange(volume); }
    covers.update(state.queue || [], state.index, state.repeat);
  }

  const timer = setInterval(() => {
    if (!state?.track || document.activeElement === seek || root.hidden) return;
    const position = livePosition(state, performance.now() - received);
    seek.value = position; elapsed.textContent = clock(position); paintRange(seek);
  }, 1000);

  function swipeTrack(direction) {
    const index = trackIndex(state?.index ?? -1, -direction, state?.queue?.length || 0, state?.repeat);
    if (index < 0 || index === state.index) return;
    if (!covers.advance(direction, index)) return;
    run(async () => {
      try { await post('jump', { index }); }
      catch (error) { covers.cancel(); throw error; }
    });
  }

  return {
    update,
    focus: () => (player.hidden ? empty.querySelector('button') : title).focus({ preventScroll: true }),
    resetCover: covers.reset,
    destroy: () => { clearInterval(timer); covers.reset(); },
    progress: () => state?.track ? progress(livePosition(state, performance.now() - received), state.track.duration) : 0,
  };
}
