import { useT } from '../../i18n/I18nContext';
import { Icon, type IconName } from '../../ui/atoms/Icon';
import { Card } from '../../ui/molecules/Card';
import styles from './SectionPlaceholder.module.css';

export function SectionPlaceholder({ icon, title }: { icon: IconName; title: string }) {
  const t = useT();
  return (
    <Card>
      <div className={styles.box} role="status">
        <span className={styles.badge}><Icon name={icon} size={28} /></span>
        <h2 className={styles.title}>{title}</h2>
        <p>{t('under_construction')}</p>
        <p className={styles.hint}>{t('under_construction_hint')}</p>
      </div>
    </Card>
  );
}
