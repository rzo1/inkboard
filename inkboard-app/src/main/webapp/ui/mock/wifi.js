// Mock endpoints of the section "WLAN für Gäste" (wifi) for ?mock=1. Same paths, shapes and rules as the server's
// WifiResource / WifiInput / WifiSecurity (inkboard-module-wifi): ids are strings, the password is write-only (never
// in an answer, `hasPassword` only), PUT needs the `version` it was loaded with (409 {current} otherwise), at most 20
// networks. The preview is a synthetic QR-like picture (not a scannable code). Synthetic data only.
import { MAX_NETWORKS, nameProblem, passwordProblem, ssidProblem, sortNetworks, androidStripsQuotes, SECURITY } from '../sections/wifi/model.js';

// 1x1 white PNG for environments without a canvas (node tests)
const TINY_PNG_B64 = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAAAAAA6fptVAAAACklEQVR4nGP4DwABAQEAWjZJ7wAAAABJRU5ErkJggg==';

/** Server texts of the validation problems (the UI maps them back to its messages). */
const TEXT = {
  name: { required: 'required', tooLong: 'must have at most 100 characters', control: 'must not contain line breaks or control characters' },
  ssid: {
    required: 'required', control: 'must not contain line breaks or control characters', encoding: 'contains invalid characters',
    tooLong: 'must have at most 32 bytes in UTF-8 (umlauts count twice)',
  },
  password: {
    tooLongInput: 'must have at most 64 characters',
    wpaLength: 'a WPA passphrase has 8 to 63 characters (or 64 hex digits)',
    wpaHex: '64 characters must be hex digits (a raw WPA key); a passphrase has 8 to 63',
    wpaAscii: 'a WPA passphrase may only contain printable ASCII characters (no umlauts, no control characters)',
    saeLength: 'a WPA3 (SAE) password has 8 to 63 characters',
    saeAscii: 'a WPA3 (SAE) password may only contain printable ASCII characters (no umlauts, no control characters)',
    wep: 'a WEP key has 5 or 13 ASCII characters or 10 or 26 hex digits',
  },
};

