// Keyboard focus moves the list only as far as it must. Browsers center a
// newly focused element when it was fully out of view, and they ignore bars
// that cover the page, like the mini player. After a Tab key move this puts
// the scroll back where it was and then moves it just enough to show the
// whole focused element between those bars.

// The new scroll offset that shows a box between viewTop and viewBottom. All
// values are in pixels on screen, measured with the old offset. A box that
// is already in view keeps the offset. A box taller than the view lines up
// with its top. The result stays between 0 and max.
export function revealOffset({ offset, top, bottom, viewTop, viewBottom, max }) {
  let next = offset;
  if (top < viewTop || bottom - top > viewBottom - viewTop) next = offset + top - viewTop;
  else if (bottom > viewBottom) next = offset + bottom - viewBottom;
  return Math.min(Math.max(next, 0), Math.max(max, 0));
}

function scrollParent(element, root) {
  for (let node = element.parentElement; node && node !== document.body; node = node.parentElement) {
    if (/(auto|scroll)/.test(getComputedStyle(node).overflowY) && node.scrollHeight > node.clientHeight) return node;
  }
  return root;
}

// covers lists the fixed or sticky bars that can lie over a scrolling list.
export function steadyFocusScroll(covers) {
  const root = document.scrollingElement;
  let before = null;

  document.addEventListener('keydown', event => {
    if (event.key !== 'Tab' || event.altKey || event.ctrlKey || event.metaKey) return;
    // Every list that holds the focus now, with its offset before the move.
    before = new Map([[root, root.scrollTop]]);
    for (let list = scrollParent(document.activeElement, null); list; list = scrollParent(list, null)) {
      before.set(list, list.scrollTop);
    }
    setTimeout(() => { before = null; });
  }, true);

  document.addEventListener('focusin', event => {
    const saved = before;
    before = null;
    const target = event.target;
    if (!saved || !(target instanceof Element)) return;
    // A bar does not scroll with the list, so its own buttons need no help.
    const bars = covers().filter(Boolean);
    if (bars.some(bar => bar.contains(target))) return;
    const list = scrollParent(target, root);
    if (!saved.has(list)) return;
    const offset = saved.get(list);
    const moved = list.scrollTop - offset;
    const box = target.getBoundingClientRect();
    // A list in a half open sheet reaches below the window. Only the part on
    // screen counts.
    const area = list === root ? { top: 0, bottom: innerHeight } : list.getBoundingClientRect();
    let viewTop = Math.max(area.top, 0);
    let viewBottom = Math.min(area.bottom, innerHeight);
    for (const cover of bars) {
      // An inert bar lies under an open sheet, so it hides nothing.
      if (cover.hidden || cover.closest('[inert]') || cover.contains(list)) continue;
      const rect = cover.getBoundingClientRect();
      if (rect.height === 0 || rect.bottom <= viewTop || rect.top >= viewBottom) continue;
      if (rect.top + rect.bottom < viewTop + viewBottom) viewTop = Math.max(viewTop, rect.bottom);
      else viewBottom = Math.min(viewBottom, rect.top);
    }
    list.scrollTop = revealOffset({
      offset,
      top: box.top + moved,
      bottom: box.bottom + moved,
      viewTop,
      viewBottom,
      max: list.scrollHeight - list.clientHeight,
    });
  });
}
