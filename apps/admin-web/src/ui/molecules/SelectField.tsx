import type { SelectHTMLAttributes } from 'react';
import { FormField, type FieldShellProps } from './FormField';
import styles from './SelectField.module.css';

interface SelectFieldProps extends FieldShellProps, Omit<SelectHTMLAttributes<HTMLSelectElement>, 'required'> {
  options: { value: string; label: string }[];
  /** Optional empty first option, for example "Select...". */
  placeholder?: string;
}

export function SelectField({ label, help, error, required, optionalLabel, options, placeholder, ...rest }: SelectFieldProps) {
  return (
    <FormField label={label} help={help} error={error} required={required} optionalLabel={optionalLabel}>
      {(control) => (
        <select className={styles.select} {...control} {...rest}>
          {placeholder && <option value="">{placeholder}</option>}
          {options.map((option) => (
            <option key={option.value} value={option.value}>{option.label}</option>
          ))}
        </select>
      )}
    </FormField>
  );
}
