export function onSwipe(element, axis, swipe, accepts = () => true, preview = () => {}) {
  let start;
  let suppressClick = false;

  function movement(event) {
    const dx = event.clientX - start.x;
    const dy = event.clientY - start.y;
    return axis === 'x' ? [dx, dy] : [dy, dx];
  }
  function reset() {
    if (start?.dragging) preview(null, start.target);
    start = null;
  }
  element.addEventListener('pointerdown', event => {
    reset();
    suppressClick = false;
    start = event.pointerType === 'touch' && event.isPrimary && accepts(event.target)
      ? { id: event.pointerId, x: event.clientX, y: event.clientY, target: event.target }
      : null;
  });
  element.addEventListener('pointercancel', reset);
  element.addEventListener('pointermove', event => {
    if (!start || start.id !== event.pointerId) return;
    const [distance, drift] = movement(event);
    if (!start.dragging && (Math.abs(distance) < 10 || Math.abs(distance) < Math.abs(drift) * 1.5)) return;
    start.dragging = true;
    preview(distance, start.target);
  });
  element.addEventListener('pointerup', event => {
    if (!start || start.id !== event.pointerId) return;
    const [distance, drift] = movement(event);
    suppressClick = start.dragging === true;
    if (Math.abs(distance) >= 56 && Math.abs(distance) >= Math.abs(drift) * 1.5) {
      if (swipe(Math.sign(distance), start.target) !== false) suppressClick = true;
    }
    reset();
  });
  element.addEventListener('click', event => {
    if (!suppressClick || !event.detail) return;
    suppressClick = false;
    event.preventDefault();
    event.stopImmediatePropagation();
  }, true);
}

// Choose where a dragged sheet rests. Offsets grow downward: expanded is the
// smallest offset and closed the largest. Velocity is in pixels per
// millisecond, positive downward. A fling goes to the next resting place in
// its direction, and a hard fling goes all the way.
export function snapSheet(offset, velocity, snaps) {
  const places = Object.entries(snaps).sort((a, b) => a[1] - b[1]);
  if (Math.abs(velocity) >= .45) {
    const ahead = velocity > 0
      ? places.filter(([, at]) => at > offset + 1)
      : places.filter(([, at]) => at < offset - 1).reverse();
    if (ahead.length) return (Math.abs(velocity) >= 2 ? ahead.at(-1) : ahead[0])[0];
  }
  let best = places[0];
  for (const place of places) if (Math.abs(place[1] - offset) < Math.abs(best[1] - offset)) best = place;
  return best[0];
}

// Follow a vertical drag on an element. begin(event) decides whether a
// pointer may drag and returns false to leave it alone. move gets the
// distance since the start, end gets the distance and the release velocity.
export function onSheetDrag(element, { begin, move, end, cancel = () => end(0, 0) }) {
  let drag = null;
  let suppressUntil = -1;
  element.addEventListener('click', event => {
    if (!event.detail || event.timeStamp > suppressUntil) return;
    event.preventDefault();
    event.stopImmediatePropagation();
  }, true);
  element.addEventListener('pointerdown', event => {
    if (drag || !event.isPrimary || (event.pointerType === 'mouse' && event.button !== 0)) return;
    if (begin(event) === false) return;
    drag = { id: event.pointerId, y: event.clientY, x: event.clientX, moving: false, samples: [[event.timeStamp, event.clientY]] };
  });
  element.addEventListener('pointermove', event => {
    if (!drag || drag.id !== event.pointerId) return;
    const dy = event.clientY - drag.y;
    if (!drag.moving) {
      if (Math.abs(dy) < 8) return;
      if (Math.abs(dy) < Math.abs(event.clientX - drag.x)) { drag = null; return; }
      drag.moving = true;
      element.setPointerCapture?.(event.pointerId);
    }
    drag.samples.push([event.timeStamp, event.clientY]);
    if (drag.samples.length > 6) drag.samples.shift();
    if (move(dy, event) === false) drag = null;
  });
  const finish = event => {
    if (!drag || drag.id !== event.pointerId) return;
    const current = drag;
    drag = null;
    if (!current.moving) return;
    if (event.type === 'pointercancel') { cancel(); return; }
    const [t0, y0] = current.samples[0];
    const elapsed = event.timeStamp - t0;
    const velocity = elapsed > 0 && elapsed < 300 ? (event.clientY - y0) / elapsed : 0;
    // A drag that moved suppresses the click it would end with.
    suppressUntil = event.timeStamp + 400;
    end(event.clientY - current.y, velocity);
  };
  element.addEventListener('pointerup', finish);
  element.addEventListener('pointercancel', finish);
}
