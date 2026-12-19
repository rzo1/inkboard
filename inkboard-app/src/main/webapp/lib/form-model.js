// ConfigSchema -> form model, defaults, coercion and validation. Pure (no DOM), tested.
// Schema format: the SPI's ConfigSchema (dev.inkboard.spi.config) as the server sends it.

import { pickLocalized } from './i18n.js';

export const FIELD_TYPES = ['text', 'number', 'boolean', 'select', 'multi-select', 'person', 'multi-person'];

const CONTROL = {
  text: 'text',
  number: 'number',
  boolean: 'checkbox',
  select: 'select',
  'multi-select': 'checkbox-group',
  person: 'person-select',
  'multi-person': 'person-checkbox-group',
};

/** Value of the "shared / household" choice in a multi-person field with allowShared. */
export const SHARED = 'shared';

/** Persons as offered in pickers: active ones by sortOrder, plus selected inactive or unknown ids. */
export function personOptions(persons, selectedIds = []) {
  const list = (persons || []).slice().sort((a, b) => a.sortOrder - b.sortOrder || a.name.localeCompare(b.name));
  const byId = new Map(list.map((p) => [p.id, p]));
  const selected = new Set(selectedIds.filter((v) => v !== null && v !== undefined));
  const opts = [];
  for (const p of list) {
    if (p.active || selected.has(p.id)) {
      opts.push({ value: p.id, label: p.name, shortLabel: p.shortLabel, marker: p.marker, inactive: !p.active, unknown: false });
    }
  }
  for (const id of selected) {
    if (!byId.has(id)) opts.push({ value: id, label: null, shortLabel: '?', marker: null, inactive: false, unknown: true });
  }
  return opts;
}

/**
 * Builds the view model for a schema.
 * @param {{fields: object[]}} schema
 * @param {{lang?: string, persons?: object[], values?: object}} ctx
 */
export function schemaToFormModel(schema, ctx = {}) {
  const lang = ctx.lang ?? 'de';
  const values = ctx.values ?? {};
  const fields = [];
  for (const f of schema?.fields ?? []) {
    if (!f || typeof f.key !== 'string') continue;
    const known = FIELD_TYPES.includes(f.type);
    const base = {
      key: f.key,
      type: f.type,
      control: known ? CONTROL[f.type] : 'readonly',
      label: pickLocalized(f.label, lang) || f.key,
      help: f.help ? pickLocalized(f.help, lang) : '',
      placeholder: f.placeholder ? pickLocalized(f.placeholder, lang) : '',
      required: !!f.required,
      default: f.default,
    };
    if (f.type === 'text') {
      Object.assign(base, { minLength: f.minLength, maxLength: f.maxLength, multiline: !!f.multiline });
    } else if (f.type === 'number') {
      Object.assign(base, { min: f.min, max: f.max, step: f.step ?? (f.integer ? 1 : 'any'), integer: !!f.integer });
    } else if (f.type === 'select' || f.type === 'multi-select') {
      base.options = (f.options || []).map((o) => ({ value: String(o.value), label: pickLocalized(o.label, lang) || String(o.value) }));
      if (f.type === 'multi-select') Object.assign(base, { minItems: f.minItems, maxItems: f.maxItems });
    } else if (f.type === 'person') {
      const v = values[f.key];
      base.allowShared = f.allowShared !== false;
      base.options = personOptions(ctx.persons, v === undefined || v === null ? [] : [String(v)]);
    } else if (f.type === 'multi-person') {
      const v = Array.isArray(values[f.key]) ? values[f.key].map(String) : [];
      base.allowShared = f.allowShared === true;
      // "shared / household" is one more choice of fields that allow it (value "shared"), listed first
      base.options = personOptions(ctx.persons, v.filter((x) => !(base.allowShared && x === SHARED)));
      if (base.allowShared) base.options.unshift({ value: SHARED, label: null, shortLabel: '⌂', marker: null, inactive: false, unknown: false, shared: true });
      base.emptyMeans = f.emptyMeans === 'none' ? 'none' : 'all';
      Object.assign(base, { minItems: f.minItems, maxItems: f.maxItems });
    }
    fields.push(base);
  }
  return { fields };
}

/** Default value of a field (schema default, else a neutral value for the type). */
export function fieldDefault(f) {
  if (f.default !== undefined) return clone(f.default);
  switch (f.type) {
    case 'text':
      return '';
    case 'number':
      return null;
    case 'boolean':
      return false;
    case 'select':
      return f.required && f.options?.length ? String(f.options[0].value) : null;
    case 'multi-select':
    case 'multi-person':
      return [];
    case 'person':
      return null;
    default:
      return null;
  }
}

/** Default config for a schema. */
export function defaultValues(schema) {
  const out = {};
  for (const f of schema?.fields ?? []) if (f && f.key) out[f.key] = fieldDefault(f);
  return out;
}

/** Fills missing keys with defaults; keeps unknown keys (forward compatible). */
export function mergeWithDefaults(schema, config) {
  const out = { ...(config || {}) };
  for (const f of schema?.fields ?? []) {
    if (f && f.key && !(f.key in out)) out[f.key] = fieldDefault(f);
  }
  return out;
}

