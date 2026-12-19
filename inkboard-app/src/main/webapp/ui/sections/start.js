// Section "Start" (start). STUB from the UI foundation (page shell only): the section builder fills in the cards
// (devices at a glance, today's meals and to-dos, next waste pickup, quick actions). See ui/README.md.
import { emptyState, h } from '../components/index.js';

/** Greeting key by the hour of the household's local time. */
export function greetingKey(hour) {
  if (hour < 11) return 'start.greeting.morning';
  if (hour < 18) return 'start.greeting.day';
  return 'start.greeting.evening';
}

export const routes = {
  '': (ctx) => {
    const now = ctx.now();
    const hour = Number(new Intl.DateTimeFormat('en-GB', { hour: '2-digit', hourCycle: 'h23', timeZone: ctx.timeZone }).format(now));
    const body = ctx.page({
      title: ctx.fmt.date(now, 'dayLong'),
      eyebrow: ctx.t(greetingKey(hour)),
      back: null,
      actions: [{ icon: 'person-circle', label: ctx.t('nav.account'), href: '#/account' }],
    });
    body.append(h('div', { class: 'start-cards' }, emptyState({ icon: 'house', title: ctx.t('start.stub.title'), text: ctx.t('common.stub.text') })));
  },
};
