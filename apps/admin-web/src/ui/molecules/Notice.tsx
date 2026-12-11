import type { ReactNode } from 'react';
import type { Tone } from '../atoms/Chip';
import styles from './Notice.module.css';

export function Notice({ tone = 'neutral', alert, children }: { tone?: Tone; alert?: boolean; children: ReactNode }) {
  return (
    <p className={`${styles.notice} ${styles[tone]}`} role={alert ? 'alert' : 'status'}>
      {children}
    </p>
  );
}
