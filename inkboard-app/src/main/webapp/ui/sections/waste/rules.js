// Tab "Regeln" of the section "Müllabfuhr": the waste types (own name in a sheet, shown on the Kindle or not, the
// short form narrow widgets use) and the keyword rules that map an event title to a type (add/edit in a sheet,
// remove with undo, restore the defaults). One save bar for the whole tab; the rules are saved with optimistic
// concurrency (409: the current version is loaded and the user is told).
import { h, icon, button, group, field, openSheet, confirmDialog, toast, loadInto, saveBar, formAlert } from '../../components/index.js';
import {
  API, changedTypes, cleanRules, defaultName, duplicateRule, keywordProblem, shortName, typeLabel, typeOptions,
} from './model.js';
import { actionItem, itemList, typeTile } from './parts.js';

const enc = encodeURIComponent;

/** The sheet to rename a type. Resolves with the new label ('' = the built-in name) or null. */
function renameSheet(ctx, type, current) {
  return openSheet({
    title: ctx.t('waste.types.renameTitle', { name: defaultName(type, ctx.lang) }),
    class: 'waste-sheet',
    submitLabel: ctx.t('waste.apply'),
    content: () => [
      field({
        name: 'label', label: ctx.t('waste.types.label'), value: current,
        hint: ctx.t('waste.types.labelHint', { name: defaultName(type, ctx.lang), short: shortName({ ...type, customLabel: null }, ctx.lang) }),
        attrs: { maxlength: 40, placeholder: defaultName(type, ctx.lang), autocomplete: 'off' },
        validate: (v) => (/[\r\n]/.test(v) ? ctx.t('common.validation.invalid') : null),
      }),
    ],
    onSubmit: (form) => form.elements.label.value.trim(),
  });
}

