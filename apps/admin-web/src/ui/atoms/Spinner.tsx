import { useT } from '../../i18n/I18nContext';
import styles from './Spinner.module.css';

export function Spinner({ size = 28 }: { size?: number }) {
  const t = useT();
  return <span className={styles.spinner} style={{ width: size, height: size }} role="status" aria-label={t('loading')} />;
}
