// S4 devices: list rows -> device detail with status, pages & schedule (playlist windows as chips, a window sheet on
// the same playlist API as the editor's Playlist tab), display, refresh, Kindle setup, advanced, danger zone.

import { html, icon, setHtml, sheet, toast, confirmDialog, saveBar, fmtAgo, fmtDate } from '../ui.js';

const DAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];

export function statusChip(t, d) {
  const cls = { ONLINE: 'is-ok', LATE: 'is-warn', OFFLINE: 'is-bad', NEVER_SEEN: '' }[d.status] ?? '';
  return html`<span class="nx-chip-status ${cls}"><span class="nx-dot ${cls}" aria-hidden="true"></span>${t('status.' + d.status)}</span>`;
}
export function batteryIcon(d) {
  if (d.charging) return icon('battery-charging');
  return icon(d.battery >= 60 ? 'battery-full' : d.battery >= 25 ? 'battery-half' : 'battery');
}

export async function renderDevices(c) {
  const { t, x, view } = c;
  const devices = await x('GET', '/devices');
  c.setBar({ title: t('nav.targets'), actions: html`<button type="button" class="btn btn-plain nx-iconbtn" id="dev-add" aria-label="${t('targets.create')}" title="${t('targets.create')}">${icon('plus-lg')}</button>` });
  const byId = new Map(devices.map((d) => [d.id, d]));
  setHtml(view, html`<h1 class="nx-large-title" tabindex="-1">${t('nav.targets')}</h1>
    <section class="nx-group"><ul class="nx-list nx-has-lead">${c.targets.map((tg) => {
      const d = byId.get(tg.id);
      return html`<li><a class="nx-row" href="#/devices/${tg.id}">
        <span class="nx-lead ${d?.warnings.length ? 'is-orange' : ''}">${icon('tablet')}</span>
        <span class="nx-row-main"><span class="nx-row-title">${tg.name}</span>
          <span class="nx-row-sub d-flex flex-wrap gap-2 align-items-center mt-1">${d ? html`${statusChip(t, d)}<span>${batteryIcon(d)} ${d.battery} %</span><span>${fmtAgo(c.lang, new Date(d.lastSeen), c.now)}</span>` : statusChip(t, { status: 'NEVER_SEEN' })}</span>
          ${d?.warnings.length ? html`<span class="d-flex flex-wrap gap-2 mt-1">${d.warnings.map((w) => html`<span class="nx-chip-status is-warn">${icon('exclamation-triangle-fill')}${t('status.' + w)}</span>`)}</span>` : ''}
        </span>${icon('chevron-right', 'nx-chev')}</a></li>`;
    })}</ul>
    <p class="nx-group-foot">${t('nx.dev.listFoot')}</p></section>`);
  document.getElementById('dev-add').addEventListener('click', () => sheet({
    t, title: t('targets.create'),
    body: html`<div><label class="form-label" for="nd-name">${t('targets.name')}</label><input class="form-control" id="nd-name" name="name" placeholder="${t('nx.dev.namePh')}" required></div>
      <p class="nx-muted nx-small mb-0">${t('nx.dev.createHint')}</p>`,
    actions: [{ label: t('targets.createSubmit'), kind: 'btn-primary', submit: true, run: () => toast(t('nx.proto.notWired')) }],
  }));
  return null;
}

function windowLabel(t, lang, w) {
  const d = w.days ?? [];
  const short = (code) => fmtDate(lang, new Date(Date.UTC(2026, 0, 5 + DAYS.indexOf(code), 12)), { weekday: 'short' }).replace('.', '');
  let days;
  if (d.length === 7 || d.length === 0) days = t('nx.dev.daily');
  else if (d.join() === 'MON,TUE,WED,THU,FRI') days = `${short('MON')}–${short('FRI')}`;
  else if (d.join() === 'SAT,SUN') days = `${short('SAT')}–${short('SUN')}`;
  else days = d.map(short).join(', ');
  return `${days} ${w.start}–${w.end}`;
}

function sparkline(values) {
  const w = 280;
  const h = 56;
  const min = Math.min(...values) - 5;
  const max = Math.max(...values) + 5;
  const pts = values.map((v, i) => [(i / (values.length - 1)) * (w - 8) + 4, h - 4 - ((v - min) / (max - min)) * (h - 8)]);
  const d = pts.map((p, i) => `${i ? 'L' : 'M'}${p[0].toFixed(1)} ${p[1].toFixed(1)}`).join(' ');
  return html`<svg class="nx-spark" viewBox="0 0 ${w} ${h}" preserveAspectRatio="none" aria-hidden="true"><path class="nx-spark-area" d="${d} L${w - 4} ${h} L4 ${h} Z"></path><path d="${d}"></path></svg>`;
}

