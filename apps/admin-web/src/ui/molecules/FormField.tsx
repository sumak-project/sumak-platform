import { useId, type ReactNode } from 'react';
import styles from './FormField.module.css';

export interface FieldControlProps {
  id: string;
  required?: boolean;
  'aria-invalid'?: true;
  'aria-describedby'?: string;
}

export interface FieldShellProps {
  label: string;
  /** Recognition over recall: say what the field is for, shown below the control. */
  help?: string;
  /** Plain-language, actionable message; shown inline and announced as an alert. */
  error?: string;
  required?: boolean;
  /** Mark an optional field in words, not only by omission. */
  optionalLabel?: string;
}

interface FormFieldProps extends FieldShellProps {
  children: (control: FieldControlProps) => ReactNode;
  /** Extra text shown on the right of the label row (for example a character counter). */
  meta?: ReactNode;
}

/** Shared shell of every form control: label, required marker, help text and inline error. */
export function FormField({ label, help, error, required, optionalLabel, meta, children }: FormFieldProps) {
  const id = useId();
  const helpId = `${id}-help`;
  const errorId = `${id}-error`;
  const describedBy = [help && helpId, error && errorId].filter(Boolean).join(' ') || undefined;
  return (
    <div className={styles.field}>
      <div className={styles.labelRow}>
        <label htmlFor={id} className={styles.label}>
          {label}
          {required && <span className={styles.required} aria-hidden="true"> *</span>}
          {!required && optionalLabel && <span className={styles.optional}> ({optionalLabel})</span>}
        </label>
        {meta && <span className={styles.meta}>{meta}</span>}
      </div>
      {children({ id, required, 'aria-invalid': error ? true : undefined, 'aria-describedby': describedBy })}
      {help && <p id={helpId} className={styles.help}>{help}</p>}
      {error && <p id={errorId} role="alert" className={styles.error}>{error}</p>}
    </div>
  );
}
