// Pure logic of the section "Fotos" (no DOM, unit tested under node): API paths, focal point from a tap or a key,
// tags, upload checks and error keys, the filter chips and the edit body sent to the server.

/** Base path of the photo API. */
export const BASE = '/api/admin/photo';

export const paths = {
  photos: () => `${BASE}/photos`,
  photo: (id) => `${BASE}/photos/${encodeURIComponent(id)}`,
  rotate: (id) => `${BASE}/photos/${encodeURIComponent(id)}/rotate`,
  preview: (id) => `${BASE}/photos/${encodeURIComponent(id)}/preview.png`,
  albums: () => `${BASE}/albums`,
  tags: () => `${BASE}/tags`,
  settings: () => `${BASE}/settings`,
};

/** Limits of the server (dev.inkboard.photo.web.PhotoJson / PhotoSettings). */
export const LIMITS = { caption: 300, album: 60, tag: 40, tags: 20, uploadMb: [1, 100], megapixels: [1, 200] };

const clamp01 = (v) => Math.min(1, Math.max(0, v));
const round2 = (v) => Math.round(v * 100) / 100;

/** The focal point (0..1, two decimals) of a tap at (clientX, clientY) on an element with the given bounding rect. */
export function focalFromTap(clientX, clientY, rect) {
  if (!rect || !(rect.width > 0) || !(rect.height > 0)) return { x: 0.5, y: 0.5 };
  return { x: round2(clamp01((clientX - rect.left) / rect.width)), y: round2(clamp01((clientY - rect.top) / rect.height)) };
}

/**
 * The focal point after a key on the picker: arrows move by 5 % (10 % with Shift), Home/End jump to the left/right
 * edge, PageUp/PageDown to the top/bottom. Returns null for other keys.
 */
export function focalFromKey(focal, key, shift = false) {
  const step = shift ? 0.1 : 0.05;
  const moves = {
    ArrowLeft: [-step, 0], ArrowRight: [step, 0], ArrowUp: [0, -step], ArrowDown: [0, step],
  };
  if (moves[key]) return { x: round2(clamp01(focal.x + moves[key][0])), y: round2(clamp01(focal.y + moves[key][1])) };
  if (key === 'Home') return { x: 0, y: focal.y };
  if (key === 'End') return { x: 1, y: focal.y };
  if (key === 'PageUp') return { x: focal.x, y: 0 };
  if (key === 'PageDown') return { x: focal.x, y: 1 };
  return null;
}

/**
 * The focal point after turning the picture clockwise by `degrees` (90, 180, 270), as the server turns it
 * (dev.inkboard.photo.image.QuarterTurn#focal).
 */
export function turnFocal(focal, degrees) {
  const { x, y } = focal;
  if (degrees === 90) return { x: round2(1 - y), y: round2(x) };
  if (degrees === 180) return { x: round2(1 - x), y: round2(1 - y) };
  if (degrees === 270) return { x: round2(y), y: round2(1 - x) };
  return { x, y };
}

/** A tag as the server stores it: trimmed, inner whitespace collapsed, lower case ('' if nothing is left). */
export function normalizeTag(text) {
  return String(text ?? '').trim().replace(/\s+/g, ' ').toLowerCase();
}

/** "Urlaub, Meer , urlaub" -> ['urlaub', 'meer'] (the server normalizes the same way and has the last word). */
export function parseTags(text) {
  const tags = [];
  for (const part of String(text ?? '').split(',')) {
    const tag = normalizeTag(part);
    if (tag && !tags.includes(tag)) tags.push(tag);
  }
  return tags;
}

/** Codes of the photo API that have their own message (photos.upload.error.<code>). */
export const UPLOAD_ERRORS = ['heic_unsupported', 'unsupported_format', 'too_many_pixels', 'too_many_scans',
  'corrupt_image', 'empty_upload', 'too_large', 'busy'];

/** The message key of a refused upload, or null (then the generic error text of the kind is shown). */
export function uploadErrorKey(code) {
  return UPLOAD_ERRORS.includes(code) ? `photos.upload.error.${code}` : null;
}

/**
 * Whether a file is larger than the upload limit (`maxUploadMb` MiB, as the server counts). Checked before sending:
 * the server answers an oversized upload with 413 and closes the connection before reading the body, which browsers
 * that are still sending often report as a network failure instead of the 413.
 */
export function tooLarge(file, maxUploadMb) {
  return !!file && Number.isFinite(maxUploadMb) && maxUploadMb > 0 && file.size > maxUploadMb * 1024 * 1024;
}

/**
 * Whether a file is worth sending: any image (the server accepts only JPEG, decided from the content, and explains
 * a refusal of PNG, WebP or HEIC), or a file without a type whose name looks like a photo.
 */
