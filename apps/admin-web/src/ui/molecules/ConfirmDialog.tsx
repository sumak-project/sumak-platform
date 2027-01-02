import { useEffect, useId, useRef } from 'react';
import { Button } from '../atoms/Button';
import { Dialog } from './Dialog';
import styles from './ConfirmDialog.module.css';

interface ConfirmDialogProps {
  title: string;
  message: string;
  confirmLabel: string;
  cancelLabel: string;
  destructive?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}

/** Error prevention: irreversible or public actions need an explicit second step; focus starts on the safe choice. */
export function ConfirmDialog({ title, message, confirmLabel, cancelLabel, destructive, onConfirm, onCancel }: ConfirmDialogProps) {
  const titleId = useId();
  const bodyId = useId();
  const cancelRef = useRef<HTMLDivElement>(null);
  useEffect(() => cancelRef.current?.querySelector('button')?.focus(), []);
  return (
    <Dialog titleId={titleId} bodyId={bodyId} onDismiss={onCancel}>
      <h2 id={titleId}>{title}</h2>
      <p id={bodyId}>{message}</p>
      <div ref={cancelRef} className={styles.actions}>
        <Button variant="secondary" onClick={onCancel}>{cancelLabel}</Button>
        <Button variant="primary" data-destructive={destructive ? 'true' : undefined} onClick={onConfirm}>{confirmLabel}</Button>
      </div>
    </Dialog>
  );
}
