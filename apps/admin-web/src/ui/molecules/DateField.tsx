import type { InputHTMLAttributes } from 'react';
import { FormField, type FieldShellProps } from './FormField';
import styles from './FormField.module.css';

export interface DateFieldProps extends FieldShellProps, Omit<InputHTMLAttributes<HTMLInputElement>, 'onChange' | 'value' | 'required' | 'type'> {
  /** ISO date (yyyy-mm-dd) or empty string. */
  value: string;
  onChange: (value: string) => void;
}

export function DateField({ label, help, error, required, optionalLabel, value, onChange, ...rest }: DateFieldProps) {
  return (
    <FormField label={label} help={help} error={error} required={required} optionalLabel={optionalLabel}>
      {(control) => <input type="date" className={styles.control} {...control} {...rest} value={value} onChange={(e) => onChange(e.target.value)} />}
    </FormField>
  );
}
