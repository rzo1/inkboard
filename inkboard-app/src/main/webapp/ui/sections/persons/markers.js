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
 * @param {object} o
 * @param {Array<{tone: number, style: string, takenBy: string|null}>} o.markers GET /api/admin/persons/markers
 * @param {{id: string, shortLabel: string, marker: {tone: number, style: string}}} o.person the edited person
 * @param {Array<object>} o.persons all persons (owner labels)
 * @param {(marker: {tone: number, style: string}) => void} [o.onChange]
 * @returns {HTMLElement & {setLabel: (label: string) => void, value: () => object|null}}
 */
export function markerPicker(o) {
  const own = markerKey(o.person.marker);
  const byId = new Map((o.persons ?? []).map((p) => [String(p.id), p]));
  const name = 'marker';
  const freeLabels = [];
  const groups = groupMarkers(o.markers);
  // the person's own marker may be missing from the list (an older marker outside the set): keep it selectable
  if (own && !groups.some((g) => g.markers.some((m) => markerKey(m) === own))) {
    const mine = { ...o.person.marker, takenBy: String(o.person.id) };
    const same = groups.find((g) => g.style === mine.style);
    if (same) same.markers.unshift(mine);
    else groups.unshift({ style: mine.style, markers: [mine] });
  }
  const sets = groups.map((g) => {
    const legendId = uid('persons-style');
    return h('fieldset', { class: 'persons-style', 'aria-labelledby': legendId },
      h('legend', { id: legendId, class: 'persons-style-name', text: tr(`persons.style.${g.style}`) }),
      h('div', { class: 'persons-swatches' }, g.markers.map((m) => {
        const key = markerKey(m);
        const mine = key === own;
        const owner = !mine && m.takenBy != null ? byId.get(String(m.takenBy)) : null;
        const taken = !mine && m.takenBy != null && String(m.takenBy) !== String(o.person.id);
        const id = uid('persons-mk');
        const badge = personMarker({ shortLabel: taken ? owner?.shortLabel ?? '' : o.person.shortLabel, marker: m }, { size: 'lg' });
        if (!taken) freeLabels.push(badge.querySelector('.ui-person-label'));
        const text = taken
          ? tr('persons.marker.takenBy', { style: tr(`persons.style.${m.style}`), tone: m.tone, name: owner?.name ?? tr('persons.marker.other') })
          : tr('persons.marker.option', { style: tr(`persons.style.${m.style}`), tone: m.tone });
        return h('span', { class: ['persons-swatch', taken && 'is-taken'] },
          h('input', { type: 'radio', class: 'visually-hidden', id, name, value: key, checked: mine, disabled: taken,
            on: { change: (e) => e.currentTarget.checked && o.onChange?.(parseMarkerKey(key)) } }),
          h('label', { for: id, title: text }, badge, h('span', { class: 'visually-hidden', text })));
      })));
  });
  const el = h('div', { class: 'persons-picker' }, sets);
  el.setLabel = (label) => {
    for (const l of freeLabels) l.textContent = [...String(label ?? '')].slice(0, 3).join('');
  };
  el.value = () => parseMarkerKey(el.querySelector(`input[name="${name}"]:checked`)?.value);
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