export function looksLikeImage(file) {
  return !!file && (/^image\//.test(file.type || '') || /\.(jpe?g|jfif|heic|heif)$/i.test(file.name || ''));
}

/** Most attempts of one upload while the server's single processing slot is busy (503 busy). */
export const MAX_ATTEMPTS = 5;

/** Whether a failed upload is sent again by itself: the server was busy with another photo. */
export function retryable(error, attempt) {
  return !!error && error.code === 'busy' && attempt < MAX_ATTEMPTS;
}

/** Whether the user may send a failed upload again by hand (network trouble or a busy server, not a refusal). */
export function retryableByHand(error) {
  return !!error && (error.kind === 'network' || error.code === 'busy' || error.kind === 'server'
    || error.kind === 'starting' || error.kind === 'database_unavailable' || error.kind === 'database_timeout');
}

/** Seconds to wait before the next attempt: the server's Retry-After (1..10 s), else 2 s. */
export function retryDelay(error) {
  const s = Number.parseInt(error?.retryAfter, 10);
  return Math.min(10, Math.max(1, Number.isFinite(s) ? s : 2));
}

/** Waits `ms`, or less when the signal aborts. */
export function sleep(ms, signal) {
  return new Promise((resolve) => {
    const t = setTimeout(resolve, ms);
    signal?.addEventListener('abort', () => {
      clearTimeout(t);
      resolve();
    }, { once: true });
  });
}

/**
 * Runs `run` again while the server answers 503 busy (its single photo slot is taken, e.g. by an upload), waiting
 * as told by Retry-After, at most MAX_ATTEMPTS times. Other errors, the last busy answer and an abort are thrown.
 */
export async function retryWhileBusy(run, o = {}) {
  const wait = o.sleep ?? sleep;
  for (let attempt = 1; ; attempt += 1) {
    if (o.signal?.aborted) throw new DOMException('aborted', 'AbortError');
    try {
      return await run();
    } catch (err) {
      if (!retryable(err, attempt) || o.signal?.aborted) throw err;
      await wait(retryDelay(err) * 1000, o.signal);
    }
  }
}

/**
 * The rectangle in which a picture of `width` x `height` is drawn inside a box with `object-fit: contain`
 * (letterboxed and centered). Without a size the box itself.
 */
export function containRect(rect, width, height) {
  if (!rect || !(width > 0) || !(height > 0) || !(rect.width > 0) || !(rect.height > 0)) return rect;
  const scale = Math.min(rect.width / width, rect.height / height);
  const w = width * scale;
  const hgt = height * scale;
  return { left: rect.left + (rect.width - w) / 2, top: rect.top + (rect.height - hgt) / 2, width: w, height: hgt };
}

/** Query of the preview of a photo in a widget of w x h grid cells on a target. */
export function previewQuery(o = {}) {
  const q = { w: String(o.w || 12), h: String(o.h || 8) };
  for (const key of ['targetId', 'fit', 'locale']) if (o[key]) q[key] = String(o[key]);
  return q;
}

/** Ids compared as strings: the persons API sends "1", a photo's persons are numbers (1). */
export const sameId = (a, b) => String(a) === String(b);

/** Whether a photo lists the person. */
export function hasPerson(photo, personId) {
  return (photo?.persons ?? []).some((id) => sameId(id, personId));
}

/** A person id as the server wants it in `persons`: a number when it looks like one (the mock uses 'p1'). */
export function toServerPersonId(id) {
  return /^\d+$/.test(String(id)) ? Number(id) : String(id);
}

/** The filter chip values: 'all', 'album:<name>', 'person:<id>', 'hidden'. */
export function filterOptions(photos, persons) {
  const albums = [...new Set(photos.map((p) => p.album).filter(Boolean))].sort((a, b) => a.localeCompare(b));
  const people = persons.filter((person) => photos.some((p) => hasPerson(p, person.id)));
  return {
    albums: albums.map((name) => ({ value: `album:${name}`, name, count: photos.filter((p) => p.album === name).length })),
    persons: people.map((person) => ({ value: `person:${person.id}`, person, count: photos.filter((p) => hasPerson(p, person.id)).length })),
    hidden: photos.filter((p) => !p.enabled).length,
  };
}

/** Whether a photo passes the filter. */
export function matchesFilter(photo, filter) {
  if (!filter || filter === 'all') return true;
  if (filter === 'hidden') return !photo.enabled;
  if (filter.startsWith('album:')) return photo.album === filter.slice(6);
  if (filter.startsWith('person:')) return hasPerson(photo, filter.slice(7));
  return true;
}

/** A filter that still exists for these photos, else 'all' (an album that was renamed, the last hidden photo shown). */
export function validFilter(filter, photos, persons) {
  if (!filter || filter === 'all') return 'all';
  const o = filterOptions(photos, persons);
  if (filter === 'hidden') return o.hidden ? 'hidden' : 'all';
  if (o.albums.some((a) => a.value === filter) || o.persons.some((p) => p.value === filter)) return filter;
  return 'all';
}

/**
 * The edit of a photo as the server wants it (PUT /photos/{id}). `values` are the form's values: caption, takenOn
 * ('YYYY-MM-DD' or ''), album, tags (comma separated), persons (comma separated ids), enabled ('true'|'false').
 */
export function toServerEdit(version, values, focal) {
  return {
    version,
    caption: String(values.caption ?? '').trim(),
    takenOn: values.takenOn ? values.takenOn : null,
    album: String(values.album ?? '').trim(),
    tags: parseTags(values.tags),
    persons: String(values.persons ?? '').split(',').filter(Boolean).map(toServerPersonId),
    enabled: values.enabled === true || values.enabled === 'true',
    focal: { x: focal.x, y: focal.y },
  };
}

/** Megabytes with one decimal at most (for "2,4 MB"). */
export function megabytes(bytes) {
  return Math.round((Number(bytes) || 0) / 1024 / 1024 * 10) / 10;
}
