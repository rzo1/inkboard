// Einstellungen › Sicherung: downloads a logical backup of the database (GET /api/admin/backup, gzip SQL) and
// explains the restore. The answer is fetched first and saved only when it is a backup: an error (409 another backup
// is running, 500 backup_failed, 503) is shown instead of being saved as the "backup" file.

import { h, group, card, button, toast, errorText, icon } from '../../components/index.js';
import { backupFileName } from './model.js';
import { fetchRaw, saveBlob } from './net.js';

/** The restore command of the README ("Backup and restore"), with the file name of the last download. */
export function restoreCommand(name) {
  return `gunzip -c ${name} \\\n  | docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U inkboard -d inkboard`;
}

/** The message of a failed backup download. */
export function backupError(ctx, err) {
  // 409 without `current` arrives as kind 'busy': here it means another backup is being created
  if (err?.kind === 'busy' || (err?.kind === 'conflict' && err?.status === 409)) return ctx.t('settings.backup.busy');
  if (err?.code === 'backup_failed') return ctx.t('settings.backup.failed');
  return errorText(err);
}

/** '#/settings/backup' */
export function backupPage(ctx) {
  const body = ctx.page({ title: ctx.t('settings.backup.title') });
  const statusLine = h('p', { class: 'settings-backup-status', role: 'status', 'aria-live': 'polite' });
  const alert = h('p', { class: 'settings-backup-error', role: 'alert', hidden: true });
  const command = h('pre', { class: 'settings-code ui-mono', tabindex: '0', 'aria-label': ctx.t('settings.backup.commandLabel'), text: restoreCommand('inkboard-backup-….sql.gz') });
  let running = false;
  const download = button({
    label: ctx.t('settings.backup.download'), kind: 'primary', icon: 'download', block: true, attrs: { id: 'settings-backup-download' },
    onClick: async () => {
      if (running) return;
      running = true;
      download.disabled = true;
      download.setAttribute('aria-busy', 'true');
      alert.hidden = true;
      statusLine.textContent = ctx.t('settings.backup.running');
      try {
        const res = await fetchRaw(ctx, '/api/admin/backup', { accept: 'application/gzip', signal: ctx.signal });
        const name = backupFileName(res.headers.get('Content-Disposition'));
        const blob = await res.blob();
        if (ctx.signal.aborted) return;
        saveBlob(blob, name);
        statusLine.textContent = ctx.t('settings.backup.done', { name });
        command.textContent = restoreCommand(name);
        toast(ctx.t('settings.backup.done', { name }), { kind: 'success' });
      } catch (err) {
        if (err?.name === 'AbortError' || ctx.signal.aborted) return;
        statusLine.textContent = '';
        alert.replaceChildren(icon('exclamation-triangle-fill'), h('span', { text: backupError(ctx, err) }));
        alert.hidden = false;
      } finally {
        running = false;
        if (download.isConnected) {
          download.disabled = false;
          download.removeAttribute('aria-busy');
        }
      }
    },
  });

  body.append(
    card({
      title: ctx.t('settings.backup.downloadTitle'), icon: 'database', class: 'settings-backup-card',
      children: [
        h('p', { text: ctx.t('settings.backup.what') }),
        h('div', { class: 'settings-keynote' }, icon('key'), h('p', { text: ctx.t('settings.backup.key') })),
        download, statusLine, alert,
      ],
    }),
    group({
      title: ctx.t('settings.backup.restoreTitle'),
      id: 'settings-restore',
      footer: ctx.t('settings.backup.restoreFoot'),
      children: h('div', { class: 'settings-restore' },
        h('ol', { class: 'settings-steps' },
          h('li', { text: ctx.t('settings.backup.step1') }),
          h('li', {}, h('span', { text: ctx.t('settings.backup.step2') }), command),
          h('li', { text: ctx.t('settings.backup.step3') }),
          h('li', { text: ctx.t('settings.backup.step4') }))),
    }),
  );
}
