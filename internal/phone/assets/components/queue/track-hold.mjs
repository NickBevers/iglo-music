export function onTrackHold(element, open) {
  let timer;
  let start;
  let held = false;
  function cancel() {
    clearTimeout(timer);
    start = null;
  }
  element.addEventListener('pointerdown', event => {
    cancel();
    held = false;
    if (event.pointerType !== 'touch' || !event.isPrimary) return;
    start = { x: event.clientX, y: event.clientY };
    timer = setTimeout(() => {
      held = true;
      open();
    }, 465);
  });
  element.addEventListener('pointermove', event => {
    if (start && Math.hypot(event.clientX - start.x, event.clientY - start.y) > 10) cancel();
  });
  element.addEventListener('pointerup', cancel);
  element.addEventListener('pointercancel', cancel);
  element.addEventListener('click', event => {
    if (!held || !event.detail) return;
    event.preventDefault();
    event.stopImmediatePropagation();
  }, true);
  element.addEventListener('contextmenu', event => {
    event.preventDefault();
    cancel();
    held = event.pointerType === 'touch' || held;
    open();
  });
  element.addEventListener('keydown', event => {
    if (event.key !== 'ContextMenu' && !(event.shiftKey && event.key === 'F10')) return;
    event.preventDefault();
    open();
  });
}
