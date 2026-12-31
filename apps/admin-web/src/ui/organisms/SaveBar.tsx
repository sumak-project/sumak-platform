import { useState } from 'react';
import { Button } from '../atoms/Button';
import { ConfirmDialog } from '../molecules/ConfirmDialog';
import styles from './SaveBar.module.css';

export type SaveStatus = 'idle' | 'saving' | 'saved' | 'error';

interface SaveBarProps {
  status: SaveStatus;
  dirty: boolean;
  errorMessage?: string;
  onSave: () => void;
  onPublish: () => void;
  onDiscard: () => void;
  /** Visible words, overridable for localisation. */
  labels?: Partial<typeof DEFAULT_LABELS>;
}

const DEFAULT_LABELS = {
  unsaved: 'Unsaved changes',
  saving: 'Saving...',
  saved: 'All changes saved',
  error: 'Could not save',
  saveDraft: 'Save draft',
  publish: 'Publish',
  discard: 'Discard changes',
  confirmPublish: 'Confirm publish',
  confirmDiscard: 'Confirm discard',
  publishTitle: 'Publish now?',
  publishMessage: 'Citizens will see this content in the app. You can unpublish it later.',
  discardTitle: 'Discard changes?',
  discardMessage: 'Your unsaved edits will be lost. This cannot be undone.',
  keepEditing: 'Keep editing',
};

/**
 * Visibility of system status (saving / saved / error / unsaved), a draft step before publishing,
 * and confirmation before the two consequential actions (publish, discard).
 */
export function SaveBar({ status, dirty, errorMessage, onSave, onPublish, onDiscard, labels }: SaveBarProps) {
  const t = { ...DEFAULT_LABELS, ...labels };
  const [pending, setPending] = useState<'publish' | 'discard' | null>(null);
  const message =
    status === 'saving' ? t.saving
      : status === 'error' ? (errorMessage ?? t.error)
        : dirty ? t.unsaved
          : status === 'saved' ? t.saved : '';
  const tone = status === 'error' ? styles.error : dirty ? styles.dirty : styles.ok;
  const busy = status === 'saving';
  return (
    <div className={styles.bar}>
      <p role="status" className={`${styles.status} ${tone}`}>{message}</p>
      <div className={styles.actions}>
        <Button variant="ghost" disabled={!dirty || busy} onClick={() => setPending('discard')}>{t.discard}</Button>
        <Button variant="secondary" disabled={!dirty || busy} onClick={onSave}>{t.saveDraft}</Button>
        <Button variant="primary" disabled={busy} onClick={() => setPending('publish')}>{t.publish}</Button>
      </div>
      {pending === 'publish' && (
        <ConfirmDialog title={t.publishTitle} message={t.publishMessage} confirmLabel={t.confirmPublish} cancelLabel={t.keepEditing}
          onCancel={() => setPending(null)} onConfirm={() => { setPending(null); onPublish(); }} />
      )}
      {pending === 'discard' && (
        <ConfirmDialog destructive title={t.discardTitle} message={t.discardMessage} confirmLabel={t.confirmDiscard} cancelLabel={t.keepEditing}
          onCancel={() => setPending(null)} onConfirm={() => { setPending(null); onDiscard(); }} />
      )}
    </div>
  );
}
