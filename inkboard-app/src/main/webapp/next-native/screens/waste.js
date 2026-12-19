// S3 waste collection: segmented tabs Termine · Abo · Regeln (one task per tab instead of 5 forms on one page).

import { html, icon, setHtml, sheet, toast, confirmDialog, saveBar, fmtDate, fmtAgo, dayDate, addDays } from '../ui.js';

const LETTER = { bio: 'B', rest: 'R', paper: 'P', yellow: 'G', bulky: 'S', glass: 'Gl', xmas: 'C' };
const CLS = { bio: 'bio', rest: 'rest', paper: 'paper', yellow: 'yellow', bulky: 'bulky', glass: 'rest', xmas: 'bio' };

export const wasteIcon = (type) => html`<span class="nx-waste-ico nx-waste-${CLS[type] ?? 'rest'}" aria-hidden="true">${LETTER[type] ?? '?'}</span>`;
export function wasteLabel(t, types, id) {
  const ty = types.find((x) => x.id === id);
  return ty?.label || t('nx.waste.type.' + id);
}

const TABS = ['dates', 'subs', 'rules'];

export async function renderWaste(c) {
  const { t, x, view } = c;
  const demo = await x('GET', '/demo');
  let data = await x('GET', '/waste');
  let tab = TABS.includes(c.query.get('tab')) ? c.query.get('tab') : 'dates';
  let bar = null;
  const setBarFor = () => c.setBar({
    title: t('nx.nav.waste'),
    back: matchMedia('(max-width: 767.98px)').matches ? { href: '#/more', label: t('nx.tab.more') } : null,
    actions: tab === 'dates' ? html`<button type="button" class="btn btn-plain nx-iconbtn" id="add-once" aria-label="${t('nx.waste.addOnce')}" title="${t('nx.waste.addOnce')}">${icon('plus-lg')}</button>`
      : tab === 'subs' ? html`<button type="button" class="btn btn-plain nx-iconbtn" id="add-sub" aria-label="${t('nx.waste.addSub')}" title="${t('nx.waste.addSub')}">${icon('plus-lg')}</button>` : '',
  });

  function draw(focusTab = false) {
    bar?.destroy();
    bar = null;
    c.setGuard(null);
    setBarFor();
    setHtml(view, html`
      <h1 class="nx-large-title" tabindex="-1">${t('nx.nav.waste')}</h1>
      <div class="nx-sticky-sub"><div class="nx-segmented" role="tablist" aria-label="${t('nx.nav.waste')}">
        ${TABS.map((k) => html`<button type="button" role="tab" id="tab-${k}" aria-controls="panel" aria-selected="${String(tab === k)}" tabindex="${tab === k ? 0 : -1}" data-tab="${k}">${t('nx.waste.tab.' + k)}</button>`)}
      </div></div>
      <div id="panel" role="tabpanel" aria-labelledby="tab-${tab}">${tab === 'dates' ? datesPanel() : tab === 'subs' ? subsPanel() : rulesPanel()}</div>`);
    const tabs = [...view.querySelectorAll('[role="tab"]')];
    tabs.forEach((b, i) => {
      b.addEventListener('click', () => {
        tab = b.dataset.tab;
        history.replaceState(null, '', `#/waste?tab=${tab}`);
        draw(true);
      });
      b.addEventListener('keydown', (e) => {
        const d = { ArrowRight: 1, ArrowLeft: -1 }[e.key];
        if (!d) return;
        e.preventDefault();
        tabs[(i + d + tabs.length) % tabs.length].click();
      });
    });
    if (focusTab) view.querySelector(`#tab-${tab}`).focus();
    document.getElementById('add-once')?.addEventListener('click', addOnce);
    view.querySelector('#add-once-inline')?.addEventListener('click', addOnce);
    document.getElementById('add-sub')?.addEventListener('click', () => toast(t('nx.proto.notWired')));
    view.querySelectorAll('[data-del]').forEach((b) => b.addEventListener('click', () => delOnce(b.dataset.del)));
    if (tab === 'subs') {
      view.querySelectorAll('[data-fetch]').forEach((b) => b.addEventListener('click', () => toast(t('nx.waste.fetched', { n: data.subs[0].count }))));
    }
    if (tab === 'rules') wireRules();
  }

  // ---- Termine
  function weekLabel(monday) {
    const thisMon = addDays(demo.today, -((dayDate(demo.today).getUTCDay() + 6) % 7));
    if (monday === thisMon) return t('nx.waste.thisWeek');
    if (monday === addDays(thisMon, 7)) return t('nx.waste.nextWeek');
    return `${fmtDate(c.lang, dayDate(monday), { day: 'numeric', month: 'short' })} – ${fmtDate(c.lang, dayDate(addDays(monday, 6)), { day: 'numeric', month: 'short' })}`;
  }
  function datesPanel() {
    const groups = new Map();
    for (const p of data.pickups.filter((pp) => pp.date >= demo.today && !data.types.find((ty) => ty.id === pp.type)?.hidden)) {
      const mon = addDays(p.date, -((dayDate(p.date).getUTCDay() + 6) % 7));
      if (!groups.has(mon)) groups.set(mon, []);
      groups.get(mon).push(p);
    }
    return html`
      <button type="button" class="btn btn-tinted w-100 mb-4" id="add-once-inline">${icon('plus-lg')}${t('nx.waste.addOnce')}</button>
      ${[...groups].slice(0, 5).map(([mon, list]) => html`<section class="nx-group"><h2 class="nx-group-head">${weekLabel(mon)}</h2>
        <ul class="nx-list nx-has-lead">${list.map((p) => html`<li><div class="nx-row">${wasteIcon(p.type)}
          <span class="nx-row-main"><span class="nx-row-title">${wasteLabel(t, data.types, p.type)}</span>
          <span class="nx-row-sub">${fmtDate(c.lang, dayDate(p.date), { weekday: 'short', day: 'numeric', month: 'short' })} · ${p.source === 'once' ? t('nx.waste.once') : t('nx.waste.fromSub')}${p.note ? ` · ${p.note}` : ''}</span></span>
          ${p.source === 'once' ? html`<button type="button" class="btn btn-plain nx-iconbtn" data-del="${p.id}" aria-label="${t('nx.waste.deleteOnce')}">${icon('trash3')}</button>` : ''}
        </div></li>`)}</ul></section>`)}
      <p class="nx-group-foot">${t('nx.waste.tzMoved')} <a href="#/settings/advanced">${t('nav.settings')} ›</a></p>`;
  }
  async function addOnce() {
    await sheet({
      t, title: t('nx.waste.addOnce'),
      body: html`
        <div><label class="form-label" for="o-date">${t('nx.waste.date')}</label><input class="form-control" type="date" id="o-date" name="date" required value="${addDays(demo.today, 7)}"></div>
        <div><label class="form-label" for="o-type">${t('nx.waste.kind')}</label><select class="form-select" id="o-type" name="type">${data.types.map((ty) => html`<option value="${ty.id}" ${ty.id === 'bulky' ? 'selected' : ''}>${wasteLabel(t, data.types, ty.id)}</option>`)}</select></div>
        <div><label class="form-label" for="o-note">${t('nx.waste.note')}</label><input class="form-control" id="o-note" name="note" placeholder="${t('nx.waste.notePh')}"></div>`,
      actions: [{ label: t('nx.waste.addDo'), kind: 'btn-primary', submit: true, run: async (form) => {
        await x('POST', '/waste/pickups', { body: { date: form.elements.date.value, type: form.elements.type.value, note: form.elements.note.value } });
        data = await x('GET', '/waste');
        draw();
        toast(t('nx.waste.added'));
      } }],
    });
  }
  async function delOnce(id) {
    const p = data.pickups.find((pp) => pp.id === id);
    const label = `${wasteLabel(t, data.types, p.type)}, ${fmtDate(c.lang, dayDate(p.date), { weekday: 'short', day: 'numeric', month: 'short' })}`;
    await x('DELETE', `/waste/pickups/${id}`);
    data = await x('GET', '/waste');
    draw();
    toast(t('nx.waste.deleted', { label }), { action: { label: t('nx.undo'), run: async () => {
      await x('POST', '/waste/pickups', { body: { date: p.date, type: p.type, note: p.note } });
      data = await x('GET', '/waste');
      draw();
    } } });
  }

  // ---- Abo
  function subsPanel() {
    return html`<section class="nx-group"><h2 class="nx-group-head">${t('nx.waste.subs')}</h2>
      <ul class="nx-list">${data.subs.map((s) => html`<li><a class="nx-row" href="#/waste/subs/${s.id}"><span class="nx-dot ${s.ok ? 'is-ok' : 'is-bad'}" aria-hidden="true"></span>
        <span class="nx-row-main"><span class="nx-row-title">${s.name}</span><span class="nx-row-sub">${s.ok ? t('nx.waste.subOk') : t('status.sourceFailing')} · ${t('nx.waste.subMeta', { ago: fmtAgo(c.lang, new Date(s.lastFetch), c.now), n: s.count })}</span></span>${icon('chevron-right', 'nx-chev')}</a></li>`)}</ul>
      <div class="d-flex gap-2 mt-3"><button type="button" class="btn btn-tinted flex-fill" data-fetch>${icon('arrow-clockwise')}${t('nx.waste.fetchNow')}</button></div>
      <p class="nx-group-foot">${t('nx.waste.subsFoot')}</p></section>`;
  }

  // ---- Regeln
  function rulesPanel() {
    return html`<form id="rules-form">
      <section class="nx-group"><h2 class="nx-group-head">${t('nx.waste.types')}</h2>
        <ul class="nx-list nx-has-lead">${data.types.map((ty) => html`<li><div class="nx-row">${wasteIcon(ty.id)}
          <button type="button" class="btn btn-plain flex-fill justify-content-start px-0 text-start" data-rename="${ty.id}" aria-label="${t('nx.waste.rename')}: ${wasteLabel(t, data.types, ty.id)}"><span class="nx-row-title" data-label-of="${ty.id}">${wasteLabel(t, data.types, ty.id)}</span>${icon('pencil', 'nx-chev ms-1')}</button>
          <input type="hidden" name="label:${ty.id}" value="${ty.label}">
          <label class="form-switch nx-switch-hit"><input class="form-check-input" type="checkbox" role="switch" name="show:${ty.id}" ${ty.hidden ? '' : 'checked'} aria-label="${t('nx.waste.showType', { name: wasteLabel(t, data.types, ty.id) })}"></label>
        </div></li>`)}</ul>
        <p class="nx-group-foot">${t('nx.waste.typesFoot')}</p></section>
      <section class="nx-group"><h2 class="nx-group-head">${t('nx.waste.rules')}</h2>
        <ul class="nx-list" id="rule-list">${data.rules.map((r) => ruleRow(r))}</ul>
        <div class="nx-list nx-fields mt-3">
          <div class="d-grid gap-2 nx-rule-add">
            <div><label class="form-label" for="r-key">${t('nx.waste.keyword')}</label><input class="form-control" id="r-key" placeholder="${t('nx.waste.keywordPh')}"></div>
            <div><label class="form-label" for="r-type">${t('nx.waste.kind')}</label><select class="form-select" id="r-type">${data.types.map((ty) => html`<option value="${ty.id}">${wasteLabel(t, data.types, ty.id)}</option>`)}</select></div>
            <button type="button" class="btn btn-tinted" id="r-add">${icon('plus-lg')}${t('nx.waste.addRule')}</button>
          </div>
        </div>
        <button type="button" class="btn btn-plain mt-2" id="r-reset">${t('nx.waste.resetRules')}</button>
      </section></form>`;
  }
  function ruleRow(r) {
    return html`<li data-rule="${r.id}"><div class="nx-row"><span class="nx-row-main"><span class="nx-row-title">„${r.keyword}“ ${icon('arrow-right', 'nx-chev')} ${wasteLabel(t, data.types, r.type)}</span></span>
      <button type="button" class="btn btn-plain nx-iconbtn" data-rm="${r.id}" aria-label="${t('nx.waste.removeRule', { k: r.keyword })}">${icon('x-lg')}</button></div></li>`;
  }
  function wireRules() {
    let rules = data.rules.map((r) => ({ ...r }));
    const form = view.querySelector('#rules-form');
    bar = saveBar({
      t, root: form,
      onSave: async () => {
        const types = data.types.map((ty) => ({ ...ty, label: form.elements[`label:${ty.id}`].value, hidden: !form.elements[`show:${ty.id}`].checked }));
        await x('PUT', '/waste/config', { body: { types, rules } });
        data = await x('GET', '/waste');
        toast(t('nx.saved'));
      },
      onDiscard: () => {
        rules = data.rules.map((r) => ({ ...r }));
        redrawRules();
        data.types.forEach((ty) => {
          view.querySelector(`[data-label-of="${ty.id}"]`).textContent = wasteLabel(t, data.types, ty.id);
        });
      },
    });
    c.setGuard(() => bar.isDirty());
    const redrawRules = () => {
      setHtml(view.querySelector('#rule-list'), html`${rules.map(ruleRow)}`);
      view.querySelectorAll('[data-rm]').forEach((b) => b.addEventListener('click', () => {
        const r = rules.find((rr) => rr.id === b.dataset.rm);
        rules = rules.filter((rr) => rr !== r);
        redrawRules();
        bar.bump();
        toast(t('nx.waste.ruleRemoved', { k: r.keyword }));
        view.querySelector('#r-key').focus();
      }));
    };
    redrawRules();
    view.querySelector('#r-add').addEventListener('click', () => {
      const k = view.querySelector('#r-key');
      if (!k.value.trim()) {
        k.focus();
        return;
      }
      rules.push({ id: 'r' + Date.now(), keyword: k.value.trim(), type: view.querySelector('#r-type').value });
      k.value = '';
      redrawRules();
      bar.bump();
    });
    view.querySelector('#r-reset').addEventListener('click', () => toast(t('nx.proto.notWired')));
    view.querySelectorAll('[data-rename]').forEach((b) => b.addEventListener('click', async () => {
      const id = b.dataset.rename;
      const hidden = form.elements[`label:${id}`];
      await sheet({
        t, title: t('nx.waste.rename'),
        body: html`<div><label class="form-label" for="rn">${t('nx.waste.renameLabel')}</label><input class="form-control" id="rn" name="label" value="${hidden.value}" placeholder="${t('nx.waste.type.' + id)}"></div>
          <p class="nx-muted nx-small mb-0">${t('nx.waste.renameHint')}</p>`,
        actions: [{ label: t('nx.apply'), kind: 'btn-primary', submit: true, run: (f) => {
          hidden.value = f.elements.label.value.trim();
          view.querySelector(`[data-label-of="${id}"]`).textContent = hidden.value || t('nx.waste.type.' + id);
          form.dispatchEvent(new Event('input'));
        } }],
      });
    }));
  }

  draw();
  return () => bar?.destroy();
}

