// Pure logic of the photo section (no DOM): focal point from a tap, tag parsing, upload error keys, preview URL.

/** The focal point (0..1, two decimals) of a tap at (clientX, clientY) on an element with the given bounding rect. */
export function focalFromTap(clientX, clientY, rect) {
  const clamp = (value) => Math.min(1, Math.max(0, value));
  const round = (value) => Math.round(value * 100) / 100;
  if (!rect || rect.width <= 0 || rect.height <= 0) {
    return {x: 0.5, y: 0.5};
  }
  return {x: round(clamp((clientX - rect.left) / rect.width)), y: round(clamp((clientY - rect.top) / rect.height))};
}

/** "Urlaub, Meer , urlaub" → ['urlaub', 'meer'] (the server normalizes the same way and has the last word). */
export function parseTags(text) {
  const tags = [];
  for (const part of String(text || '').split(',')) {
    const tag = part.trim().replace(/\s+/g, ' ').toLowerCase();
    if (tag && !tags.includes(tag)) {
      tags.push(tag);
    }
  }
  return tags;
}

/** The message key of a refused upload: photos.upload.<code> for the codes of the photo API, else null. */
export function uploadErrorKey(code) {
  const known = ['heic_unsupported', 'unsupported_format', 'too_many_pixels', 'too_many_scans',
    'corrupt_image', 'empty_upload', 'too_large', 'busy'];
  return known.includes(code) ? 'photos.upload.' + code : null;
}

/**
 * Whether a file is larger than the upload limit ({@code maxUploadMb} MiB, as the server counts). Checked before
 * sending: the server answers an oversized upload with 413 and closes the connection before reading the body, which
 * browsers that are still sending often report as a network failure instead of the 413.
 */
export function tooLarge(file, maxUploadMb) {
  return !!file && Number.isFinite(maxUploadMb) && maxUploadMb > 0 && file.size > maxUploadMb * 1024 * 1024;
}

/** Whether a failed upload may be sent again: the server's single processing slot was busy. */
export function retryableUpload(error, attempt) {
  return !!error && error.code === 'busy' && attempt < 5;
}

/**
 * Whether a file is worth sending: any image (the server accepts only JPEG, decided from the content, and explains
 * a refusal of PNG, WebP or HEIC), or a file without a type whose name looks like a photo.
 */
export function looksLikeImage(file) {
  return !!file && (/^image\//.test(file.type || '') || /\.(jpe?g|jfif|heic|heif)$/i.test(file.name || ''));
}

/** The preview URL of a photo for a widget of w x h grid cells, optionally on a target. */
export function previewPath(photoId, options = {}) {
  const query = new URLSearchParams();
  query.set('w', String(options.w || 12));
  query.set('h', String(options.h || 8));
  for (const key of ['targetId', 'fit', 'dither', 'contrast', 'captionStyle']) {
    if (options[key]) {
      query.set(key, options[key]);
    }
  }
  return `/admin/photo/photos/${encodeURIComponent(photoId)}/preview.png?${query}`;
}

/**
 * Whether a photo lists the person: the persons API sends ids as strings ("1"), a photo's persons are numbers (1),
 * so they are compared as strings.
 */
export function hasPerson(photo, personId) {
  return ((photo && photo.persons) || []).some((id) => String(id) === String(personId));
}

/** The persons of a photo, in the photo's order, that exist in {@code persons} (persons API objects). */
export function photoPersons(photo, persons) {
  return ((photo && photo.persons) || []).map((id) => (persons || []).find((p) => String(p.id) === String(id)))
    .filter(Boolean);
}
