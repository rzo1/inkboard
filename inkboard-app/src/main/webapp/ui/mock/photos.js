// Mock endpoints of the section "Fotos" (photos) for ?mock=1: the photo API of the photo module
// (/api/admin/photo/…), with painted landscapes as photos (SVG data URLs, synthetic: no real photo, place or
// person) and one real photo, a cat (ui/mock/tabby-cat.jpg: "Tabby cat with blue eyes" by AdinaVoicu, Wikimedia
// Commons, CC0; see THIRD_PARTY.md). The upload accepts any file the browser sends, refuses PNG/WebP/HEIC by type or name like the server
// refuses them by content, answers 503 busy once for a file whose name contains "busy" (the queue retries), and
// paints the new photo. State: mock.state.photos = {items, settings}.

/** Colour schemes of the painted landscapes: sky top, sky bottom, sun, three hills (far to near). */
const SCHEMES = [
  ['#2d3a6b', '#e8955a', '#fde6b0', '#5a7a4a', '#3d6b35', '#24452a'], // dusk
  ['#5ea8e0', '#cfe8f5', '#fff3c4', '#8fb26a', '#5f8f45', '#3f6a30'], // day
  ['#4a2350', '#c76d7e', '#fde6b0', '#a07040', '#7a5530', '#4f3a22'], // plum
  ['#2f6f73', '#a9d0c8', '#fff3c4', '#4f8a6e', '#2f6a55', '#1f4a3c'], // sea
  ['#f3b37a', '#fbe3c4', '#fff8e6', '#7d8f5a', '#55704a', '#3a4f35'], // morning
  ['#1d2a4a', '#5a6f9a', '#f4f1e6', '#5d6a8a', '#3e4a6a', '#262f4a'], // winter night
  ['#9aa4ac', '#d9dcdc', '#f2f2f2', '#9aa098', '#7d847c', '#5f665f'], // fog
];

/** The cat photo (a static file next to this module, dev only like all of ui/mock/) and its size in pixels. */
const CAT_URL = new URL('./tabby-cat.jpg', import.meta.url).href;
const CAT_SIZE = [999, 1200];

/**
 * The cat as a data URL, for SVGs that show it turned or in gray: an SVG loaded as an image may not load other
 * files, only embedded data. Loaded once on first use; null until then or where it cannot be loaded (Node tests).
 */
let catData = null;
let catLoading = null;
function loadCat() {
  if (!catLoading) {
    catLoading = (async () => {
      try {
        if (typeof FileReader === 'undefined' || !/^https?:/.test(CAT_URL)) return null;
        const r = await fetch(CAT_URL);
        if (!r.ok) return null;
        const blob = await r.blob();
        catData = await new Promise((resolve, reject) => {
          const reader = new FileReader();
          reader.onload = () => resolve(reader.result);
          reader.onerror = () => reject(reader.error);
          reader.readAsDataURL(blob);
        });
      } catch {
        catData = null;
      }
      return catData;
    })();
  }
  return catLoading;
}

/** XML text escape (captions are user strings). */
function esc(s) {
  return String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&apos;' })[c]);
}

/** The scene of a painted photo in a W x H box (no <svg> wrapper); scheme 'cat' is the cat photo. */
function scene(scheme, seed, W, H, uid) {
  if (scheme === 'cat') {
    return `<image href="${esc(catData ?? CAT_URL)}" width="${W}" height="${H}" preserveAspectRatio="none"/>`;
  }
  const [skyTop, skyBottom, sun, h1, h2, h3] = SCHEMES[scheme % SCHEMES.length];
  const r = (i) => ((seed * 9301 + i * 49297) % 233280) / 233280;
  const sunX = Math.round(W * (0.15 + 0.7 * r(1)));
  const sunY = Math.round(H * (0.18 + 0.2 * r(2)));
  const hill = (base, amp, phase) => {
    const pts = [];
    for (let i = 0; i <= 8; i++) {
      const x = Math.round((W * i) / 8);
      const y = Math.round(H * base + Math.sin(i * 0.9 + phase) * H * amp);
      pts.push(`${x},${y}`);
    }
    return `M0,${H} L${pts.join(' L')} L${W},${H} Z`;
  };
  return `<defs><linearGradient id="sky${uid}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${skyTop}"/><stop offset="1" stop-color="${skyBottom}"/></linearGradient></defs>`
    + `<rect width="${W}" height="${H}" fill="url(#sky${uid})"/>`
    + `<circle cx="${sunX}" cy="${sunY}" r="${Math.round(Math.min(W, H) * 0.08)}" fill="${sun}"/>`
    + `<path d="${hill(0.55, 0.05, r(3) * 6)}" fill="${h1}"/>`
    + `<path d="${hill(0.68, 0.06, r(4) * 6)}" fill="${h2}"/>`
    + `<path d="${hill(0.82, 0.05, r(5) * 6)}" fill="${h3}"/>`;
}

