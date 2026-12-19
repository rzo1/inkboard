// S5 quick entry: meal plan week. Opens scrolled to today; a row opens a bottom sheet with the text field focused,
// suggestion chips from past meals, a collapsed note, Save (Enter), delete and "next free slot".

import { html, icon, setHtml, sheet, toast, fmtDate, addDays, dayDate } from '../ui.js';

export async function renderMeals(c) {
  const { t, x, view } = c;
  const demo = await x('GET', '/demo');
  let monday = c.query.get('week') ?? demo.monday;
  c.setBar({
    title: t('nav.meals'),
    actions: html`<div class="dropdown">
      <button type="button" class="btn btn-plain nx-iconbtn" data-bs-toggle="dropdown" aria-expanded="false" aria-label="${t('nx.more')}">${icon('three-dots')}</button>
      <ul class="dropdown-menu dropdown-menu-end">
        <li><button type="button" class="dropdown-item" id="m-copy">${icon('arrow-clockwise')}${t('nx.meal.copyWeek')}</button></li>
        <li><a class="dropdown-item" href="#/settings/advanced">${icon('sliders')}${t('nx.meal.manageSlots')}</a></li>
      </ul></div>`,
  });
  document.getElementById('m-copy').addEventListener('click', () => copyLastWeek(c, monday, () => draw()));

  let data;
  async function draw(scroll = false) {
    data = await x('GET', '/meals', { query: { from: monday, to: addDays(monday, 6) } });
    const lang = c.lang;
    const sunday = addDays(monday, 6);
    const kw = isoWeek(monday);
    const range = `${fmtDate(lang, dayDate(monday), { day: 'numeric', month: 'short' })} – ${fmtDate(lang, dayDate(sunday), { day: 'numeric', month: 'short' })}`;
    setHtml(view, html`
      <h1 class="nx-large-title" tabindex="-1">${t('nav.meals')}</h1>
      <div class="nx-sticky-sub">
        <div class="nx-weekbar">
          <button type="button" class="btn btn-tinted nx-iconbtn" id="w-prev" aria-label="${t('nx.meal.prevWeek')}">${icon('chevron-left')}</button>
          <div class="nx-weekbar-label" aria-live="polite">${t('nx.meal.week', { n: kw })}<small>${range}</small></div>
          ${monday !== demo.monday ? html`<button type="button" class="btn btn-tinted" id="w-today">${t('nx.today')}</button>` : ''}
          <button type="button" class="btn btn-tinted nx-iconbtn" id="w-next" aria-label="${t('nx.meal.nextWeek')}">${icon('chevron-right')}</button>
        </div>
      </div>
      <div class="nx-days">
      ${[0, 1, 2, 3, 4, 5, 6].map((i) => {
        const date = addDays(monday, i);
        const isToday = date === demo.today;
        const dayName = fmtDate(lang, dayDate(date), { weekday: 'long', day: 'numeric', month: 'short' });
        return html`<section class="nx-group nx-day ${isToday ? 'is-today' : ''}" id="day-${date}" aria-labelledby="dh-${date}">
          <h2 class="nx-group-head" id="dh-${date}"><span>${dayName}</span>${isToday ? html`<span class="badge text-bg-primary">${t('nx.today')}</span>` : ''}</h2>
          <ul class="nx-list">${data.slots.map((s) => {
            const e = data.entries.find((m) => m.date === date && m.slot === s.id);
            return html`<li><button type="button" class="nx-row" data-date="${date}" data-slot="${s.id}" aria-label="${dayName}, ${t('nx.meal.slot.' + s.id)}: ${e ? e.text : t('nx.meal.addLong')}">
              <span class="nx-slot-label">${t('nx.meal.slot.' + s.id)}</span>
              <span class="nx-row-main">${e ? html`<span class="nx-row-title">${e.text}</span>${e.note ? html`<span class="nx-row-sub">${e.note}</span>` : ''}` : html`<span class="nx-slot-empty">${icon('plus-lg')} ${t('nx.meal.add')}</span>`}</span>
            </button></li>`;
          })}</ul></section>`;
      })}
      </div>`);
    view.querySelector('#w-prev').addEventListener('click', () => {
      monday = addDays(monday, -7);
      draw();
    });
    view.querySelector('#w-next').addEventListener('click', () => {
      monday = addDays(monday, 7);
      draw();
    });
    view.querySelector('#w-today')?.addEventListener('click', () => {
      monday = demo.monday;
      draw(true);
    });
    view.querySelectorAll('[data-slot]').forEach((b) => b.addEventListener('click', () => open(b.dataset.date, b.dataset.slot)));
    if (scroll) view.querySelector(`#day-${demo.today}`)?.scrollIntoView({ block: 'start' });
  }

  function open(date, slot) {
    openMealSheet(c, {
      date, slot, slots: data.slots, entries: data.entries, suggestions: data.suggestions, monday,
      onSaved: async () => {
        await draw();
        view.querySelector(`[data-date="${date}"][data-slot="${slot}"]`)?.focus();
      },
      onNext: (d, s) => open(d, s),
    });
  }

  await draw(true);
  return null;
}

function isoWeek(iso) {
  const d = new Date(iso + 'T12:00:00Z');
  const day = (d.getUTCDay() + 6) % 7;
  d.setUTCDate(d.getUTCDate() - day + 3);
  const firstThu = new Date(Date.UTC(d.getUTCFullYear(), 0, 4));
  return 1 + Math.round(((d - firstThu) / 86400000 - 3 + ((firstThu.getUTCDay() + 6) % 7)) / 7);
}

