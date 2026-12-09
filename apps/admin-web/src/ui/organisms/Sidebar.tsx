import { useT } from '../../i18n/I18nContext';
import { Icon, type IconName } from '../atoms/Icon';
import { Logo } from '../atoms/Logo';
import styles from './Sidebar.module.css';

export interface NavEntry {
  id: string;
  label: string;
  icon: IconName;
}

interface SidebarProps {
  items: NavEntry[];
  activeId: string;
  onSelect: (id: string) => void;
  /** Mobile drawer state; on wide screens the sidebar is always visible. */
  open: boolean;
  onClose: () => void;
}

export function Sidebar({ items, activeId, onSelect, open, onClose }: SidebarProps) {
  const t = useT();
  return (
    <>
      <div className={`${styles.scrim} ${open ? styles.scrimOpen : ''}`} onClick={onClose} aria-hidden="true" />
      <aside className={`${styles.sidebar} ${open ? styles.open : ''}`}>
        <div className={styles.brand}>
          <Logo size={44} decorative />
          <div className={styles.brandText}>
            <span className={styles.name}>{t('app_name')}</span>
            <span className={styles.subtitle}>{t('app_admin')}</span>
          </div>
        </div>
        <nav aria-label={t('nav_label')} className={styles.nav}>
          {items.map((item) => (
            <button
              key={item.id}
              type="button"
              className={`${styles.item} ${item.id === activeId ? styles.active : ''}`}
              aria-current={item.id === activeId ? 'page' : undefined}
              onClick={() => {
                onSelect(item.id);
                onClose();
              }}
            >
              <Icon name={item.icon} />
              <span>{item.label}</span>
            </button>
          ))}
        </nav>
        <p className={styles.tagline}>{t('app_tagline')}</p>
      </aside>
    </>
  );
}
