// Small inline icons. Each is drawn on a 24 by 24 grid and hidden from
// assistive technology: the button around it carries the name.
const svgNS = 'http://www.w3.org/2000/svg';
const stroke = d => ['path', { d, fill: 'none', stroke: 'currentColor', 'stroke-width': 2, 'stroke-linecap': 'round', 'stroke-linejoin': 'round' }];
const fill = d => ['path', { d, fill: 'currentColor' }];

const shapes = {
  play: [fill('M8 5.5v13a1 1 0 0 0 1.5.86l10.2-6.5a1 1 0 0 0 0-1.72L9.5 4.64A1 1 0 0 0 8 5.5z')],
  pause: [fill('M6 5h4v14H6zM14 5h4v14h-4z')],
  next: [fill('M5 6.2v11.6a.8.8 0 0 0 1.25.66L14.5 12.7a.8.8 0 0 0 0-1.4L6.25 5.54A.8.8 0 0 0 5 6.2zM16 5.5h2.5v13H16z')],
  previous: [fill('M19 6.2v11.6a.8.8 0 0 1-1.25.66L9.5 12.7a.8.8 0 0 1 0-1.4l8.25-5.76A.8.8 0 0 1 19 6.2zM5.5 5.5H8v13H5.5z')],
  shuffle: [stroke('M3 7h3.5c4.5 0 6.5 10 11 10H21'), stroke('M3 17h3.5c1.6 0 2.8-1.3 3.8-3'), stroke('M13.7 10c1-1.7 2.2-3 3.8-3H21'), stroke('M18 4l3 3-3 3'), stroke('M18 14l3 3-3 3')],
  repeat: [stroke('M4 11V9.5A2.5 2.5 0 0 1 6.5 7H20'), stroke('M17 4l3 3-3 3'), stroke('M20 13v1.5a2.5 2.5 0 0 1-2.5 2.5H4'), stroke('M7 20l-3-3 3-3')],
  repeatOne: [stroke('M4 11V9.5A2.5 2.5 0 0 1 6.5 7H20'), stroke('M17 4l3 3-3 3'), stroke('M20 13v1.5a2.5 2.5 0 0 1-2.5 2.5H4'), stroke('M7 20l-3-3 3-3'), stroke('M11 11l1.5-1v4.5')],
  volume: [fill('M4 9h3.5L12 5v14l-4.5-4H4a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1z'), stroke('M15.5 9a4 4 0 0 1 0 6'), stroke('M18 6.5a7.5 7.5 0 0 1 0 11')],
  down: [stroke('M6 9l6 6 6-6')],
  up: [stroke('M6 15l6-6 6 6')],
  back: [stroke('M15 5l-7 7 7 7')],
  close: [stroke('M6 6l12 12M18 6L6 18')],
  bin: [stroke('M4 7h16'), stroke('M9.5 7V4.5h5V7'), stroke('M6 7l1 13h10l1-13'), stroke('M10 11v5.5M14 11v5.5')],
  arrowUp: [stroke('M12 19V5'), stroke('M6 11l6-6 6 6')],
  arrowDown: [stroke('M12 5v14'), stroke('M6 13l6 6 6-6')],
  playNext: [stroke('M4 6h12'), stroke('M4 11h12'), stroke('M4 16h6'), fill('M14 13.8v6.4a.6.6 0 0 0 .9.5l5-3.2a.6.6 0 0 0 0-1l-5-3.2a.6.6 0 0 0-.9.5z')],
  queueAdd: [stroke('M4 6h16'), stroke('M4 11h16'), stroke('M4 16h7'), stroke('M17.5 13.5v7M14 17h7')],
  playlistAdd: [stroke('M10 17.5V5.5l7-1.5'), ['circle', { cx: 7, cy: 17.5, r: 3, fill: 'none', stroke: 'currentColor', 'stroke-width': 2 }], stroke('M18 12v8M14 16h8')],
  search: [['circle', { cx: 11, cy: 11, r: 6.5, fill: 'none', stroke: 'currentColor', 'stroke-width': 2 }], stroke('M20 20l-4.2-4.2')],
  mark: [fill('M4 19v-8a8 8 0 0 1 16 0v8h-4.5v-7.5a3.5 3.5 0 0 0-7 0V19z'),
    ['rect', { x: 10.25, y: 13, width: 1.5, height: 6, rx: .75, fill: 'currentColor' }],
    ['rect', { x: 12.75, y: 14.5, width: 1.5, height: 4.5, rx: .75, fill: 'currentColor' }]],
  equalizer: [['rect', { class: 'bar bar-1', x: 4, y: 9, width: 4, height: 11, rx: 1, fill: 'currentColor' }],
    ['rect', { class: 'bar bar-2', x: 10, y: 4, width: 4, height: 16, rx: 1, fill: 'currentColor' }],
    ['rect', { class: 'bar bar-3', x: 16, y: 12, width: 4, height: 8, rx: 1, fill: 'currentColor' }]],
};

export function icon(name, size = 24, className = '') {
  const svg = document.createElementNS(svgNS, 'svg');
  for (const [key, value] of Object.entries({ viewBox: '0 0 24 24', width: size, height: size, 'aria-hidden': 'true', focusable: 'false', class: `icon icon-${name} ${className}`.trim() })) {
    svg.setAttribute(key, value);
  }
  for (const [tag, attrs] of shapes[name]) {
    const node = document.createElementNS(svgNS, tag);
    for (const [key, value] of Object.entries(attrs)) node.setAttribute(key, value);
    svg.append(node);
  }
  return svg;
}

// Swap the drawing of an existing icon, so its button keeps its size.
export function setIcon(svg, name) {
  const fresh = icon(name, svg.getAttribute('width'));
  svg.replaceChildren(...fresh.childNodes);
  svg.setAttribute('class', svg.getAttribute('class').replace(/icon-\S+/, `icon-${name}`));
}
