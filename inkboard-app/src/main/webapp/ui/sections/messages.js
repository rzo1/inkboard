// Section "Nachrichten" (messages): owner-written texts for the Kindle (greetings, message of the day, reminders).
//   '#/messages'       list: server-rendered thumbnail, title, schedule summary, state, tags, addressees, enabled switch
//   '#/messages/new'   detail of a new message
//   '#/messages/<id>'  detail: rich-text editor (the existing component of the old app), preview through the server's
//                      renderer, title, tags, addressees, schedule, danger zone
// User strings only ever go into the DOM as text.
import { h, icon, emptyState, loadInto, filterChips, personMarker, toast } from '../components/index.js';
import { fetchPng } from './messages/png.js';
import { renderDetail } from './messages/detail.js';
import {
  THUMB, addresseePersons, allTags, filterMessages, messageState, previewLocale, scheduleSummary, sortMessages,
} from './messages/model.js';

const API = '/api/admin/messages';
const enc = encodeURIComponent;
/** Thumbnails load at most this many at a time (a household has a handful of messages; the renderer is shared). */
const THUMB_CONCURRENCY = 3;

const STATE_CHIP = {
  active: { tone: 'ok', icon: 'check-circle-fill', key: 'messages.state.active' },
  waiting: { tone: 'muted', icon: 'clock', key: 'messages.state.waiting' },
  off: { tone: 'muted', icon: 'eye-slash', key: 'messages.state.off' },
};

function stateChip(ctx, message) {
  const s = STATE_CHIP[messageState(message)];
  return h('span', { class: ['ui-chip', `is-${s.tone}`, 'messages-state'] }, icon(s.icon), h('span', { text: ctx.t(s.key) }));
}

/** Loads thumbnails one queue per page; aborted with the page, object URLs revoked on cleanup. */
function thumbLoader(ctx) {
  const urls = [];
  const queue = [];
  let running = 0;
  ctx.onCleanup(() => {
    queue.length = 0;
    for (const u of urls) URL.revokeObjectURL(u);
  });
  const pump = () => {
    while (running < THUMB_CONCURRENCY && queue.length) {
      const { message, frame } = queue.shift();
      running += 1;
      fetchPng(ctx, 'GET', `${API}/${enc(message.id)}/preview.png`, {
        query: { w: THUMB.w, h: THUMB.h, locale: previewLocale(ctx.lang) },
        signal: ctx.signal,
      }).then(({ url }) => {
        if (ctx.signal.aborted) {
          URL.revokeObjectURL(url);
          return;
        }
        urls.push(url);
        frame.replaceChildren(h('img', { src: url, alt: '', width: 536, height: 268, decoding: 'async' }));
        frame.classList.remove('is-loading');
      }).catch((err) => {
        if (err?.name === 'AbortError' || ctx.signal.aborted) return;
        frame.classList.remove('is-loading');
        frame.classList.add('is-failed');
        frame.replaceChildren(icon('image'));
      }).finally(() => {
        running -= 1;
        pump();
      });
    }
  };
  return (message, frame) => {
    queue.push({ message, frame });
    pump();
  };
}

function messageItem(ctx, message, persons, loadThumb, onToggle) {
  const href = ctx.href('messages', message.id);
  const frame = h('span', { class: 'messages-thumb is-loading', 'aria-hidden': 'true' });
  loadThumb(message, frame);
  const addressees = addresseePersons(persons, message.addressees);
  const meta = h('span', { class: 'messages-meta' },
    stateChip(ctx, message),
    (message.tags ?? []).map((tag) => h('span', { class: 'ui-chip messages-tag' }, icon('tag'), h('span', { text: tag }))),
    addressees.length
      ? h('span', { class: 'messages-for' },
        h('span', { class: 'visually-hidden', text: ctx.t('messages.list.for') }),
        addressees.map((p) => h('span', { class: 'messages-person' }, personMarker(p, { size: 'sm' }), h('span', { text: p.name }))))
      : null);
  const toggleId = `messages-toggle-${message.id}`;
  const toggle = h('input', {
    type: 'checkbox', role: 'switch', class: 'ui-switch', id: toggleId, checked: !!message.enabled,
    'aria-label': ctx.t('messages.list.toggle', { title: message.title }),
    on: { change: (e) => onToggle(message, e.currentTarget) },
  });
  return h('li', { class: ['messages-item', !message.enabled && 'is-off'], dataset: { id: message.id } },
    h('a', { class: 'messages-link', href },
      frame,
      h('span', { class: 'messages-text' },
        h('span', { class: 'messages-title', text: message.title }),
        h('span', { class: 'messages-sub' }, icon('clock'), h('span', { text: scheduleSummary(message.schedule, { fmt: ctx.fmt, t: ctx.t }) })),
        meta),
),
    // the label is the 44 px target around the switch (its name comes from aria-label)
    h('label', { class: 'ui-checkrow messages-switch', for: toggleId }, toggle));
}

