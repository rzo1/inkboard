// Einstellungen › Über: logo, version, installed modules, runtime, the data attributions, and the license texts that
// ship with the application (GET /api/admin/about, GET /api/admin/about/licenses/{id}; THIRD_PARTY.md, LICENSE,
// NOTICE), shown as plain text inside the app so they work offline and over plain HTTP.

import { h, group, list, loadInto, hasKey, fetchRaw } from '../../components/index.js';
import { LOGO } from '../../core/dom.js';
import { LICENSE_DOCUMENTS } from './model.js';

/** '#/settings/about' */
export async function aboutPage(ctx) {
  const body = ctx.page({ title: ctx.t('settings.about.title') });
  await loadInto(body, () => ctx.api.request('GET', '/api/admin/about', { signal: ctx.signal }), (about) => {
    const licenses = LICENSE_DOCUMENTS.filter((id) => (about.licenses ?? LICENSE_DOCUMENTS).includes(id));
    body.append(
      h('div', { class: 'settings-about-head' },
        h('img', { class: 'settings-logo', src: LOGO, alt: ctx.t('settings.about.logoAlt'), width: 88, height: 88 }),
        h('p', { class: 'settings-about-name', text: 'Inkboard' }),
        h('p', { class: 'settings-about-tagline ui-muted', text: ctx.t('settings.about.tagline') })),
      group({
        title: ctx.t('settings.about.app'),
        id: 'settings-about-app',
        children: list([
          { title: ctx.t('settings.about.version'), value: about.version ?? '–', attrs: { id: 'settings-version' } },
          { title: ctx.t('settings.about.modules'), sub: (about.modules ?? []).map((m) => (hasKey(`settings.about.module.${m}`) ? ctx.t(`settings.about.module.${m}`) : m)).join(', ') || '–' },
          { title: ctx.t('settings.about.java'), value: about.java ?? '–' },
          about.server ? { title: ctx.t('settings.about.server'), sub: about.server } : null,
        ]),
      }),
      group({
        title: ctx.t('settings.about.licenses'),
        id: 'settings-about-licenses',
        footer: ctx.t('settings.about.licensesFoot'),
        children: list(licenses.map((id) => ({
          title: ctx.t(`settings.about.doc.${id}`), sub: ctx.t(`settings.about.docSub.${id}`),
          icon: { name: id === 'third-party' ? 'journal-text' : 'file-earmark', tone: 'gray' },
          href: ctx.href('settings', 'about', 'licenses', id),
          attrs: { dataset: { doc: id } },
        })), { lead: true }),
      }),
      group({
        title: ctx.t('settings.about.attributions'),
        id: 'settings-about-data',
        children: h('ul', { class: 'settings-attributions' },
          ['dwd', 'efa', 'db'].map((k) => h('li', { text: ctx.t(`settings.about.attribution.${k}`) }))),
      }),
    );
  }, { signal: ctx.signal, rows: 4 });
}

/** '#/settings/about/licenses/:doc' */
export async function licensePage(ctx) {
  const id = ctx.params.doc;
  const known = LICENSE_DOCUMENTS.includes(id);
  const body = ctx.page({
    title: known ? ctx.t(`settings.about.doc.${id}`) : ctx.t('common.notFound.title'),
    back: { href: ctx.href('settings', 'about'), label: ctx.t('settings.about.title') },
  });
  if (!known) {
    body.append(h('p', { class: 'ui-muted', text: ctx.t('common.notFound.text') }));
    return;
  }
  await loadInto(body, async () => (await fetchRaw(ctx, 'GET', `/api/admin/about/licenses/${encodeURIComponent(id)}`, { accept: 'text/plain', signal: ctx.signal })).text(),
    (text) => body.append(h('pre', { class: 'settings-license ui-mono', tabindex: '0', 'aria-label': ctx.t(`settings.about.doc.${id}`), text })),
    { signal: ctx.signal, rows: 8 });
}