/**
 * A painted photo as an SVG document. `turn` (0, 90, 180, 270) turns the painting clockwise like the server turns a
 * photo; width/height are the turned size.
 */
export function paintSvg({ scheme, seed, width, height, turn = 0 }) {
  const swap = turn === 90 || turn === 270;
  const W = swap ? height : width;
  const H = swap ? width : height;
  const transform = turn === 90 ? `translate(${H} 0) rotate(90)` : turn === 180 ? `translate(${W} ${H}) rotate(180)` : turn === 270 ? `translate(0 ${W}) rotate(270)` : '';
  return `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}">`
    + `<g transform="${transform}">${scene(scheme, seed, W, H, `${seed}t${turn}`)}</g></svg>`;
}

const dataUrl = (svg) => `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`;

/** The thumbnail URL of a mock photo (a data URL: nothing to load from the server). */
function thumbUrl(p) {
  if (p.paint.scheme === 'cat' && p.paint.turn === 0) return CAT_URL;
  return dataUrl(paintSvg({ scheme: p.paint.scheme, seed: p.paint.seed, width: p.width, height: p.height, turn: p.paint.turn }));
}

/** The photo as the API returns it (without the mock's painting state). */
function toJson(p) {
  const { paint, ...rest } = p;
  return { ...rest, tags: [...p.tags], persons: [...p.persons], focal: { ...p.focal }, thumbUrl: thumbUrl(p) };
}

const SEED = [
  // caption, album, tags, persons, takenOn, enabled, scheme, size (x 6), focal, uploaded days before now (default 3 x n)
  ['Herbstspaziergang am Fluss', 'Herbst', ['wald', 'spaziergang'], ['p1', 'p2'], '2026-10-18', true, 0, [400, 300], [0.62, 0.4]],
  ['Laub im Park', 'Herbst', ['park'], ['p3'], '2026-10-25', true, 2, [400, 300], [0.5, 0.5]],
  ['Nebel am Morgen', 'Herbst', [], [], '2026-11-08', false, 6, [400, 300], [0.5, 0.5]],
  // the cat: the newest upload (first in the grid), its real size
  ['Katze mit blauen Augen', 'Tiere', ['katze'], [], '2026-11-29', true, 'cat', [CAT_SIZE[0] / 6, CAT_SIZE[1] / 6], [0.48, 0.45], 0.5],
  ['Plätzchen backen', 'Advent', ['backen', 'küche'], ['p1', 'p3'], '2026-12-06', true, 1, [400, 300], [0.4, 0.55]],
  ['Weihnachtsmarkt', 'Advent', ['abend'], ['p2'], '2026-12-12', true, 5, [400, 300], [0.5, 0.5]],
  ['Sommer am See', 'Sommer', ['see', 'baden'], ['p1', 'p2', 'p3'], '2026-07-19', true, 3, [400, 300], [0.3, 0.6]],
  ['Sonnenuntergang', 'Sommer', ['abend'], ['p4'], '2026-08-02', true, 2, [400, 300], [0.7, 0.3]],
  ['', '', [], [], null, false, 6, [400, 300], [0.5, 0.5]],
  ['Bergwanderung', 'Sommer', ['wandern'], ['p2'], '2026-08-21', true, 1, [300, 400], [0.5, 0.3]],
];