async function renderList(ctx) {
  const body = ctx.page({
    title: ctx.t(ctx.section.titleKey),
    actions: [{ icon: 'plus-lg', label: ctx.t('messages.new'), href: ctx.href('messages', 'new'), attrs: { id: 'messages-add' } }],
  });
  body.classList.add('messages-page');
  const content = h('div', { class: 'messages-list-wrap' });
  body.append(content);
  await loadInto(content, () => Promise.all([
    ctx.api.request('GET', API, { query: { zone: ctx.timeZone }, signal: ctx.signal }),
    ctx.data.persons().catch(() => []),
  ]), ([messages, persons]) => {
    let items = sortMessages(messages ?? [], ctx.lang);
    if (!items.length) {
      content.append(emptyState({
        icon: 'chat-heart',
        title: ctx.t('messages.empty.title'),
        text: ctx.t('messages.empty.text'),
        action: { label: ctx.t('messages.new'), href: ctx.href('messages', 'new'), icon: 'plus-lg' },
      }));
      return;
    }
    const loadThumb = thumbLoader(ctx);
    let filter = ctx.query.get('filter') || 'all';
    const tags = allTags(items, ctx.lang);
    if (filter !== 'all' && filter !== 'active' && filter !== 'off' && !tags.includes(filter.replace(/^tag:/, ''))) filter = 'all';
    const listEl = h('ul', { class: 'messages-list', 'aria-label': ctx.t(ctx.section.titleKey) });
    const empty = h('p', { class: 'messages-nomatch', hidden: true, text: ctx.t('messages.filter.none') });

    async function toggle(message, input) {
      const enabled = input.checked;
      input.disabled = true;
      try {
        const saved = await ctx.api.request('PATCH', `${API}/${enc(message.id)}`, { body: { enabled }, query: { zone: ctx.timeZone } });
        replaceItem(saved);
        toast(ctx.t(enabled ? 'messages.toggled.on' : 'messages.toggled.off', { title: saved.title }), {
          kind: 'success',
          onUndo: async () => {
            try {
              replaceItem(await ctx.api.request('PATCH', `${API}/${enc(message.id)}`, { body: { enabled: !enabled }, query: { zone: ctx.timeZone } }));
            } catch (err) {
              ctx.handleError(err);
            }
          },
        });
      } catch (err) {
        if (input.isConnected) {
          input.checked = !enabled;
          input.disabled = false;
        }
        if (err?.kind === 'not_found') {
          toast(ctx.t('messages.gone'), { kind: 'error' });
          ctx.rerender();
        } else ctx.handleError(err);
      }
    }

    function replaceItem(saved) {
      items = items.map((m) => (m.id === saved.id ? saved : m));
      const old = listEl.querySelector(`li[data-id="${CSS.escape(String(saved.id))}"]`);
      if (!old) return;
      const hadFocus = old.contains(document.activeElement);
      const next = messageItem(ctx, saved, persons, loadThumb, toggle);
      old.replaceWith(next);
      if (hadFocus) next.querySelector('input')?.focus();
      draw();
    }

    /** Shows the items of the current filter (all items stay in the DOM, so a toggle keeps its place). */
    function draw() {
      const ids = new Set(filterMessages(items, filter).map((m) => String(m.id)));
      for (const li of listEl.children) li.hidden = !ids.has(li.dataset.id);
      empty.hidden = ids.size > 0;
    }

    const chips = filterChips({
      label: ctx.t('messages.filter.label'),
      scroll: true,
      value: filter,
      options: [
        { value: 'all', label: ctx.t('messages.filter.all'), count: items.length },
        { value: 'active', label: ctx.t('messages.filter.active') },
        { value: 'off', label: ctx.t('messages.filter.off') },
        ...tags.map((tag) => ({ value: `tag:${tag}`, label: tag, icon: 'tag' })),
      ],
      onChange: (v) => {
        filter = v;
        draw();
      },
    });
    content.append(
      h('p', { class: 'messages-intro', text: ctx.t('messages.intro') }),
      chips, listEl, empty);
    listEl.replaceChildren(...items.map((m) => messageItem(ctx, m, persons, loadThumb, toggle)));
    draw();
  }, { signal: ctx.signal, rows: 4 });
}

export const routes = {
  '': (ctx) => renderList(ctx),
  new: (ctx) => renderDetail(ctx, null),
  ':id': (ctx) => renderDetail(ctx, ctx.params.id),
};
