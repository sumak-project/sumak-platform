import styles from './FormErrorSummary.module.css';

export interface FormError { fieldId: string; message: string }

interface Props {
  errors: FormError[];
  /** Heading template; {count} is replaced. */
  title?: string;
}

/** Collects every validation error at the top; each entry moves focus to its field (recognition, accessibility). */
export function FormErrorSummary({ errors, title = 'Fix {count} item(s) before saving' }: Props) {
  if (errors.length === 0) return null;
  const focusField = (event: React.MouseEvent, fieldId: string) => {
    event.preventDefault();
    document.getElementById(fieldId)?.focus();
  };
  return (
    <div role="alert" className={styles.summary}>
      <p className={styles.title}>{title.replace('{count}', String(errors.length))}</p>
      <ul className={styles.list}>
        {errors.map((error) => (
          <li key={error.fieldId}>
            <a href={`#${error.fieldId}`} onClick={(event) => focusField(event, error.fieldId)}>{error.message}</a>
          </li>
        ))}
      </ul>
    </div>
  );
}
