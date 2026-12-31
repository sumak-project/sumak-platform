import type { TextareaHTMLAttributes } from 'react';
import { FormField, type FieldShellProps } from './FormField';
import styles from './FormField.module.css';

export interface TextAreaProps extends FieldShellProps, Omit<TextareaHTMLAttributes<HTMLTextAreaElement>, 'onChange' | 'value' | 'required'> {
  value: string;
  onChange: (value: string) => void;
}

export function TextArea({ label, help, error, required, optionalLabel, value, onChange, maxLength, ...rest }: TextAreaProps) {
  const counter = maxLength ? `${value.length} / ${maxLength}` : undefined;
  return (
    <FormField label={label} help={help} error={error} required={required} optionalLabel={optionalLabel} meta={counter}>
      {(control) => <textarea className={styles.control} {...control} {...rest} maxLength={maxLength} value={value} onChange={(e) => onChange(e.target.value)} />}
    </FormField>
  );
}