/** Converts a raw control value (string / boolean / string[]) into the config value. */
export function coerceValue(field, raw) {
  switch (field.type) {
    case 'number': {
      if (raw === '' || raw === null || raw === undefined) return null;
      const n = typeof raw === 'number' ? raw : Number(String(raw).replace(',', '.'));
      return Number.isFinite(n) ? n : NaN;
    }
    case 'boolean':
      return raw === true || raw === 'true' || raw === 'on';
    case 'select':
      // a select's value is always one of its option values (ConfigSchema rule); the server rejects
      // null. "" is a real value when it is an option (photo.daily album "all albums", wifi.qr network "none").
      if (raw === null || raw === undefined) return null;
      if (raw === '' && !(field.options || []).some((o) => String(o.value) === '')) return null;
      return String(raw);
    case 'person':
      return raw === '' || raw === null || raw === undefined ? null : String(raw);
    case 'multi-select':
    case 'multi-person':
      return Array.isArray(raw) ? raw.map(String) : [];
    case 'text':
      return raw === null || raw === undefined ? '' : String(raw);
    default:
      return raw;
  }
}

/**
 * Validates a config against a schema.
 * @returns {{valid: boolean, errors: Object<string, {code: string, params?: object}>}}
 * Error codes (i18n keys `form.error.<code>`): required, notANumber, notInteger, min, max, minLength, maxLength,
 * invalidOption, minItems, maxItems, unknownPerson, inactivePerson (warning only, not an error), sharedNotAllowed.
 */
export function validateValues(schema, values, ctx = {}) {
  const errors = {};
  const personIds = ctx.persons ? new Set(ctx.persons.map((p) => p.id)) : null;
  for (const f of schema?.fields ?? []) {
    if (!f || !f.key || !FIELD_TYPES.includes(f.type)) continue;
    const v = values ? values[f.key] : undefined;
    const err = validateField(f, v, personIds);
    if (err) errors[f.key] = err;
  }
  return { valid: Object.keys(errors).length === 0, errors };
}

function validateField(f, v, personIds) {
  const empty = v === undefined || v === null || v === '' || (Array.isArray(v) && v.length === 0);
  switch (f.type) {
    case 'text': {
      if (empty) return f.required ? { code: 'required' } : null;
      if (typeof v !== 'string') return { code: 'required' };
      if (f.required && v.trim() === '') return { code: 'required' };
      if (f.minLength != null && v.length < f.minLength) return { code: 'minLength', params: { min: f.minLength } };
      if (f.maxLength != null && v.length > f.maxLength) return { code: 'maxLength', params: { max: f.maxLength } };
      return null;
    }
    case 'number': {
      if (empty) return f.required ? { code: 'required' } : null;
      if (typeof v !== 'number' || !Number.isFinite(v)) return { code: 'notANumber' };
      if (f.integer && !Number.isInteger(v)) return { code: 'notInteger' };
      if (f.min != null && v < f.min) return { code: 'min', params: { min: f.min } };
      if (f.max != null && v > f.max) return { code: 'max', params: { max: f.max } };
      return null;
    }
    case 'boolean':
      return null;
    case 'select': {
      if (empty) return f.required ? { code: 'required' } : null;
      const allowed = (f.options || []).map((o) => String(o.value));
      return allowed.includes(String(v)) ? null : { code: 'invalidOption' };
    }
    case 'multi-select': {
      const arr = Array.isArray(v) ? v : [];
      if (arr.length === 0 && f.required) return { code: 'required' };
      const allowed = new Set((f.options || []).map((o) => String(o.value)));
      if (arr.some((x) => !allowed.has(String(x)))) return { code: 'invalidOption' };
      return countError(f, arr);
    }
    case 'person': {
      if (empty) {
        if (f.required && f.allowShared === false) return { code: 'required' };
        return null;
      }
      if (personIds && !personIds.has(String(v))) return { code: 'unknownPerson' };
      return null;
    }
    case 'multi-person': {
      const arr = Array.isArray(v) ? v.map(String) : [];
      if (arr.length === 0 && f.required) return { code: 'required' };
      if (personIds && arr.some((x) => !personIds.has(x) && !(f.allowShared === true && x === SHARED))) return { code: 'unknownPerson' };
      return countError(f, arr);
    }
    default:
      return null;
  }
}

function countError(f, arr) {
  if (f.minItems != null && arr.length > 0 && arr.length < f.minItems) return { code: 'minItems', params: { min: f.minItems } };
  if (f.maxItems != null && arr.length > f.maxItems) return { code: 'maxItems', params: { max: f.maxItems } };
  return null;
}

/** CSS gray for a marker tone 0 (black) … 15 (white), in 16 levels. */
export function toneToGray(tone, levels = 16) {
  const t = Math.max(0, Math.min(levels - 1, Math.round(Number(tone) || 0)));
  const v = Math.round((t * 255) / (levels - 1));
  return `rgb(${v}, ${v}, ${v})`;
}

/** Readable text color on a marker tone. */
export function toneTextColor(tone) {
  return Number(tone) >= 8 ? '#000' : '#fff';
}

function clone(v) {
  return v === undefined ? undefined : JSON.parse(JSON.stringify(v));
}
