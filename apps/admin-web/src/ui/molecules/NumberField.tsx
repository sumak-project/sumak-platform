import type { InputHTMLAttributes } from 'react';
import { FormField, type FieldShellProps } from './FormField';
import styles from './FormField.module.css';

export interface NumberFieldProps extends FieldShellProps, Omit<InputHTMLAttributes<HTMLInputElement>, 'onChange' | 'value' | 'required' | 'type'> {
  /** null means empty. */
  value: number | null;
  onChange: (value: number | null) => void;
}

export function NumberField({ label, help, error, required, optionalLabel, value, onChange, ...rest }: NumberFieldProps) {
  return (
    <FormField label={label} help={help} error={error} required={required} optionalLabel={optionalLabel}>
      {(control) => (
        <input
          type="number"
          inputMode="decimal"
          className={styles.control}
          {...control}
          {...rest}
          value={value ?? ''}
          onChange={(e) => onChange(e.target.value === '' || Number.isNaN(e.target.valueAsNumber) ? null : e.target.valueAsNumber)}
        />
      )}
    </FormField>
  );
}
