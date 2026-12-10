// The Android app opens a message port to the page. The page reports its
// connection status and which screen shows ("view:library" or
// "view:now-playing"). The app sends "dark" or "light" for the theme and
// "navigate:library" to return to the Library.
export function nativeShell({ navigateLibrary = () => {} } = {}) {
  let port;
  let status = 'connecting';
  let view = 'view:library';
  const root = document.documentElement;
  addEventListener('message', event => {
    if (event.data !== 'iglo-music-app' || event.ports.length !== 1) return;
    port?.close();
    port = event.ports[0];
    root.dataset.nativeShell = '';
    port.onmessage = ({ data }) => {
      if (data === 'dark' || data === 'light') root.dataset.theme = data;
      else if (data === 'navigate:library') navigateLibrary();
    };
    // The app starts every page load at the Library, so say where we are.
    port.postMessage(status);
    port.postMessage(view);
  });
  addEventListener('pagehide', () => { port?.close(); port = null; });
  return {
    status(value) {
      status = value;
      port?.postMessage(status);
    },
    // After Back the app cannot tell what shows, so popstate forces a send.
    view(name, force = false) {
      const message = `view:${name}`;
      if (message === view && !force) return;
      view = message;
      port?.postMessage(view);
    },
  };
}
