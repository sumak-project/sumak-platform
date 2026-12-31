import { TextArea } from './TextArea';
import { TextField } from './TextField';
import styles from './BilingualField.module.css';

export interface Bilingual { es: string; ki: string }

interface BilingualFieldProps {
  label: string;
  value: Bilingual;
  onChange: (value: Bilingual) => void;
  errors?: Partial<Record<keyof Bilingual, string>>;
  help?: string;
  multiline?: boolean;
  maxLength?: number;
  /** Visible words, overridable for localisation. */
  labels?: { es: string; ki: string; optional: string };
}

const DEFAULT_LABELS = { es: 'Español', ki: 'Kichwa', optional: 'optional' };

/** Spanish is required, Kichwa optional: the mobile app falls back to Spanish when Kichwa is empty. */
export function BilingualField({ label, value, onChange, errors, help, multiline, maxLength, labels = DEFAULT_LABELS }: BilingualFieldProps) {
  const Control = multiline ? TextArea : TextField;
  return (
    <fieldset className={styles.group}>
      <legend className={styles.legend}>{label}</legend>
      {help && <p className={styles.help}>{help}</p>}
      <div className={styles.pair}>
        <Control label={`${label} (${labels.es})`} required error={errors?.es} maxLength={maxLength} value={value.es} onChange={(es) => onChange({ ...value, es })} />
        <Control label={`${label} (${labels.ki})`} optionalLabel={labels.optional} error={errors?.ki} maxLength={maxLength} value={value.ki} onChange={(ki) => onChange({ ...value, ki })} />
      </div>
    </fieldset>
  );
}
