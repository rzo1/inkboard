// '#/photos/limits': the upload limits (largest file, most megapixels) of the photo module. AUDIT S2 moves them to
// Einstellungen → Erweitert; until that section shows them, they stay reachable from the photo grid's hint line.

import { h, group, field, saveBar, loadInto } from '../../components/index.js';
import { paths, LIMITS } from './model.js';

// min, max and step of the number inputs are the checks (whole numbers in the server's ranges)

export async function renderLimits(ctx) {
  const body = ctx.page({ title: ctx.t('photos.limits.title') });
  await loadInto(body, () => ctx.api.request('GET', paths.settings(), { signal: ctx.signal }), (settings) => {
    const [mbMin, mbMax] = LIMITS.uploadMb;
    const [mpMin, mpMax] = LIMITS.megapixels;
    const mb = field({ name: 'maxUploadMb', label: ctx.t('photos.limits.maxUploadMb'), type: 'number', required: true,
      value: settings.maxUploadMb, hint: ctx.t('photos.limits.maxUploadMbHint', { min: mbMin, max: mbMax }),
      attrs: { min: String(mbMin), max: String(mbMax), step: '1', inputmode: 'numeric' } });
    const mp = field({ name: 'maxMegapixels', label: ctx.t('photos.limits.maxMegapixels'), type: 'number', required: true,
      value: settings.maxMegapixels, hint: ctx.t('photos.limits.maxMegapixelsHint', { min: mpMin, max: mpMax }),
      attrs: { min: String(mpMin), max: String(mpMax), step: '1', inputmode: 'numeric' } });
    const form = h('form', { class: 'photos-limits', novalidate: true, 'aria-label': ctx.t('photos.limits.title') },
      group({ children: h('div', { class: 'photos-card' }, mb, mp), footer: ctx.t('photos.limits.footer') }));
    body.append(form);
    saveBar({
      form, ctx,
      onSave: async () => {
        const saved = await ctx.api.request('PUT', paths.settings(), {
          body: { maxUploadMb: Number(mb.control.value), maxMegapixels: Number(mp.control.value) },
        });
        mb.control.value = String(saved.maxUploadMb);
        mp.control.value = String(saved.maxMegapixels);
      },
    });
  }, { signal: ctx.signal, rows: 2 });
}