export async function renderDevice(c) {
  const { t, x, view, api } = c;
  const id = c.match[1];
  const tg = c.targets.find((tt) => tt.id === id);
  const d = (await x('GET', '/devices')).find((dd) => dd.id === id);
  if (!tg || !d) {
    c.setBar({ title: t('nav.targets'), back: { href: '#/devices', label: t('nav.targets') } });
    setHtml(view, html`<div class="nx-empty"><p>${t('nx.notFound')}</p></div>`);
    return null;
  }
  const [pages, playlist0] = await Promise.all([api.listPages(id), api.getPlaylist(id)]);
  let playlist = playlist0;
  c.setBar({ title: tg.name, back: { href: '#/devices', label: t('nav.targets') } });
  const lang = c.lang;
  const range = `${Math.min(...d.history)}–${Math.max(...d.history)} %`;
  const editorHref = (pid) => `editor.html?mock=1&target=${encodeURIComponent(id)}${pid ? `&page=${encodeURIComponent(pid)}` : ''}`;
  const sel = (v, cur) => (String(v) === String(cur) ? 'selected' : '');

  setHtml(view, html`
    <h1 class="nx-large-title" tabindex="-1">${tg.name}</h1>
    <p class="nx-subtitle d-flex flex-wrap gap-2 align-items-center">${statusChip(t, d)} <span>${t('nx.dev.seen', { ago: fmtAgo(lang, new Date(d.lastSeen), c.now) })}</span></p>
    <div class="nx-cols-2">
    <div>
      <section class="nx-group" aria-labelledby="h-state"><h2 class="nx-group-head" id="h-state">${t('nx.dev.state')}</h2>
        <div class="nx-list">
          <div class="nx-hero"><div><div class="nx-hero-big">${batteryIcon(d)} ${d.battery} %</div><div class="nx-muted nx-small mt-1">${d.charging ? t('targets.charging') : t('status.notCharging')}</div></div>
            <figure class="flex-fill m-0"><figcaption class="nx-muted nx-small">${t('status.batteryTrend')}: ${range}</figcaption>${sparkline(d.history)}</figure></div>
          ${d.warnings.map((w) => html`<div class="nx-row nx-warn-row"><span class="nx-lead is-orange">${icon('exclamation-triangle-fill')}</span><span class="nx-row-main"><span class="nx-row-title">${t('status.' + w)}</span><span class="nx-row-sub">${t('nx.dev.warn.' + w)}</span></span>
            ${w === 'SCRIPT_OUTDATED' ? html`<a class="btn btn-tinted btn-sm" href="#/devices/${id}?s=kindle" data-goto="kindle">${t('nx.dev.fixScript')}</a>` : ''}</div>`)}
          ${[[t('targets.lastSeen'), fmtDate(lang, new Date(d.lastSeen), { weekday: 'short', hour: '2-digit', minute: '2-digit' })],
            [t('status.expectedNext'), fmtDate(lang, new Date(d.nextExpected), { hour: '2-digit', minute: '2-digit' })],
            [t('status.wifi'), `${d.wifi} dBm · ${d.wifi > -65 ? t('nx.dev.good') : t('nx.dev.weak')}`],
            [t('status.firmware'), d.firmware], [t('status.model'), d.model],
            [t('status.uptime'), t('nx.dev.days', { n: Math.round(d.uptime / 86400) })], [t('status.script'), d.script]]
            .map(([k, v]) => html`<div class="nx-row"><span class="nx-row-main">${k}</span><span class="nx-row-value">${v}</span></div>`)}
        </div></section>

      <section class="nx-group" aria-labelledby="h-pages"><div class="nx-group-head"><h2 id="h-pages">${t('nx.dev.pages')}</h2><a href="${editorHref(null)}">${t('nx.dev.openEditor')} ›</a></div>
        <div class="nx-list" id="pl"></div>
        <p class="nx-group-foot">${t('nx.dev.pagesFoot')}</p></section>
    </div>
    <form id="dev-form">
      <section class="nx-group" aria-labelledby="h-disp"><h2 class="nx-group-head" id="h-disp">${t('nx.dev.display')}</h2>
        <div class="nx-list nx-fields">
          <div class="nx-fields-2 d-grid gap-3">
            <div><label class="form-label" for="d-rot">${t('nx.dev.rotation')}</label><select class="form-select" id="d-rot" name="rotation">${[0, 90, 180, 270].map((r) => html`<option value="${r}" ${sel(r, d.rotation)}>${t('nx.dev.rot.' + r)}</option>`)}</select></div>
            <div><label class="form-label" for="d-loc">${t('nx.dev.imageLang')}</label><select class="form-select" id="d-loc" name="locale"><option value="de-DE" ${sel('de-DE', d.locale)}>Deutsch</option><option value="en-GB" ${sel('en-GB', d.locale)}>English</option></select></div>
          </div>
          <div><label class="form-label" for="d-tz">${t('nx.dev.timezone')}</label><select class="form-select" id="d-tz" name="timezone"><option ${sel('Europe/Berlin', d.timezone)}>Europe/Berlin</option><option>Europe/Vienna</option><option>Europe/Zurich</option></select></div>
        </div>
        <ul class="nx-list mt-3">
          <li><label class="nx-row form-switch"><span class="nx-row-main"><span class="nx-row-title">${t('nx.dev.footer')}</span><span class="nx-row-sub">${t('nx.dev.footerSub')}</span></span><input class="form-check-input" type="checkbox" role="switch" name="footer" ${d.footer ? 'checked' : ''}></label></li>
          <li><div class="nx-row"><label class="nx-row-main" for="d-corner">${t('nx.dev.corner')}</label><select class="form-select w-auto" id="d-corner" name="footerCorner">${['bottom-right', 'bottom-left', 'top-right', 'top-left'].map((k) => html`<option value="${k}" ${sel(k, d.footerCorner)}>${t('nx.dev.corner.' + k)}</option>`)}</select></div></li>
          <li><label class="nx-row form-switch"><span class="nx-row-main nx-row-title">${t('nx.dev.footerBattery')}</span><input class="form-check-input" type="checkbox" role="switch" name="footerBattery" ${d.footerBattery ? 'checked' : ''}></label></li>
        </ul></section>
      <section class="nx-group" aria-labelledby="h-loc"><h2 class="nx-group-head" id="h-loc">${t('nx.dev.location')}</h2>
        <div class="nx-list nx-fields">
          <div><label class="form-label" for="d-place">${t('nx.dev.place')}</label><input class="form-control" id="d-place" name="place" value="${d.place}"></div>
          <div class="nx-fields-2 d-grid gap-3">
            <div><label class="form-label" for="d-lat">${t('nx.dev.lat')}</label><input class="form-control" id="d-lat" name="lat" inputmode="decimal" value="${d.lat}" aria-describedby="d-lat-err"><div class="invalid-feedback d-block" id="d-lat-err"></div></div>
            <div><label class="form-label" for="d-lon">${t('nx.dev.lon')}</label><input class="form-control" id="d-lon" name="lon" inputmode="decimal" value="${d.lon}"></div>
          </div>
        </div>
        <ul class="nx-list mt-3"><li><a class="nx-row" href="#/weather"><span class="nx-row-main">${t('nx.dev.station')}</span><span class="nx-row-value">${d.station}</span>${icon('chevron-right', 'nx-chev')}</a></li></ul>
        <p class="nx-group-foot">${t('nx.dev.locationFoot')}</p></section>
      <section class="nx-group" aria-labelledby="h-ref"><h2 class="nx-group-head" id="h-ref">${t('nx.dev.refresh')}</h2>
        <div class="nx-list nx-fields">
          <div><label class="form-label" for="d-int">${t('nx.dev.interval')}</label><select class="form-select" id="d-int" name="refresh">${[5, 10, 15, 30, 60].map((m) => html`<option value="${m}" ${sel(m, d.refresh)}>${t('nx.dev.everyMin', { n: m })}</option>`)}</select></div>
          <div class="nx-fields-2 d-grid gap-3">
            <div><label class="form-label" for="d-qf">${t('nx.dev.quietFrom')}</label><input class="form-control" type="time" id="d-qf" name="quietFrom" value="${d.quietFrom}"></div>
            <div><label class="form-label" for="d-qt">${t('nx.dev.quietTo')}</label><input class="form-control" type="time" id="d-qt" name="quietTo" value="${d.quietTo}"></div>
          </div>
          <p class="nx-muted nx-small mb-0">${icon('battery-half')} ${t('nx.dev.estimate')}</p>
        </div></section>
      <section class="nx-group" aria-labelledby="h-kindle" id="sec-kindle"><h2 class="nx-group-head" id="h-kindle">${t('nx.dev.kindle')}</h2>
        <ul class="nx-list"><li><details id="kindle-details" ${d.warnings.includes('SCRIPT_OUTDATED') ? 'open' : ''}><summary class="nx-row"><span class="nx-row-main"><span class="nx-row-title">${t('nx.dev.kindleSteps')}</span><span class="nx-row-sub">${t('nx.dev.kindleSub')}</span></span>${icon('chevron-right', 'nx-chev')}</summary>
          <div class="nx-fields">
            <div><span class="form-label d-block">${t('nx.dev.serverUrl')}</span><span class="nx-mono">http://inkboard.local:8080</span></div>
            <ol class="mb-0 ps-3"><li>${t('nx.dev.k1')}</li><li>${t('nx.dev.k2')}</li><li>${t('nx.dev.k3')}</li><li>${t('nx.dev.k4')}</li><li>${t('nx.dev.k5')}</li></ol>
            <button type="button" class="btn btn-tinted" id="k-dl">${icon('download')}${t('nx.dev.download')}</button>
          </div></details></li></ul></section>
      <section class="nx-group"><ul class="nx-list"><li><details><summary class="nx-row"><span class="nx-row-main nx-row-title">${t('nx.dev.advanced')}</span>${icon('chevron-right', 'nx-chev')}</summary>
        <div class="nx-row"><span class="nx-row-main">${t('targets.resolution')}</span><span class="nx-row-value">${tg.width} × ${tg.height}</span></div>
        <div class="nx-row"><span class="nx-row-main">${t('targets.grays')}</span><span class="nx-row-value">${tg.grayLevels}</span></div>
        <div class="nx-fields"><span class="form-label d-block">${t('targets.imageUrl')}</span><span class="nx-mono">/api/targets/${id}/image.png?token=••••••••</span></div>
      </details></li></ul></section>
      <section class="nx-group nx-danger-group" aria-labelledby="h-danger"><h2 class="nx-group-head" id="h-danger">${t('nx.danger')}</h2>
        <ul class="nx-list"><li><button type="button" class="nx-row nx-row-danger" id="d-token">${icon('key')} ${t('nx.dev.newToken')}</button></li>
          <li><button type="button" class="nx-row nx-row-danger" id="d-del">${icon('trash3')} ${t('nx.dev.delete')}</button></li></ul></section>
    </form>
    </div>`);

  // ---- playlist (pages & schedule), saved on its own like the editor's Playlist tab
  const pageName = (pid) => pages.find((p) => p.id === pid)?.name ?? pid;
  function drawPlaylist() {
    setHtml(view.querySelector('#pl'), html`${playlist.entries.map((e, i) => html`<div class="nx-pl-row" data-i="${i}">
      <button type="button" class="nx-handle" data-handle="${i}" aria-label="${t('nx.dev.move', { name: pageName(e.pageId) })}" aria-describedby="pl-move-help">${icon('grip-vertical')}</button>
      <div class="nx-pl-name">${pageName(e.pageId)} <a href="${editorHref(e.pageId)}" class="ms-1">${t('nx.dev.editLayout')} ›</a></div>
      <label class="form-switch nx-switch-hit"><input class="form-check-input" type="checkbox" role="switch" data-enabled="${i}" ${e.enabled ? 'checked' : ''} aria-label="${t('nx.dev.pageActive', { name: pageName(e.pageId) })}"></label>
      <div class="nx-chips">${e.windows.length ? e.windows.map((w, wi) => html`<button type="button" class="nx-chip is-window" data-win="${i}:${wi}" aria-label="${t('nx.dev.editWindow')}: ${windowLabel(t, lang, w)}">${icon('clock')}${windowLabel(t, lang, w)}</button>`)
        : html`<span class="nx-chip-status">${t('nx.dev.always')}</span>`}
        <button type="button" class="nx-chip is-add" data-addwin="${i}">${icon('plus-lg')}${t('nx.dev.addWindow')}</button></div>
    </div>`)}<p class="visually-hidden" id="pl-move-help">${t('nx.dev.moveHelp')}</p>`);
    view.querySelectorAll('[data-enabled]').forEach((cb) => cb.addEventListener('change', async () => {
      const e = playlist.entries[Number(cb.dataset.enabled)];
      e.enabled = cb.checked;
      await savePl(t(cb.checked ? 'nx.dev.pageOn' : 'nx.dev.pageOff', { name: pageName(e.pageId) }));
    }));
    view.querySelectorAll('[data-handle]').forEach((h) => h.addEventListener('keydown', async (ev) => {
      const dlt = { ArrowUp: -1, ArrowDown: 1 }[ev.key];
      if (!dlt) return;
      ev.preventDefault();
      const i = Number(h.dataset.handle);
      const j = i + dlt;
      if (j < 0 || j >= playlist.entries.length) return;
      const [e] = playlist.entries.splice(i, 1);
      playlist.entries.splice(j, 0, e);
      await savePl(t('nx.dev.moved', { name: pageName(e.pageId), n: j + 1 }));
      view.querySelector(`[data-handle="${j}"]`)?.focus();
    }));
    view.querySelectorAll('[data-win]').forEach((b) => b.addEventListener('click', () => {
      const [i, wi] = b.dataset.win.split(':').map(Number);
      openWindowSheet(i, wi);
    }));
    view.querySelectorAll('[data-addwin]').forEach((b) => b.addEventListener('click', () => openWindowSheet(Number(b.dataset.addwin), -1)));
  }
  async function savePl(message) {
    try {
      playlist = await api.savePlaylist(id, playlist);
      toast(message);
    } catch (e) {
      console.error(e);
      toast(t('nx.error'));
      playlist = await api.getPlaylist(id);
    }
    drawPlaylist();
  }
  function openWindowSheet(i, wi) {
    const e = playlist.entries[i];
    const w = wi >= 0 ? e.windows[wi] : { start: '06:00', end: '09:00', days: DAYS.slice(0, 5), refreshMinutes: null };
    const short = (code) => fmtDate(lang, new Date(Date.UTC(2026, 0, 5 + DAYS.indexOf(code), 12)), { weekday: 'short' }).replace('.', '');
    sheet({
      t, title: `${pageName(e.pageId)} · ${t(wi >= 0 ? 'nx.dev.editWindow' : 'nx.dev.addWindow')}`,
      body: html`
        <div class="nx-fields-2 d-grid gap-3">
          <div><label class="form-label" for="w-from">${t('nx.dev.from')}</label><input class="form-control" type="time" id="w-from" name="start" value="${w.start}" required></div>
          <div><label class="form-label" for="w-to">${t('nx.dev.to')}</label><input class="form-control" type="time" id="w-to" name="end" value="${w.end === '24:00' ? '23:59' : w.end}" required aria-describedby="w-err"></div>
        </div>
        <div class="invalid-feedback d-block mt-0" id="w-err"></div>
        <fieldset><legend class="form-label">${t('nx.dev.weekdays')}</legend>
          <div class="nx-weekdays">${DAYS.map((dd) => html`<label class="nx-chip"><input type="checkbox" class="visually-hidden" name="day" value="${dd}" ${w.days.includes(dd) ? 'checked' : ''}>${short(dd)}</label>`)}</div>
          <div class="d-flex gap-2 mt-2">${[['mf', 'nx.dev.presetMF'], ['we', 'nx.dev.presetWE'], ['all', 'nx.dev.presetAll']].map(([k, l]) => html`<button type="button" class="btn btn-tinted btn-sm flex-fill" data-preset="${k}">${t(l)}</button>`)}</div>
        </fieldset>
        <div><label class="form-label" for="w-ref">${t('nx.dev.refreshOverride')}</label><select class="form-select" id="w-ref" name="refreshMinutes"><option value="">${t('nx.dev.refreshDefault')}</option>${[2, 5, 10, 15, 30].map((m) => html`<option value="${m}" ${w.refreshMinutes === m ? 'selected' : ''}>${t('nx.dev.everyMin', { n: m })}</option>`)}</select></div>
        <details ${e.validFrom || e.validUntil ? 'open' : ''}><summary class="nx-row-accent py-2">${t('nx.dev.dateRange')}</summary>
          <div class="nx-fields-2 d-grid gap-3 mt-2"><div><label class="form-label" for="w-vf">${t('nx.dev.validFrom')}</label><input class="form-control" type="date" id="w-vf" name="validFrom" value="${e.validFrom ?? ''}"></div>
          <div><label class="form-label" for="w-vu">${t('nx.dev.validUntil')}</label><input class="form-control" type="date" id="w-vu" name="validUntil" value="${e.validUntil ?? ''}"></div></div>
          <p class="nx-muted nx-small mt-2 mb-0">${t('nx.dev.dateRangeHint')}</p></details>`,
      actions: [
        ...(wi >= 0 ? [{ label: t('common.delete'), kind: 'btn-danger-plain', icon: 'trash3', run: async () => {
          e.windows.splice(wi, 1);
          await savePl(t('nx.dev.windowDeleted'));
        } }] : []),
        { label: t('common.save'), kind: 'btn-primary', submit: true, run: async (form) => {
          const f = form.elements;
          const days = [...form.querySelectorAll('[name="day"]:checked')].map((cb) => cb.value);
          const err = form.querySelector('#w-err');
          if (!days.length) {
            err.textContent = t('nx.dev.needDay');
            form.querySelector('[name="day"]').focus();
            return false;
          }
          const nw = { start: f.start.value, end: f.end.value, days, refreshMinutes: f.refreshMinutes.value ? Number(f.refreshMinutes.value) : null };
          if (wi >= 0) e.windows[wi] = nw;
          else e.windows.push(nw);
          e.validFrom = f.validFrom.value || null;
          e.validUntil = f.validUntil.value || null;
          await savePl(t('nx.dev.windowSaved'));
        } },
      ],
      onMount: (dlg) => {
        dlg.querySelectorAll('[data-preset]').forEach((b) => b.addEventListener('click', () => {
          const want = { mf: DAYS.slice(0, 5), we: DAYS.slice(5), all: DAYS }[b.dataset.preset];
          dlg.querySelectorAll('[name="day"]').forEach((cb) => {
            cb.checked = want.includes(cb.value);
          });
        }));
      },
    });
  }
  drawPlaylist();

  // ---- form sections (display, location, refresh): one sticky save bar
  const form = view.querySelector('#dev-form');
  const bar = saveBar({
    t, root: form,
    onSave: async () => {
      const lat = form.elements.lat;
      const v = Number(lat.value.replace(',', '.'));
      if (!(v >= -90 && v <= 90) || lat.value.trim() === '') {
        lat.classList.add('is-invalid');
        lat.setAttribute('aria-invalid', 'true');
        view.querySelector('#d-lat-err').textContent = t('nx.dev.latInvalid');
        lat.focus();
        return false;
      }
      lat.classList.remove('is-invalid');
      lat.removeAttribute('aria-invalid');
      view.querySelector('#d-lat-err').textContent = '';
      const body = Object.fromEntries([...form.elements].filter((el) => el.name).map((el) => [el.name, el.type === 'checkbox' ? el.checked : el.value]));
      await x('PATCH', `/devices/${id}`, { body });
      toast(t('nx.saved'));
    },
  });
  c.setGuard(() => bar.isDirty());
  view.querySelector('[data-goto="kindle"]')?.addEventListener('click', (ev) => {
    ev.preventDefault();
    const det = view.querySelector('#kindle-details');
    det.open = true;
    view.querySelector('#sec-kindle').scrollIntoView({ block: 'start' });
    det.querySelector('summary').focus({ preventScroll: true });
  });
  view.querySelector('#k-dl').addEventListener('click', () => toast(t('nx.proto.notWired')));
  view.querySelector('#d-token').addEventListener('click', async () => {
    if (await confirmDialog({ t, title: t('nx.dev.newTokenTitle', { name: tg.name }), message: t('nx.dev.newTokenMsg'), confirmLabel: t('nx.dev.newTokenDo') })) toast(t('nx.dev.newTokenDone'));
  });
  view.querySelector('#d-del').addEventListener('click', async () => {
    if (await confirmDialog({ t, title: t('nx.dev.deleteTitle', { name: tg.name }), message: t('nx.dev.deleteMsg'), confirmLabel: t('nx.dev.delete') })) toast(t('nx.proto.notWired'));
  });
  if (c.query.get('s') === 'kindle') view.querySelector('#sec-kindle').scrollIntoView();
  return () => bar.destroy();
}
