import type { InputHTMLAttributes } from 'react';
import { FormField, type FieldShellProps } from './FormField';
import styles from './FormField.module.css';

export interface TextFieldProps extends FieldShellProps, Omit<InputHTMLAttributes<HTMLInputElement>, 'onChange' | 'value' | 'required'> {
  value: string;
  onChange: (value: string) => void;
}

export function TextField({ label, help, error, required, optionalLabel, value, onChange, ...rest }: TextFieldProps) {
  return (
    <FormField label={label} help={help} error={error} required={required} optionalLabel={optionalLabel}>
      {(control) => <input type="text" className={styles.control} {...control} {...rest} value={value} onChange={(e) => onChange(e.target.value)} />}
    </FormField>
  );
}