/** The meal sheet, shared by the start page and the week view. */
export function openMealSheet(c, { date, slot, slots, entries, suggestions, monday, onSaved, onNext }) {
  const { t, x } = c;
  const entry = entries.find((e) => e.date === date && e.slot === slot);
  const title = `${fmtDate(c.lang, dayDate(date), { weekday: 'short', day: '2-digit', month: '2-digit' })} · ${t('nx.meal.slot.' + slot)}`;
  // the next empty slot after this one (same week)
  const order = [];
  const start = monday ?? date;
  for (let i = 0; i < 7; i++) for (const s of slots) order.push([addDays(start, i), s.id]);
  const idx = order.findIndex(([d, s]) => d === date && s === slot);
  const nextFree = order.slice(idx + 1).find(([d, s]) => !entries.some((e) => e.date === d && e.slot === s));
  const save = async (form) => {
    const text = form.elements.text.value.trim();
    const err = form.querySelector('#meal-err');
    if (!text) {
      form.elements.text.setAttribute('aria-invalid', 'true');
      form.elements.text.classList.add('is-invalid');
      err.textContent = t('nx.meal.required');
      form.elements.text.focus();
      return false;
    }
    await x('PUT', `/meals/${date}/${slot}`, { body: { text, note: form.elements.note.value.trim() } });
    toast(t('nx.saved'));
    await onSaved?.();
    return 'saved';
  };
  const actions = [];
  if (entry) {
    actions.push({ label: t('nx.meal.delete'), kind: 'btn-danger-plain', icon: 'trash3', run: async () => {
      await x('DELETE', `/meals/${date}/${slot}`);
      await onSaved?.();
      toast(t('nx.meal.deleted'), { action: { label: t('nx.undo'), run: async () => {
        await x('PUT', `/meals/${date}/${slot}`, { body: entry });
        await onSaved?.();
      } } });
    } });
  }
  if (nextFree && onNext) {
    actions.push({ label: t('nx.meal.saveNext'), kind: 'btn-tinted', run: async (form) => {
      const r = await save(form);
      if (r === false) return false;
      setTimeout(() => onNext(nextFree[0], nextFree[1]), 0);
      return 'next';
    } });
  }
  actions.push({ label: t('common.save'), kind: 'btn-primary', submit: true, run: save });
  sheet({
    t, title, actions,
    body: html`
      <div>
        <label class="form-label" for="meal-text">${t('nx.meal.what')}</label>
        <input class="form-control" id="meal-text" name="text" autocomplete="off" autofocus enterkeyhint="done" value="${entry?.text ?? ''}" aria-describedby="meal-err">
        <div class="invalid-feedback d-block" id="meal-err"></div>
      </div>
      <div>
        <span class="form-label d-block" id="sugg-h">${t('nx.meal.suggestions')}</span>
        <div class="nx-chips is-scroll" role="group" aria-labelledby="sugg-h">${suggestions.slice(0, 8).map((s) => html`<button type="button" class="nx-chip" data-sugg="${s}">${s}</button>`)}</div>
      </div>
      <details ${entry?.note ? 'open' : ''}><summary class="nx-row-accent py-2">${t('nx.meal.note')}</summary>
        <label class="visually-hidden" for="meal-note">${t('nx.meal.note')}</label>
        <textarea class="form-control mt-2" id="meal-note" name="note" rows="2">${entry?.note ?? ''}</textarea></details>`,
    onMount: (dlg, form) => {
      const input = form.elements.text;
      const chips = [...dlg.querySelectorAll('[data-sugg]')];
      input.addEventListener('input', () => {
        input.classList.remove('is-invalid');
        input.removeAttribute('aria-invalid');
        dlg.querySelector('#meal-err').textContent = '';
        const q = input.value.trim().toLowerCase();
        chips.forEach((ch) => {
          ch.hidden = q !== '' && !ch.dataset.sugg.toLowerCase().includes(q);
        });
      });
      chips.forEach((ch) => ch.addEventListener('click', () => {
        input.value = ch.dataset.sugg;
        input.dispatchEvent(new Event('input'));
        input.focus();
      }));
    },
  });
}

/** "Vorwoche übernehmen" with the choice overwrite / fill empty only. */
export async function copyLastWeek(c, monday, after) {
  const { t, x } = c;
  await sheet({
    t, title: t('nx.meal.copyWeek'),
    body: html`<p class="nx-muted mb-0">${t('nx.meal.copyHint')}</p>
      <fieldset><legend class="visually-hidden">${t('nx.meal.copyWeek')}</legend>
        <ul class="nx-list">
          <li><label class="nx-row"><input class="form-check-input" type="radio" name="mode" value="empty" checked><span class="nx-row-main"><span class="nx-row-title">${t('nx.meal.copyEmpty')}</span><span class="nx-row-sub">${t('nx.meal.copyEmptySub')}</span></span></label></li>
          <li><label class="nx-row"><input class="form-check-input" type="radio" name="mode" value="all"><span class="nx-row-main"><span class="nx-row-title">${t('nx.meal.copyAll')}</span><span class="nx-row-sub">${t('nx.meal.copyAllSub')}</span></span></label></li>
        </ul></fieldset>`,
    actions: [
      { label: t('common.cancel'), kind: 'btn-tinted', value: 'cancel' },
      { label: t('nx.meal.copyDo'), kind: 'btn-primary', submit: true, run: async (form) => {
        const r = await x('POST', '/meals/copy-last-week', { body: { monday, mode: form.elements.mode.value } });
        toast(t('nx.meal.copied', { n: r.added }));
        await after?.();
      } },
    ],
  });
}