/** The sheet of a rule (new: rule null). Resolves with {keyword, type}, 'remove' or null. */
function ruleSheet(ctx, types, rules, index) {
  const rule = index >= 0 ? rules[index] : null;
  const options = typeOptions(types, ctx.lang, { withOther: false });
  return openSheet({
    title: rule ? ctx.t('waste.rules.edit') : ctx.t('waste.rules.add'),
    class: 'waste-sheet',
    submitLabel: ctx.t('waste.apply'),
    content: (form) => [
      field({
        name: 'keyword', label: ctx.t('waste.rules.keyword'), required: true, value: rule?.keyword ?? '',
        hint: ctx.t('waste.rules.keywordHint'), attrs: { maxlength: 60, autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false' },
        validate: (v) => {
          const p = keywordProblem(v);
          if (p === 'noLetter') return ctx.t('waste.rules.noLetter');
          if (p === 'lineBreak') return ctx.t('common.validation.invalid');
          if (!p && duplicateRule(rules, v, form.elements.type?.value, index)) return ctx.t('waste.rules.duplicate');
          return null;
        },
      }),
      field({ name: 'type', label: ctx.t('waste.rules.type'), as: 'select', options: options.map((o) => ({ value: o.value, label: o.label })), value: rule?.type ?? 'residual', required: true }),
    ],
    extraActions: rule ? [{ label: ctx.t('waste.rules.remove'), kind: 'danger-plain', icon: 'trash3', run: () => 'remove' }] : undefined,
    onSubmit: (form) => ({ keyword: form.elements.keyword.value.trim(), type: form.elements.type.value }),
  });
}

export async function renderRules(ctx, panel) {
  const load = () => Promise.all([
    ctx.api.request('GET', `${API}/types`, { signal: ctx.signal }),
    ctx.api.request('GET', `${API}/rules`, { signal: ctx.signal }),
  ]);
  await loadInto(panel, load, ([types, ruleSet]) => draw(ctx, panel, types ?? [], ruleSet), { signal: ctx.signal, rows: 6 });
}

function draw(ctx, panel, initialTypes, initialRuleSet) {
  let types = initialTypes;
  let ruleSet = initialRuleSet;
  const form = h('form', { class: 'waste-rules-form', novalidate: true });
  // the state of the form lives in hidden controls, so the save bar tracks it and "Verwerfen" restores it
  const rulesInput = h('input', { type: 'hidden', name: 'rules', value: JSON.stringify(ruleSet.rules) });
  const changed = (input) => input.dispatchEvent(new Event('input', { bubbles: true }));
  const rules = () => JSON.parse(rulesInput.value || '[]');
  const setRules = (next) => {
    rulesInput.value = JSON.stringify(next);
    drawRules();
    changed(rulesInput);
  };

  // ---- types
  const typeList = h('div');
  function typeRow(type) {
    const labelInput = h('input', { type: 'hidden', name: `label:${type.id}`, value: type.customLabel ?? '' });
    const title = h('span', { class: 'ui-row-title' });
    const sub = h('span', { class: 'ui-row-sub' });
    const show = h('input', {
      type: 'checkbox', role: 'switch', class: 'ui-switch', name: `show:${type.id}`, checked: !type.hidden, id: `waste-show-${type.id}`,
    });
    const showLabel = h('label', { class: 'ui-checkrow waste-switch', for: `waste-show-${type.id}` }, show);
    const paint = () => {
      const own = labelInput.value.trim();
      const name = own || defaultName(type, ctx.lang);
      title.textContent = name;
      sub.textContent = own
        ? ctx.t('waste.types.subOwn', { name: defaultName(type, ctx.lang) })
        : ctx.t('waste.types.subShort', { short: shortName(type, ctx.lang) });
      show.setAttribute('aria-label', ctx.t('waste.types.show', { name }));
      renameBtn.setAttribute('aria-label', ctx.t('waste.types.rename', { name }));
    };
    const renameBtn = h('button', { type: 'button', class: 'ui-row waste-item-main', dataset: { type: type.id }, on: { click: async () => {
      const label = await renameSheet(ctx, type, labelInput.value);
      if (label === null || ctx.signal.aborted) return;
      labelInput.value = label;
      paint();
      changed(labelInput);
    } } },
    typeTile(type.id),
    h('span', { class: 'ui-row-main' }, title, sub),
    icon('pencil', { class: 'ui-chev' }));
    labelInput.addEventListener('ui-reset', paint);
    paint();
    return h('div', { class: 'waste-item' }, renameBtn, showLabel, labelInput);
  }
  const drawTypes = () => typeList.replaceChildren(itemList(types.map(typeRow), { label: ctx.t('waste.types.title') }));

  // ---- rules
  const ruleList = h('div');
  function drawRules() {
    const list = rules();
    if (!list.length) {
      ruleList.replaceChildren(h('p', { class: 'waste-none', text: ctx.t('waste.rules.empty') }));
      return;
    }
    ruleList.replaceChildren(itemList(list.map((rule, i) => actionItem({
      lead: typeTile(rule.type),
      title: ctx.t('waste.rules.quoted', { keyword: rule.keyword }),
      sub: ctx.t('waste.rules.maps', { type: typeLabel(types, rule.type, ctx.lang) }),
      srHint: ctx.t('common.edit'),
      onClick: () => editRule(i),
      attrs: { dataset: { rule: String(i) } },
      action: { icon: 'x-lg', label: ctx.t('waste.rules.removeItem', { keyword: rule.keyword }), onClick: () => removeRule(i) },
    })), { label: ctx.t('waste.rules.title') }));
  }
  rulesInput.addEventListener('ui-reset', drawRules);

  async function editRule(index) {
    const current = rules();
    const r = await ruleSheet(ctx, types, current, index);
    if (r === null || ctx.signal.aborted) return;
    if (r === 'remove') {
      removeRule(index);
      return;
    }
    const next = [...current];
    if (index >= 0) next[index] = r;
    else next.push(r);
    setRules(next);
    const at = index >= 0 ? index : next.length - 1;
    ruleList.querySelector(`[data-rule="${at}"]`)?.focus();
  }

  function removeRule(index) {
    const current = rules();
    const removed = current[index];
    if (!removed) return;
    setRules(current.filter((_, i) => i !== index));
    (ruleList.querySelector(`[data-rule="${Math.min(index, current.length - 2)}"]`) ?? addBtn).focus();
    toast(ctx.t('waste.rules.removed', { keyword: removed.keyword }), {
      onUndo: () => {
        if (ctx.signal.aborted) return;
        const now = rules();
        now.splice(Math.min(index, now.length), 0, removed);
        setRules(now);
      },
    });
  }

  const addBtn = button({ label: ctx.t('waste.rules.add'), icon: 'plus-lg', kind: 'secondary', attrs: { id: 'waste-rule-add' }, onClick: () => editRule(-1) });
  const resetBtn = button({ label: ctx.t('waste.rules.reset'), icon: 'arrow-counterclockwise', kind: 'plain', attrs: { id: 'waste-rule-reset' }, onClick: async () => {
    const ok = await confirmDialog({
      title: ctx.t('waste.rules.resetTitle'),
      message: ctx.t(bar.isDirty() ? 'waste.rules.resetMessageDirty' : 'waste.rules.resetMessage'),
      confirmLabel: ctx.t('waste.rules.resetConfirm'),
    });
    if (!ok || ctx.signal.aborted) return;
    try {
      ruleSet = await ctx.api.request('POST', `${API}/rules/reset`, { body: { revision: ruleSet.revision } });
      toast(ctx.t('waste.rules.resetDone'), { kind: 'success' });
    } catch (err) {
      if (err?.kind !== 'conflict' || !err.current) {
        ctx.handleError(err);
        return;
      }
      ruleSet = err.current;
      toast(ctx.t('waste.rules.conflict'), { kind: 'error' });
    }
    if (ctx.signal.aborted) return;
    await reloadAll();
  } });

  /** Loads types and rules again and takes them as the clean state (after a reset or a conflict). */
  async function reloadAll() {
    try {
      const [t, r] = await Promise.all([
        ctx.api.request('GET', `${API}/types`, { signal: ctx.signal }),
        ctx.api.request('GET', `${API}/rules`, { signal: ctx.signal }),
      ]);
      types = t ?? [];
      ruleSet = r;
    } catch (err) {
      if (err?.name !== 'AbortError') ctx.handleError(err);
      return;
    }
    if (ctx.signal.aborted) return;
    rulesInput.value = JSON.stringify(ruleSet.rules);
    drawTypes();
    drawRules();
    bar.reset();
  }

  form.append(
    group({ title: ctx.t('waste.types.title'), footer: ctx.t('waste.types.foot'), children: typeList }),
    group({
      title: ctx.t('waste.rules.title'), footer: ctx.t('waste.rules.foot'),
      children: [ruleList, h('div', { class: 'waste-rule-actions' }, addBtn, resetBtn)],
    }),
    rulesInput);
  drawTypes();
  drawRules();
  panel.replaceChildren(form);

  const bar = saveBar({
    form, ctx,
    onSave: async () => {
      formAlert(form, null);
      const values = {};
      for (const t of types) {
        values[t.id] = { label: form.elements[`label:${t.id}`].value, hidden: !form.elements[`show:${t.id}`].checked };
      }
      const updates = changedTypes(types, values);
      for (const u of updates) {
        const saved = await ctx.api.request('PUT', `${API}/types/${enc(u.id)}`, { body: { label: u.label, hidden: u.hidden } });
        types = types.map((t) => (t.id === saved.id ? saved : t));
      }
      const next = cleanRules(rules());
      if (JSON.stringify(next) !== JSON.stringify(ruleSet.rules)) {
        try {
          ruleSet = await ctx.api.request('PUT', `${API}/rules`, { body: { revision: ruleSet.revision, rules: next } });
        } catch (err) {
          if (err?.kind !== 'conflict' || !err.current) throw err;
          // changed elsewhere (another window): show the current version instead of the stale one; the types are saved
          ruleSet = err.current;
          rulesInput.value = JSON.stringify(ruleSet.rules);
          drawRules();
          bar.reset();
          formAlert(form, ctx.t('waste.rules.conflict'));
          form.querySelector('.ui-form-alert')?.scrollIntoView({ block: 'nearest' });
          return false;
        }
      }
      rulesInput.value = JSON.stringify(ruleSet.rules);
      drawRules();
      return true;
    },
  });
}