function uuid(n) {
  return `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
}

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  if (!mock.fresh) loadCat(); // in the background: ready when the cat is turned or previewed
  const now = mock.now();
  const items = mock.fresh ? [] : SEED.map(([caption, album, tags, persons, takenOn, enabled, scheme, [width, height], [fx, fy], age], i) => ({
    id: uuid(i + 1),
    caption, album, tags, persons, takenOn, enabled,
    focal: { x: fx, y: fy },
    width: width * 6, height: height * 6, bytes: 900000 + i * 73411, version: 1,
    createdAt: new Date(now.getTime() - (age ?? (i + 1) * 3) * 86400000).toISOString(),
    updatedAt: new Date(now.getTime() - (age ?? (i + 1) * 3) * 86400000).toISOString(),
    paint: { scheme, seed: i + 7, turn: 0 },
  }));
  const settings = { maxUploadMb: 25, maxMegapixels: 50 };
  const state = (mock.state.photos = { items, settings, busyTried: new Set() });
  let next = items.length + 1;

  const find = (id) => items.find((p) => p.id === id);
  const notFound = () => mock.error(404, 'not_found');
  const touch = (p) => {
    p.version += 1;
    p.updatedAt = mock.now().toISOString();
  };
  const sorted = () => [...items].sort((a, b) => b.createdAt.localeCompare(a.createdAt) || a.id.localeCompare(b.id));

  mock.route('GET', '/api/admin/photo/photos', () => sorted().map(toJson));

  mock.route('POST', '/api/admin/photo/photos', ({ body, query }) => {
    const file = body && typeof body === 'object' && 'size' in body ? body : null;
    const name = String(file?.name ?? '');
    const type = String(file?.type ?? '');
    if (!file || file.size === 0) return mock.error(400, 'empty_upload');
    if (/heic|heif/i.test(type) || /\.(heic|heif)$/i.test(name)) return mock.error(415, 'heic_unsupported');
    if (!/jpe?g/i.test(type) && !/\.(jpe?g|jfif)$/i.test(name)) return mock.error(415, 'unsupported_format');
    if (file.size > settings.maxUploadMb * 1024 * 1024) return mock.error(413, 'too_large');
    if (/busy/i.test(name) && !state.busyTried.has(name)) {
      state.busyTried.add(name);
      return mock.json(503, { code: 'busy', message: 'busy' }, { 'Retry-After': '1' });
    }
    const n = next++;
    const created = {
      id: uuid(n), caption: '', album: String(query?.album ?? ''), tags: [], persons: [], takenOn: null,
      enabled: query?.enabled !== 'false', focal: { x: 0.5, y: 0.5 }, width: 2400, height: 1800, bytes: file.size, version: 0,
      createdAt: new Date(mock.now().getTime() + n * 1000).toISOString(), updatedAt: mock.now().toISOString(),
      paint: { scheme: n % SCHEMES.length, seed: n + 11, turn: 0 },
    };
    items.push(created);
    return mock.json(201, toJson(created));
  });

  mock.route('GET', '/api/admin/photo/photos/:id', ({ params }) => {
    const p = find(params.id);
    return p ? toJson(p) : notFound();
  });

  mock.route('PUT', '/api/admin/photo/photos/:id', ({ params, body }) => {
    const p = find(params.id);
    if (!p) return notFound();
    if (!Number.isInteger(body?.version)) return mock.error(400, 'validation_failed', { fields: { version: 'required' } });
    if (body.version !== p.version) return mock.error(409, 'conflict', { current: toJson(p) });
    const fields = {};
    if ('caption' in body && String(body.caption ?? '').length > 300) fields.caption = 'too long';
    if ('album' in body && String(body.album ?? '').length > 60) fields.album = 'too long';
    if (Object.keys(fields).length) return mock.error(400, 'validation_failed', { fields });
    if ('caption' in body) p.caption = String(body.caption ?? '').trim().replace(/\s+/g, ' ');
    if ('album' in body) p.album = String(body.album ?? '').trim();
    if ('takenOn' in body) p.takenOn = body.takenOn || null;
    if ('tags' in body) p.tags = [...new Set((body.tags ?? []).map((t) => String(t).trim().replace(/\s+/g, ' ').toLowerCase()).filter(Boolean))];
    if ('persons' in body) p.persons = (body.persons ?? []).map(String);
    if ('enabled' in body) p.enabled = !!body.enabled;
    if (body.focal) p.focal = { x: body.focal.x, y: body.focal.y };
    touch(p);
    return toJson(p);
  });

  mock.route('PATCH', '/api/admin/photo/photos/:id', ({ params, body }) => {
    const p = find(params.id);
    if (!p) return notFound();
    p.enabled = !!body?.enabled;
    touch(p);
    return toJson(p);
  });

  mock.route('DELETE', '/api/admin/photo/photos/:id', ({ params }) => {
    const i = items.findIndex((p) => p.id === params.id);
    if (i < 0) return notFound();
    items.splice(i, 1);
    return null;
  });

  mock.route('POST', '/api/admin/photo/photos/:id/rotate', async ({ params, body }) => {
    const p = find(params.id);
    if (!p) return notFound();
    if (p.paint.scheme === 'cat') await loadCat();
    const degrees = body?.degrees;
    if (![90, 180, 270].includes(degrees)) return mock.error(400, 'validation_failed', { fields: { degrees: 'invalid' } });
    if (body?.version !== p.version) return mock.error(409, 'conflict', { current: toJson(p) });
    const { x, y } = p.focal;
    p.focal = degrees === 90 ? { x: 1 - y, y: x } : degrees === 180 ? { x: 1 - x, y: 1 - y } : { x: y, y: 1 - x };
    if (degrees !== 180) [p.width, p.height] = [p.height, p.width];
    p.paint.turn = (p.paint.turn + degrees) % 360;
    touch(p);
    return toJson(p);
  });

  // the photo as the widget draws it: gray (16 levels), cropped at the focal point ("fill") or letterboxed ("fit"),
  // with the caption band; an SVG stands in for the server's PNG
  mock.route('GET', '/api/admin/photo/photos/:id/preview.png', async ({ params, query }) => {
    const p = find(params.id);
    if (!p) return notFound();
    if (p.paint.scheme === 'cat') await loadCat();
    const target = query.targetId ? mock.targets.find((t) => t.id === query.targetId) : mock.targets[0];
    if (query.targetId && !target) return notFound();
    const turned = target && (target.rotation === 90 || target.rotation === 270);
    const tw = turned ? target.height : (target?.width ?? 1072);
    const th = turned ? target.width : (target?.height ?? 1448);
    const cols = Number(query.w || 12);
    const rows = Math.max(1, Math.round((12 * th) / tw));
    const W = Math.round((tw * cols) / 12 / 2);
    const H = Math.round((th * Number(query.h || 8)) / rows / 2);
    const band = p.caption ? Math.round(H * 0.12) : 0;
    const area = H - band;
    const fill = (query.fit ?? 'fill') !== 'fit';
    const scale = fill ? Math.max(W / p.width, area / p.height) : Math.min(W / p.width, area / p.height);
    const pw = p.width * scale;
    const ph = p.height * scale;
    const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
    const x = fill ? clamp(W / 2 - p.focal.x * pw, W - pw, 0) : (W - pw) / 2;
    const y = fill ? clamp(area / 2 - p.focal.y * ph, area - ph, 0) : (area - ph) / 2;
    const levels = Array.from({ length: 16 }, (_, i) => (i / 15).toFixed(3)).join(' ');
    const inner = paintSvg({ scheme: p.paint.scheme, seed: p.paint.seed, width: p.width, height: p.height, turn: p.paint.turn })
      .replace('<svg xmlns="http://www.w3.org/2000/svg"', `<svg x="${x.toFixed(1)}" y="${y.toFixed(1)}" preserveAspectRatio="none"`)
      .replace(/ width="\d+" height="\d+"/, ` width="${pw.toFixed(1)}" height="${ph.toFixed(1)}"`);
    const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}">`
      + `<defs><filter id="g"><feColorMatrix type="saturate" values="0"/><feComponentTransfer><feFuncR type="discrete" tableValues="${levels}"/><feFuncG type="discrete" tableValues="${levels}"/><feFuncB type="discrete" tableValues="${levels}"/></feComponentTransfer></filter>`
      + `<clipPath id="c"><rect width="${W}" height="${area}"/></clipPath></defs>`
      + `<rect width="${W}" height="${H}" fill="#fff"/><g clip-path="url(#c)" filter="url(#g)">${inner}</g>`
      + (band ? `<rect y="${area}" width="${W}" height="${band}" fill="#000"/><text x="${Math.round(band * 0.4)}" y="${area + Math.round(band * 0.68)}" font-family="sans-serif" font-size="${Math.round(band * 0.5)}" fill="#fff">${esc(p.caption)}</text>` : '')
      + '</svg>';
    return new Response(svg, { status: 200, headers: { 'Content-Type': 'image/svg+xml', 'Cache-Control': 'no-store' } });
  });

  mock.route('GET', '/api/admin/photo/albums', () => [...new Set(items.map((p) => p.album).filter(Boolean))].sort());
  mock.route('GET', '/api/admin/photo/tags', () => [...new Set(items.flatMap((p) => p.tags))].sort());

  mock.route('GET', '/api/admin/photo/settings', () => ({ ...settings }));
  mock.route('PUT', '/api/admin/photo/settings', ({ body }) => {
    const fields = {};
    const whole = (v, lo, hi) => Number.isInteger(v) && v >= lo && v <= hi;
    if ('maxUploadMb' in (body ?? {}) && !whole(body.maxUploadMb, 1, 100)) fields.maxUploadMb = 'must be a whole number from 1 to 100';
    if ('maxMegapixels' in (body ?? {}) && !whole(body.maxMegapixels, 1, 200)) fields.maxMegapixels = 'must be a whole number from 1 to 200';
    if (Object.keys(fields).length) return mock.error(400, 'validation_failed', { fields });
    Object.assign(settings, { maxUploadMb: body.maxUploadMb ?? settings.maxUploadMb, maxMegapixels: body.maxMegapixels ?? settings.maxMegapixels });
    return { ...settings };
  });
}
