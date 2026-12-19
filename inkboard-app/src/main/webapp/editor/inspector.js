// Inspector: geometry fields (keyboard alternative to drag/resize), generic config form, per-widget preview.

import { h, render, uid, debounce } from '../lib/dom.js';
import { renderConfigForm } from '../lib/forms.js';
import { errorMessageKey } from '../lib/api.js';

/**
 * @param {HTMLElement} container
 * @param {object} o
 * @param {object} o.i18n
 * @param {object} o.api
 * @param {() => object} o.getTarget
 * @param {(cid) => object} o.getWidget
 * @param {(typeId) => object} o.getType
 * @param {() => object[]} o.getPersons
 * @param {() => object} o.getSpec
 * @param {(cid, config) => void} o.onConfig
 * @param {(cid, rect) => boolean} o.onGeometry returns false if the rect is not possible
 * @param {(cid) => void} o.onRemove
 */
export function createInspector(container, o) {
  const t = o.i18n.t;
  let cid = null;
  let form = null;
  let previewUrl = null;
  let previewAbort = null;
  let previewImg = null;
  let previewStatus = null;
  let geoInputs = {};

  const refreshPreview = debounce(async () => {
    const w = cid ? o.getWidget(cid) : null;
    if (!w || !previewImg) return;
    if (previewAbort) previewAbort.abort();
    previewAbort = new AbortController();
    previewStatus.textContent = t('preview.loading');
    try {
      const url = await o.api.widgetPreview(o.getTarget().id, w, { signal: previewAbort.signal });
      if (previewUrl) URL.revokeObjectURL(previewUrl);
      previewUrl = url;
      previewImg.src = url;
      previewImg.hidden = false;
      previewStatus.textContent = '';
    } catch (e) {
      if (e.name === 'AbortError') return;
      previewImg.hidden = true;
      previewStatus.textContent = e.kind === 'validation' ? t('preview.invalidConfig') : t(errorMessageKey(e));
    }
  }, 600);

  function show(newCid) {
    cid = newCid;
    form = null;
    const w = cid ? o.getWidget(cid) : null;
    if (!w) {
      render(container, h('p', { class: 'muted', text: t('inspector.empty') }));
      return;
    }
    const type = o.getType(w.type);
    const spec = o.getSpec();
    const name = type ? o.i18n.pick(type.name) : t('grid.unknownType', { type: w.type });
    const gid = uid('geo');
    geoInputs = {};
    const geoInput = (key, label, min, max) =>
      h(
        'div',
        { class: 'geo-field' },
        h('label', { for: `${gid}-${key}`, text: label }),
        (geoInputs[key] = h('input', {
          id: `${gid}-${key}`,
          type: 'number',
          inputmode: 'numeric',
          min,
          max,
          step: 1,
          value: key === 'x' || key === 'y' ? w[key] + 1 : w[key],
          onchange: (e) => {
            const v = Math.round(Number(e.target.value));
            const cur = o.getWidget(cid);
            const rect = { x: cur.x, y: cur.y, w: cur.w, h: cur.h };
            rect[key] = key === 'x' || key === 'y' ? v - 1 : v;
            if (!Number.isFinite(v) || !o.onGeometry(cid, rect)) {
              e.target.value = key === 'x' || key === 'y' ? cur[key] + 1 : cur[key];
              geoError.textContent = t('inspector.geometryBlocked');
              geoError.hidden = false;
            } else {
              geoError.hidden = true;
              refreshPreview();
            }
          },
        })),
      );
    const geoError = h('p', { class: 'field-error', role: 'alert', hidden: true });
    const min = type?.minSize ?? { w: 1, h: 1 };
    const geometry = h(
      'fieldset',
      { class: 'geometry' },
      h('legend', { text: t('inspector.geometry') }),
      h(
        'div',
        { class: 'geo-grid' },
        geoInput('x', t('inspector.column'), 1, spec.columns),
        geoInput('y', t('inspector.row'), 1, spec.rows),
        geoInput('w', t('inspector.width'), min.w, spec.columns),
        geoInput('h', t('inspector.height'), min.h, spec.rows),
      ),
      h('p', { class: 'field-help', text: t('inspector.minSize', { w: min.w, h: min.h }) }),
      geoError,
    );

    const formBox = h('div', { class: 'config-box' });
    previewImg = h('img', { class: 'widget-preview-img', alt: t('preview.widgetAlt', { name }), hidden: true });
    previewStatus = h('p', { class: 'muted small', role: 'status' });
    const preview = h('div', { class: 'widget-preview' }, h('h3', { text: t('preview.widgetHeading') }), previewImg, previewStatus);

    render(
      container,
      h('p', { class: 'inspector-type' }, h('strong', { text: name }), type ? h('span', { class: 'muted', text: ` (${type.id})` }) : null),
      type ? null : h('p', { class: 'field-error', text: t('inspector.unknownTypeHelp') }),
      geometry,
      type ? h('h3', { text: t('inspector.settings') }) : null,
      formBox,
      type ? preview : null,
      h('button', { type: 'button', class: 'btn btn-danger', text: t('grid.removeNamed', { name }), onclick: () => o.onRemove(cid) }),
    );
    if (type) {
      form = renderConfigForm(formBox, {
        schema: type.configSchema,
        values: w.config,
        persons: o.getPersons(),
        i18n: o.i18n,
        onChange: (values) => {
          o.onConfig(cid, values);
          refreshPreview();
        },
      });
      refreshPreview();
      refreshPreview.flush();
    }
  }

  return {
    show,
    get cid() {
      return cid;
    },
    /** Validates the open form; returns true if valid (or nothing open). */
    validate(opts) {
      return form ? form.validate(opts) : true;
    },
    refreshPreview,
    /** Updates the geometry inputs after a drag/resize in the grid. */
    syncGeometry() {
      const w = cid ? o.getWidget(cid) : null;
      if (!w) return;
      for (const [key, input] of Object.entries(geoInputs)) {
        if (document.activeElement === input) continue;
        input.value = key === 'x' || key === 'y' ? w[key] + 1 : w[key];
      }
    },
    focus() {
      container.closest('section')?.focus();
    },
  };
}