export async function renderWasteSub(c) {
  const { t, x, view } = c;
  const data = await x('GET', '/waste');
  const s = data.subs.find((ss) => ss.id === c.match[1]);
  c.setBar({ title: s.name, back: { href: '#/waste?tab=subs', label: t('nx.nav.waste') } });
  setHtml(view, html`<h1 class="nx-large-title" tabindex="-1">${s.name}</h1>
    <p class="nx-subtitle"><span class="nx-chip-status is-ok"><span class="nx-dot is-ok"></span>${t('nx.waste.subOk')}</span> · ${t('nx.waste.subMeta', { ago: fmtAgo(c.lang, new Date(s.lastFetch), c.now), n: s.count })}</p>
    <form id="sub-form">
      <section class="nx-group"><h2 class="nx-group-head">${t('nx.waste.general')}</h2><div class="nx-list nx-fields">
        <div><label class="form-label" for="s-name">${t('targets.name')}</label><input class="form-control" id="s-name" name="name" value="${s.name}"></div>
        <div><label class="form-label" for="s-url">${t('nx.waste.icsUrl')}</label><input class="form-control" id="s-url" name="url" type="url" inputmode="url" value="${s.url}" aria-describedby="s-url-err">
          <div class="invalid-feedback d-block" id="s-url-err"></div></div>
        <div><label class="form-label" for="s-int">${t('nx.waste.interval')}</label><select class="form-select" id="s-int" name="interval">${[6, 12, 24, 72].map((h) => html`<option value="${h}" ${s.interval === h ? 'selected' : ''}>${t('nx.waste.everyH', { n: h })}</option>`)}</select></div>
      </div>
      <ul class="nx-list mt-3"><li><label class="nx-row form-switch"><span class="nx-row-main nx-row-title">${t('nx.active')}</span><input class="form-check-input" type="checkbox" role="switch" name="active" ${s.active ? 'checked' : ''}></label></li>
        <li><details><summary class="nx-row"><span class="nx-row-main"><span class="nx-row-title">${t('nx.waste.auth')}</span><span class="nx-row-sub">${t('nx.waste.authSub')}</span></span>${icon('chevron-right', 'nx-chev')}</summary>
          <div class="nx-fields"><div><label class="form-label" for="s-user">${t('nx.waste.user')}</label><input class="form-control" id="s-user" name="user" autocomplete="off" value="${s.user}"></div>
          <div><label class="form-label" for="s-pw">${t('login.password')}</label><input class="form-control" id="s-pw" name="password" type="password" autocomplete="new-password"></div></div></details></li></ul>
      </section>
      <section class="nx-group"><h2 class="nx-group-head">${t('nx.waste.test')}</h2>
        <button type="button" class="btn btn-tinted w-100" id="s-test">${icon('arrow-clockwise')}${t('nx.waste.testDo')}</button>
        <div id="s-test-out" aria-live="polite" class="mt-3"></div></section>
      <section class="nx-group nx-danger-group"><h2 class="nx-group-head">${t('nx.danger')}</h2>
        <ul class="nx-list"><li><button type="button" class="nx-row nx-row-danger" id="s-del">${icon('trash3')} ${t('nx.waste.subDelete')}</button></li></ul></section>
    </form>`);
  const bar = saveBar({ t, root: view.querySelector('#sub-form'), onSave: () => {
    const url = view.querySelector('#s-url');
    if (!/^https?:\/\/.+/.test(url.value)) {
      url.classList.add('is-invalid');
      url.setAttribute('aria-invalid', 'true');
      view.querySelector('#s-url-err').textContent = t('nx.waste.urlInvalid');
      url.focus();
      return false;
    }
    url.classList.remove('is-invalid');
    url.removeAttribute('aria-invalid');
    view.querySelector('#s-url-err').textContent = '';
    toast(t('nx.saved'));
  } });
  c.setGuard(() => bar.isDirty());
  view.querySelector('#s-test').addEventListener('click', async () => {
    const out = view.querySelector('#s-test-out');
    out.textContent = t('nx.waste.testing');
    const r = await x('POST', `/waste/subs/${s.id}/test`);
    setHtml(out, html`<p class="fw-semibold mb-2">${icon('check-lg')} ${t('nx.waste.testOk', { n: r.pickups.length })}</p>
      <ul class="nx-list nx-has-lead">${r.pickups.map((p) => html`<li><div class="nx-row">${wasteIcon(p.type)}<span class="nx-row-main"><span class="nx-row-title">${wasteLabel(t, data.types, p.type)}</span><span class="nx-row-sub">${fmtDate(c.lang, dayDate(p.date), { weekday: 'long', day: 'numeric', month: 'long' })}</span></span></div></li>`)}</ul>`);
  });
  view.querySelector('#s-del').addEventListener('click', async () => {
    if (await confirmDialog({ t, title: t('nx.waste.subDeleteTitle', { name: s.name }), message: t('nx.waste.subDeleteMsg'), confirmLabel: t('nx.waste.subDelete') })) toast(t('nx.proto.notWired'));
  });
  return () => bar.destroy();
}
