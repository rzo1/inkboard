// Marker picker and Kindle preview of the section "Personen". The swatches are drawn with the shared personMarker()
// (the Kindle's tone -> gray mapping round(tone * 255 / 15) and its fill styles) on a white "paper" strip in both
// colour schemes, because that is what the e-ink display shows.
import { h, uid, personMarker, toneColor, tr } from '../../components/index.js';
import { groupMarkers, markerKey, parseMarkerKey } from './model.js';

/** Accessible description of a marker: "Kreis, gefüllt, Graustufe 3". */
export function markerText(marker) {
  return tr('persons.marker.summary', { style: tr(`persons.style.${marker.style}`), tone: marker.tone });
}

/**
 * The marker picker: one fieldset per style (legend = style name), a radio per marker of the server's set. Markers of
 * other persons are disabled and show the owner's short label. The control value is 'style:tone' (name `marker`), so
 * the save bar tracks it.
 *
 * refresh(markers, persons) redraws the taken state from a fresh GET /api/admin/persons/markers (after a save failed
 * because another tab took the marker meanwhile): the choice stays when it is still free, otherwise the person's own
 * (saved) marker is selected again.
 *
 * @param {object} o
 * @param {Array<{tone: number, style: string, takenBy: string|null}>} o.markers GET /api/admin/persons/markers
 * @param {{id: string, shortLabel: string, marker: {tone: number, style: string}}} o.person the edited person
 * @param {Array<object>} o.persons all persons (owner labels)
 * @param {(marker: {tone: number, style: string}) => void} [o.onChange]
 * @returns {HTMLElement & {setLabel: (label: string) => void, value: () => object|null,
 *   refresh: (markers: Array<object>, persons?: Array<object>) => {tone: number, style: string}|null}}
 */
export function markerPicker(o) {
  const name = 'marker';
  const el = h('div', { class: 'persons-picker' });
  let freeLabels = [];
  let label = o.person.shortLabel;

  function build(markers, persons, selected) {
    const own = markerKey(o.person.marker);
    const byId = new Map((persons ?? []).map((p) => [String(p.id), p]));
    const groups = groupMarkers(markers);
    // the person's own marker may be missing from the list (an older marker outside the set): keep it selectable
    if (own && !groups.some((g) => g.markers.some((m) => markerKey(m) === own))) {
      const mine = { ...o.person.marker, takenBy: String(o.person.id) };
      const same = groups.find((g) => g.style === mine.style);
      if (same) same.markers.unshift(mine);
      else groups.unshift({ style: mine.style, markers: [mine] });
    }
    const isTaken = (m) => markerKey(m) !== own && m.takenBy != null && String(m.takenBy) !== String(o.person.id);
    const free = new Set(groups.flatMap((g) => g.markers).filter((m) => !isTaken(m)).map(markerKey));
    const checkedKey = selected && free.has(selected) ? selected : own;
    freeLabels = [];
    const sets = groups.map((g) => {
      const legendId = uid('persons-style');
      return h('fieldset', { class: 'persons-style', 'aria-labelledby': legendId },
        h('legend', { id: legendId, class: 'persons-style-name', text: tr(`persons.style.${g.style}`) }),
        h('div', { class: 'persons-swatches' }, g.markers.map((m) => {
          const key = markerKey(m);
          const taken = isTaken(m);
          const owner = taken ? byId.get(String(m.takenBy)) : null;
          const id = uid('persons-mk');
          const badge = personMarker({ shortLabel: taken ? owner?.shortLabel ?? '' : label, marker: m }, { size: 'lg' });
          if (!taken) freeLabels.push(badge.querySelector('.ui-person-label'));
          const text = taken
            ? tr('persons.marker.takenBy', { style: tr(`persons.style.${m.style}`), tone: m.tone, name: owner?.name ?? tr('persons.marker.other') })
            : tr('persons.marker.option', { style: tr(`persons.style.${m.style}`), tone: m.tone });
          return h('span', { class: ['persons-swatch', taken && 'is-taken'] },
            h('input', { type: 'radio', class: 'visually-hidden', id, name, value: key, checked: key === checkedKey, disabled: taken,
              on: { change: (e) => e.currentTarget.checked && o.onChange?.(parseMarkerKey(key)) } }),
            h('label', { for: id, title: text }, badge, h('span', { class: 'visually-hidden', text })));
        })));
    });
    el.replaceChildren(...sets);
    // the labels of free swatches follow the edited short label
    el.setLabel(label);
  }

  el.setLabel = (value) => {
    label = [...String(value ?? '')].slice(0, 3).join('');
    for (const l of freeLabels) l.textContent = label;
  };
  el.value = () => parseMarkerKey(el.querySelector(`input[name="${name}"]:checked`)?.value);
  el.refresh = (markers, persons = o.persons) => {
    const focused = el.contains(document.activeElement) ? document.activeElement?.value : null;
    build(markers, persons, markerKey(el.value()));
    if (focused) {
      const again = el.querySelector(`input[name="${name}"]:checked`) ?? el.querySelector(`input[name="${name}"]:not(:disabled)`);
      again?.focus({ preventScroll: true });
    }
    return el.value();
  };
  build(o.markers, o.persons, markerKey(o.person.marker));
  return el;
}

/**
 * The Kindle preview: the marker as the e-ink display shows it next to an item, plus the 16 gray levels with the
 * marker's level highlighted. update() redraws it after a change of the label or marker.
 * @param {{name: string, shortLabel: string, marker: object}} person
 */
export function kindlePreview(person) {
  const markerSlot = h('span', { class: 'persons-preview-marker' });
  const caption = h('p', { class: 'persons-preview-caption' });
  const nameEl = h('span', { class: 'persons-preview-name' });
  const scale = h('div', { class: 'persons-scale', role: 'img' },
    Array.from({ length: 16 }, (_, tone) => h('span', { class: 'persons-scale-step', dataset: { tone }, style: { '--persons-gray': toneColor(tone) } })));
  const titleId = uid('persons-preview');
  const title = h('h2', { id: titleId, class: 'persons-preview-title' });
  const el = h('section', { class: 'persons-preview', 'aria-labelledby': titleId },
    title,
    h('div', { class: 'persons-paper' },
      h('div', { class: 'persons-paper-row' }, markerSlot,
        h('span', { class: 'persons-paper-text' }, nameEl, h('span', { class: 'persons-paper-sample', text: tr('persons.preview.sample') }))),
      scale),
    caption);
  el.update = (p) => {
    const cur = { ...person, ...p };
    Object.assign(person, cur);
    title.textContent = tr('persons.preview.title', { name: cur.name || '…' });
    markerSlot.replaceChildren(personMarker(cur, { size: 'lg', label: true }));
    nameEl.textContent = cur.name;
    caption.textContent = `${markerText(cur.marker)} (${tr('persons.preview.tone')})`;
    scale.setAttribute('aria-label', tr('persons.preview.scale'));
    for (const s of scale.children) s.classList.toggle('is-current', Number(s.dataset.tone) === Number(cur.marker.tone));
  };
  el.update({});
  return el;
}