/** @param {object} mock see ui/core/mock.js */
export default function install(mock) {
  const t0 = mock.now().getTime() - 9 * 86400000;
  const networks = mock.fresh ? [] : [
    { id: '1', name: 'Gäste-WLAN', ssid: 'Sonnenblume-Gast', security: 'WPA', hidden: false, password: 'blauer-Kaktus-42', version: 2, createdMs: t0, updatedMs: t0 + 3600000 },
    { id: '2', name: 'Werkstatt', ssid: 'Werkstatt 5G', security: 'nopass', hidden: true, password: null, version: 0, createdMs: t0 + 86400000, updatedMs: t0 + 86400000 },
    { id: '3', name: 'Gartenhaus', ssid: 'Gartenhaus-Netz', security: 'SAE', hidden: false, password: 'Regentonne-2026', version: 0, createdMs: t0 + 2 * 86400000, updatedMs: t0 + 2 * 86400000 },
  ];
  // the stored passwords stay in the mock; other sections read only the public shape
  mock.state.wifi = { networks, view: () => sortNetworks(networks).map(view) };
  let nextId = 100;

  function view(n, typedPassword = null) {
    const warnings = [];
    if (androidStripsQuotes(n.ssid)) warnings.push('ssid: starts and ends with a double quote; Android phones drop these quotes when they join from the QR code and may not find the network (iPhones are not affected)');
    if (typedPassword && androidStripsQuotes(typedPassword)) warnings.push('password: starts and ends with a double quote; Android phones drop these quotes when they join from the QR code and the password will be wrong (iPhones are not affected)');
    return {
      id: n.id, name: n.name, ssid: n.ssid, security: n.security, hidden: n.hidden, hasPassword: n.password !== null,
      version: n.version, createdAt: new Date(n.createdMs).toISOString(), updatedAt: new Date(n.updatedMs).toISOString(), warnings,
    };
  }
  const find = (id) => networks.find((n) => n.id === String(id));
  const notFound = () => mock.error(404, 'not_found', { message: 'Network not found' });
  const invalid = (fields) => mock.error(400, 'validation_failed', { message: 'The request is not valid', fields });

  /** WifiInput.merge + WifiNetworkService.apply: returns {data, typed} or {error}. */
  function merge(base, body) {
    const fields = {};
    const data = base ? { ...base } : { name: null, ssid: null, security: 'WPA', hidden: false, password: null };
    const str = (key) => {
      const v = body[key];
      if (v === null || v === undefined) return null;
      if (typeof v !== 'string') {
        fields[key] = 'must be a string';
        return undefined;
      }
      return v;
    };
    if (!base || 'name' in body) {
      const v = str('name');
      if (v !== undefined) {
        const p = nameProblem(v);
        if (p) fields.name = TEXT.name[p];
        else data.name = v.trim();
      }
    }
    if (!base || 'ssid' in body) {
      const v = str('ssid');
      if (v !== undefined) {
        const p = ssidProblem(v);
        if (p) fields.ssid = TEXT.ssid[p];
        else data.ssid = v;
      }
    }
    if ('security' in body) {
      const v = str('security');
      const parsed = SECURITY.find((s) => s.toLowerCase() === String(v ?? '').trim().toLowerCase());
      if (parsed) data.security = parsed;
      else if (v !== undefined) fields.security = 'must be WPA, WEP or nopass';
    }
    let change = 'keep';
    let typed = null;
    if ('password' in body) {
      const v = str('password');
      if (v === null || v === '') change = 'clear';
      else if (v !== undefined) {
        if (v.length > 64) fields.password = TEXT.password.tooLongInput;
        else {
          change = 'set';
          typed = v;
        }
      }
    }
    if ('hidden' in body) {
      if (typeof body.hidden === 'boolean') data.hidden = body.hidden;
      else fields.hidden = 'must be true or false';
    }
    if (Object.keys(fields).length) return { error: invalid(fields) };
    // the resulting password against the type
    if (data.security === 'nopass') {
      if (change === 'set') return { error: invalid({ password: 'an open network (nopass) has no password' }) };
      data.password = null;
    } else if (change === 'set') {
      const p = passwordProblem(data.security, typed);
      if (p) return { error: invalid({ password: TEXT.password[p] }) };
      data.password = typed;
    } else if (change === 'clear' || base?.password == null) {
      return { error: invalid({ password: `required for ${data.security}` }) };
    } else if (passwordProblem(data.security, base.password)) {
      return { error: invalid({ password: `the stored password does not suit ${data.security}; please enter it again` }) };
    }
    return { data, typed };
  }

  mock.route('GET', '/api/admin/wifi/networks', () => mock.state.wifi.view());

  mock.route('POST', '/api/admin/wifi/networks', ({ body }) => {
    if (!body || typeof body !== 'object') return invalid({ '': 'a JSON object is required' });
    const r = merge(null, body);
    if (r.error) return r.error;
    if (networks.length >= MAX_NETWORKS) return mock.error(409, 'limit_reached', { message: `At most ${MAX_NETWORKS} networks are supported` });
    const ms = mock.now().getTime();
    let id;
    do id = String(nextId++); while (find(id));
    const created = { ...r.data, id, version: 0, createdMs: ms, updatedMs: ms };
    networks.push(created);
    return mock.json(201, view(created, r.typed));
  });

  mock.route('GET', '/api/admin/wifi/networks/:id', ({ params }) => {
    const n = find(params.id);
    return n ? view(n) : notFound();
  });

  mock.route('PUT', '/api/admin/wifi/networks/:id', ({ params, body }) => {
    const n = find(params.id);
    if (!n) return notFound();
    if (!body || typeof body !== 'object') return invalid({ '': 'a JSON object is required' });
    if (!Number.isInteger(body.version) || body.version < 0) return invalid({ version: 'required, a whole number from 0 to 2147483647' });
    const r = merge(n, body);
    if (r.error) return r.error;
    if (body.version !== n.version) return mock.error(409, 'conflict', { message: 'The network was changed meanwhile; reload and try again', current: view(n) });
    Object.assign(n, r.data, { version: n.version + 1, updatedMs: mock.now().getTime() });
    return view(n, r.typed);
  });

  mock.route('DELETE', '/api/admin/wifi/networks/:id', ({ params }) => {
    const i = networks.findIndex((n) => n.id === String(params.id));
    if (i < 0) return notFound();
    networks.splice(i, 1);
    return null;
  });

  mock.route('GET', '/api/admin/wifi/networks/:id/preview.png', async ({ params, query }) => {
    const n = find(params.id);
    if (!n) return notFound();
    if (query.lang && !['de', 'en'].includes(query.lang.trim())) return invalid({ lang: 'must be de or en' });
    const w = query.w ? Number(query.w) : 6;
    const h = query.h ? Number(query.h) : 6;
    if (!(w >= 1 && w <= 12 && h >= 1 && h <= 30)) return invalid({ w: '1 to 12, h: 1 to 30' });
    const blob = await renderQrMock(view(n), query.lang === 'en' ? 'en' : 'de', w, h);
    return new Response(blob, { status: 200, headers: { 'Content-Type': 'image/png', 'Cache-Control': 'no-store' } });
  });
}

