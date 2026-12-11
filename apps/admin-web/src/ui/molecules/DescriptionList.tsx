import type { ReactNode } from 'react';
import styles from './DescriptionList.module.css';

export interface DescriptionItem {
  label: string;
  values: { text: string; hint?: string }[];
  /** Raw codes and identifiers use the code font. */
  code?: boolean;
  empty: string;
}

export function DescriptionList({ items }: { items: DescriptionItem[] }): ReactNode {
  return (
    <dl className={styles.list}>
      {items.map(({ label, values, code, empty }) => (
        <div key={label} className={styles.row}>
          <dt className={styles.term}>{label}</dt>
          <dd className={styles.values}>
            {(values.length ? values : [{ text: empty }]).map(({ text, hint }) => (
              <span key={text} className={styles.value}>
                <span className={code ? styles.code : undefined}>{text}</span>
                {hint && <small className={styles.hint}>{hint}</small>}
              </span>
            ))}
          </dd>
        </div>
      ))}
    </dl>
  );
}
