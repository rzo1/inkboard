// Section "Nachrichten" (messages). STUB from the UI foundation: the section builder replaces this file.
// Contract (ui/README.md): export `routes` = { pattern: (ctx) => void | cleanup }, patterns relative to '#/messages'.
import { emptyState } from '../components/index.js';

export const routes = {
  '': (ctx) => {
    const body = ctx.page({ title: ctx.t(ctx.section.titleKey) });
    body.append(emptyState({
      icon: ctx.section.icon,
      title: ctx.t('messages.stub.title'),
      text: ctx.t('common.stub.text'),
      action: ctx.section.legacy ? { label: ctx.t('common.legacy.open'), href: `../#/${ctx.section.legacy}`, icon: 'box-arrow-up-right' } : null,
    }));
  },
};
