import { el, button, field } from '../../lib/dom.mjs';

// Native dialogs keep focus within the choice and return it to the caller.
// The app sets a layer hook so each dialog is a history entry and Back
// closes it.
let layer = { open: () => null, close: () => {} };
export function setDialogLayer(hook) { layer = hook; }

function present(dialog, focus) {
  const opener = document.activeElement;
  const id = layer.open(() => dialog.open && dialog.close());
  dialog.addEventListener('close', () => {
    dialog.remove();
    layer.close(id);
    if (opener?.isConnected && !opener.closest('[inert]')) opener.focus({ preventScroll: true });
  }, { once: true });
  document.body.append(dialog);
  dialog.showModal();
  focus?.focus();
}

export function ask(title, label, initial = '', choices = null) {
  return new Promise(resolve => {
    const input = choices ? el('select', { required: true }, choices.map(name => el('option', { value: name }, name))) : el('input', { value: initial, required: true, maxlength: 100, autocomplete: 'off' });
    const dialog = el('dialog', { 'aria-label': title });
    let result = null;
    const form = el('form', { method: 'dialog', onsubmit: event => { event.preventDefault(); if (!form.reportValidity()) return; result = input.value.trim(); if (result) dialog.close(); } }, el('h2', {}, title), field(label, input), el('div', { class: 'actions' }, button('Cancel', () => dialog.close()), el('button', { class: 'primary', type: 'submit' }, 'Save')));
    dialog.append(form);
    present(dialog, input);
    dialog.addEventListener('close', () => resolve(result), { once: true });
  });
}

// Cancel takes the first focus, so Enter never confirms by accident.
export function confirmAction(title, detail, confirmLabel = 'Delete') {
  return new Promise(resolve => {
    const heading = el('h2', { id: `dialog-${Date.now()}` }, title);
    const text = el('p', { id: `${heading.id}-detail` }, detail);
    const dialog = el('dialog', { 'aria-labelledby': heading.id, 'aria-describedby': text.id });
    let confirmed = false;
    const cancel = button('Cancel', () => dialog.close(), { autofocus: true });
    dialog.append(heading, text, el('div', { class: 'actions' }, cancel, button(confirmLabel, () => { confirmed = true; dialog.close(); }, { class: 'danger-fill' })));
    present(dialog, cancel);
    dialog.addEventListener('close', () => resolve(confirmed), { once: true });
  });
}
