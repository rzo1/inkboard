// Einstellungen › Erweitert › Mahlzeiten: the meal slots of the meal plan (Frühstück, Mittagessen, Abendessen, …):
// add, rename (German and English), activate/deactivate, reorder ("Nach oben / Nach unten" in the sheet, usable by
// keyboard and screen readers) and delete (only without entries: the server answers 409 slot_in_use, then the
// sheet offers to deactivate instead). Same API as the old view: /api/admin/mealplan/slots.

import { h, list, group, field, checkbox, openSheet, confirmDialog, toast, loadInto, emptyState, applyServerErrors, formAlert, setFieldError, errorText } from '../../components/index.js';
import { localized, slotNameDraft, movedIds, MAX_SLOT_NAME } from './model.js';

const API = '/api/admin/mealplan/slots';
const enc = encodeURIComponent;

function nameFields(ctx, slot) {
  const de = field({ name: 'nameDe', label: ctx.t('settings.slots.nameDe'), value: slot?.name?.de ?? '', required: true, attrs: { maxlength: String(MAX_SLOT_NAME * 2), autocomplete: 'off' } });
  const en = field({ name: 'nameEn', label: ctx.t('settings.slots.nameEn'), value: slot?.name?.en ?? '', hint: ctx.t('settings.slots.nameEnHint'), attrs: { maxlength: String(MAX_SLOT_NAME * 2), autocomplete: 'off' } });
  return { de, en };
}

/** Client check of the names; shows the problem under the field. */
function draftOf(ctx, form, de, en) {
  const draft = slotNameDraft(de.control.value, en.control.value);
  if (!draft.ok) {
    const control = draft.field === 'nameDe' ? de.control : en.control;
    setFieldError(control, draft.error === 'required' ? ctx.t('common.validation.required') : ctx.t('common.validation.tooLong', { max: MAX_SLOT_NAME }));
    control.focus();
  }
  return draft;
}

function serverMessage(ctx, err) {
  if (err?.code === 'slot_in_use') return ctx.t('settings.slots.inUse');
  if (err?.code === 'slot_exists') return ctx.t('settings.slots.exists');
  return errorText(err);
}

/** Sheet: a new slot. */
export function addSlotSheet(ctx) {
  const { de, en } = nameFields(ctx, null);
  return openSheet({
    title: ctx.t('settings.slots.add'),
    class: 'settings-sheet',
    submitLabel: ctx.t('settings.slots.addSubmit'),
    content: [de, en],
    onSubmit: async (form) => {
      const draft = draftOf(ctx, form, de, en);
      if (!draft.ok) return false;
      try {
        const created = await ctx.api.request('POST', API, { body: { ...draft.body, active: true } });
        toast(ctx.t('settings.slots.added', { name: localized(created?.name, ctx.lang, draft.body.name.de) }), { kind: 'success' });
        return created ?? true;
      } catch (err) {
        if (err?.kind === 'validation' && applyServerErrors(form, err, { names: { name: 'nameDe' } })) return false;
        formAlert(form, serverMessage(ctx, err));
        return false;
      }
    },
  });
}

/** Sheet: rename, (de)activate, move, delete one slot. Resolves with something truthy when the list changed. */
export function editSlotSheet(ctx, slots, index) {
  const slot = slots[index];
  const { de, en } = nameFields(ctx, slot);
  const active = checkbox({ name: 'active', label: ctx.t('settings.slots.active'), checked: slot.active, switch: true, hint: ctx.t('settings.slots.activeHint') });
  const move = async (delta, close) => {
    const ids = movedIds(slots, index, delta);
    if (!ids) return false;
    try {
      await ctx.api.request('PUT', `${API}/order`, { body: { ids } });
      toast(ctx.t(delta < 0 ? 'settings.slots.movedUp' : 'settings.slots.movedDown', { name: localized(slot.name, ctx.lang, slot.id) }), { kind: 'success' });
      close('moved');
    } catch (err) {
      ctx.handleError(err);
    }
    return false;
  };
  const extraActions = [
    index > 0 ? { label: ctx.t('settings.slots.up'), icon: 'arrow-up', closes: false, run: ({ close }) => move(-1, close) } : null,
    index < slots.length - 1 ? { label: ctx.t('settings.slots.down'), icon: 'arrow-down', closes: false, run: ({ close }) => move(1, close) } : null,
    {
      label: ctx.t('common.delete'), icon: 'trash3', kind: 'danger-plain', closes: false,
      run: async ({ close, form }) => {
        const name = localized(slot.name, ctx.lang, slot.id);
        if (!(await confirmDialog({ title: ctx.t('settings.slots.deleteTitle', { name }), message: ctx.t('settings.slots.deleteMessage', { name }), confirmLabel: ctx.t('common.delete'), danger: true }))) return false;
        try {
          await ctx.api.request('DELETE', `${API}/${enc(slot.id)}`);
          toast(ctx.t('settings.slots.deleted', { name }), { kind: 'success' });
          close('deleted');
        } catch (err) {
          formAlert(form, serverMessage(ctx, err));
        }
        return false;
      },
    },
  ].filter(Boolean);
  return openSheet({
    title: localized(slot.name, ctx.lang, slot.id),
    class: 'settings-sheet',
    content: [de, en, active],
    extraActions,
    onSubmit: async (form) => {
      const draft = draftOf(ctx, form, de, en);
      if (!draft.ok) return false;
      try {
        const saved = await ctx.api.request('PATCH', `${API}/${enc(slot.id)}`, { body: { ...draft.body, active: active.control.checked } });
        toast(ctx.t('common.saved'), { kind: 'success' });
        return saved ?? true;
      } catch (err) {
        if (err?.kind === 'validation' && applyServerErrors(form, err, { names: { name: 'nameDe' } })) return false;
        formAlert(form, serverMessage(ctx, err));
        return false;
      }
    },
  });
}

/** '#/settings/advanced/meal-slots' */
export async function slotsPage(ctx) {
  const refresh = (r) => {
    if (r) ctx.current()?.rerender();
  };
  const body = ctx.page({
    title: ctx.t('settings.slots.title'),
    back: { href: ctx.href('settings', 'advanced'), label: ctx.t('settings.advanced.title') },
    actions: [{ icon: 'plus-lg', label: ctx.t('settings.slots.add'), onClick: () => addSlotSheet(ctx).then(refresh), attrs: { id: 'settings-slot-add' } }],
  });
  await loadInto(body, () => ctx.api.request('GET', API, { signal: ctx.signal }), (slots) => {
    if (!slots.length) {
      body.append(emptyState({ icon: 'cup-hot', title: ctx.t('settings.slots.emptyTitle'), text: ctx.t('settings.slots.emptyText'),
        action: { label: ctx.t('settings.slots.add'), icon: 'plus-lg', onClick: () => addSlotSheet(ctx).then(refresh) } }));
      return;
    }
    body.append(group({
      title: ctx.t('settings.slots.listTitle'),
      footer: ctx.t('settings.slots.hint'),
      children: list(slots.map((s, i) => {
        const other = ctx.lang === 'en' ? s.name?.de : s.name?.en;
        const own = localized(s.name, ctx.lang, s.id);
        return {
          title: own,
          sub: other && other !== own ? other : null,
          badge: s.active ? null : { text: ctx.t('settings.slots.inactive'), tone: 'warn' },
          onClick: () => editSlotSheet(ctx, slots, i).then(refresh),
          class: 'settings-slot',
          attrs: { dataset: { slot: s.id } },
        };
      }), { label: ctx.t('settings.slots.listTitle') }),
    }));
  }, { signal: ctx.signal, rows: 3 });
}
