import styles from './Toast.module.css';

export function Toast({ title, body, onDismiss }: { title: string; body?: string; onDismiss: () => void }) {
  return (
    <div className={styles.toast} role="status" onClick={onDismiss}>
      <strong>{title}</strong>
      {body && <span>{body}</span>}
    </div>
  );
}
