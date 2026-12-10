// Small pure helpers for the player screens. Node tests cover them.

const repeatModes = ['off', 'all', 'one'];

// The repeat button cycles off, all, one and back to off.
export function nextRepeat(mode) {
  const index = repeatModes.indexOf(mode);
  return repeatModes[(index + 1) % repeatModes.length];
}

export function repeatLabel(mode) {
  if (mode === 'all') return 'Repeat all';
  if (mode === 'one') return 'Repeat one';
  return 'Repeat off';
}

// Where the track is now, counting the time since the state arrived.
export function livePosition(state, elapsedMs) {
  const track = state?.track;
  if (!track) return 0;
  const moving = state.state === 'playing' ? Math.max(0, elapsedMs) / 1000 : 0;
  return Math.max(0, Math.min(Number(track.duration) || 0, (Number(state.position) || 0) + moving));
}

export function progress(position, duration) {
  const total = Number(duration) || 0;
  if (total <= 0) return 0;
  return Math.max(0, Math.min(1, (Number(position) || 0) / total));
}

export const trackCount = count => `${count} ${count === 1 ? 'track' : 'tracks'}`;

export function clearQueueText(count) {
  return count === 1
    ? 'This removes the 1 queued track and stops playback.'
    : `This removes all ${count} queued tracks and stops playback.`;
}

// The track after the current one, as the Up next strip shows it.
export function upNext(state) {
  const queue = state?.queue || [];
  const index = state?.index ?? -1;
  if (index < 0 || !queue.length) return null;
  if (index + 1 < queue.length) return queue[index + 1];
  return state.repeat === 'all' && queue.length > 1 ? queue[0] : null;
}
