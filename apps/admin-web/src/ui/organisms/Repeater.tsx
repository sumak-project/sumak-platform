import type { ReactNode } from 'react';
import { Button, IconButton } from '../atoms/Button';
import styles from './Repeater.module.css';

interface RepeaterProps<T> {
  legend: string;
  rows: T[];
  onChange: (rows: T[]) => void;
  newRow: () => T;
  renderRow: (row: T, index: number) => ReactNode;
  addLabel: string;
  maxRows?: number;
  /** Button names, overridable for localisation. */
  labels?: { moveUp: string; moveDown: string; remove: string };
}

const DEFAULT_LABELS = { moveUp: 'Move up', moveDown: 'Move down', remove: 'Remove' };

/** Ordered list of editable rows with add, remove and keyboard-reachable reordering (no drag and drop required). */
export function Repeater<T>({ legend, rows, onChange, newRow, renderRow, addLabel, maxRows, labels = DEFAULT_LABELS }: RepeaterProps<T>) {
  const move = (from: number, to: number) => {
    const next = [...rows];
    const [item] = next.splice(from, 1);
    next.splice(to, 0, item);
    onChange(next);
  };
  return (
    <fieldset className={styles.group}>
      <legend className={styles.legend}>{legend}</legend>
      <ol className={styles.list}>
        {rows.map((row, index) => (
          <li key={index} className={styles.row}>
            <div className={styles.content}>{renderRow(row, index)}</div>
            <div className={styles.actions}>
              <IconButton icon="arrow-up" label={`${labels.moveUp} ${index + 1}`} disabled={index === 0} onClick={() => move(index, index - 1)} />
              <IconButton icon="arrow-down" label={`${labels.moveDown} ${index + 1}`} disabled={index === rows.length - 1} onClick={() => move(index, index + 1)} />
              <IconButton icon="trash" label={`${labels.remove} ${index + 1}`} onClick={() => onChange(rows.filter((_, i) => i !== index))} />
            </div>
          </li>
        ))}
      </ol>
      <Button variant="secondary" icon="plus" disabled={maxRows !== undefined && rows.length >= maxRows} onClick={() => onChange([...rows, newRow()])}>{addLabel}</Button>
    </fieldset>
  );
}
