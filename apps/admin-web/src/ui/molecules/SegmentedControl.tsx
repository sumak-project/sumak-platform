import type { IconName } from '../atoms/Icon';
import { Icon } from '../atoms/Icon';
import styles from './SegmentedControl.module.css';

interface Option<T extends string> {
  value: T;
  label: string;
  /** Full accessible name when the visible label is only a glyph. */
  title?: string;
  icon?: IconName;
}

interface SegmentedControlProps<T extends string> {
  legend: string;
  name: string;
  value: T;
  options: Option<T>[];
  onChange: (value: T) => void;
}

/** Radio group styled as segments: native keyboard behaviour (arrows) and screen-reader semantics. */
export function SegmentedControl<T extends string>({ legend, name, value, options, onChange }: SegmentedControlProps<T>) {
  return (
    <fieldset className={styles.field}>
      <legend className={styles.legend}>{legend}</legend>
      <div className={styles.group}>
        {options.map((option) => (
          <label key={option.value} className={styles.option}>
            <input
              className="sr-only"
              type="radio"
              name={name}
              value={option.value}
              aria-label={option.title}
              checked={option.value === value}
              onChange={() => onChange(option.value)}
            />
            <span className={styles.face} title={option.title}>
              {option.icon && <Icon name={option.icon} size={16} />}
              {option.label}
            </span>
          </label>
        ))}
      </div>
    </fieldset>
  );
}