/** A small deterministic PRNG from a string (the mock's "code" changes with the network). */
function seeded(text) {
  let x = 2166136261;
  for (const ch of text) x = Math.imul(x ^ ch.codePointAt(0), 16777619) >>> 0;
  return () => {
    x ^= x << 13; x >>>= 0;
    x ^= x >>> 17;
    x ^= x << 5; x >>>= 0;
    return x / 4294967296;
  };
}

/** Draws a QR-like picture with the network's name and SSID in grays (the widget's look, not a real code). */
export async function renderQrMock(network, lang, w, h) {
  const canDraw = typeof OffscreenCanvas !== 'undefined' || typeof document !== 'undefined';
  if (!canDraw) {
    const bin = atob(TINY_PNG_B64);
    return new Blob([Uint8Array.from(bin, (c) => c.charCodeAt(0))], { type: 'image/png' });
  }
  const width = Math.round((1072 / 12) * w);
  const height = Math.round((1448 / 16) * h);
  const canvas = typeof OffscreenCanvas !== 'undefined' ? new OffscreenCanvas(width, height) : Object.assign(document.createElement('canvas'), { width, height });
  const g = canvas.getContext('2d');
  g.fillStyle = '#fff';
  g.fillRect(0, 0, width, height);
  const pad = 16;
  const textH = 78;
  const size = Math.max(40, Math.min(width - 2 * pad, height - 2 * pad - textH));
  const modules = 29;
  const cell = Math.floor(size / modules);
  const qr = cell * modules;
  const ox = Math.round((width - qr) / 2);
  const oy = pad;
  const rnd = seeded(`${network.ssid}|${network.security}|${network.version}`);
  g.fillStyle = '#000';
  const finder = (fx, fy) => {
    g.fillRect(ox + fx * cell, oy + fy * cell, 7 * cell, 7 * cell);
    g.fillStyle = '#fff';
    g.fillRect(ox + (fx + 1) * cell, oy + (fy + 1) * cell, 5 * cell, 5 * cell);
    g.fillStyle = '#000';
    g.fillRect(ox + (fx + 2) * cell, oy + (fy + 2) * cell, 3 * cell, 3 * cell);
  };
  for (let y = 0; y < modules; y += 1) {
    for (let x = 0; x < modules; x += 1) {
      const inFinder = (x < 8 && y < 8) || (x >= modules - 8 && y < 8) || (x < 8 && y >= modules - 8);
      if (!inFinder && rnd() < 0.48) g.fillRect(ox + x * cell, oy + y * cell, cell, cell);
    }
  }
  finder(0, 0);
  finder(modules - 7, 0);
  finder(0, modules - 7);
  g.textAlign = 'center';
  g.textBaseline = 'top';
  g.fillStyle = '#000';
  g.font = 'bold 26px sans-serif';
  const ty = oy + qr + 12;
  g.fillText(clip(g, network.name, width - 2 * pad), width / 2, ty);
  g.fillStyle = '#444';
  g.font = '20px sans-serif';
  const label = lang === 'en' ? 'Wi-Fi' : 'WLAN';
  const pw = network.security === 'nopass' ? (lang === 'en' ? 'open' : 'offen') : network.security;
  g.fillText(clip(g, `${label}: ${network.ssid} · ${pw} · Mock`, width - 2 * pad), width / 2, ty + 36);
  if (canvas.convertToBlob) return canvas.convertToBlob({ type: 'image/png' });
  return new Promise((resolve) => canvas.toBlob(resolve, 'image/png'));
}

function clip(g, text, max) {
  let s = String(text);
  while (s.length > 1 && g.measureText(s).width > max) s = `${s.slice(0, -2)}…`;
  return s;
}
