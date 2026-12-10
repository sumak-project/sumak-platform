import { useT } from '../../i18n/I18nContext';
import { Button, IconButton } from '../atoms/Button';
import { SettingsMenu } from './SettingsMenu';
import styles from './Topbar.module.css';

interface TopbarProps {
  title: string;
  username: string;
  onToggleNav: () => void;
  onLogout: () => void;
}

export function Topbar({ title, username, onToggleNav, onLogout }: TopbarProps) {
  const t = useT();
  return (
    <header className={styles.topbar}>
      <IconButton icon="menu" label={t('nav_open')} className={styles.menu} onClick={onToggleNav} />
      <h1 className={styles.title}>{title}</h1>
      <div className={styles.actions}>
        <SettingsMenu />
        <span className={styles.user} title={t('account_menu')}>
          <span className={styles.avatar} aria-hidden="true">{username.slice(0, 1).toUpperCase()}</span>
          <span className={styles.username}>{username}</span>
        </span>
        <Button variant="ghost" icon="logout" onClick={onLogout}>
          <span className={styles.logoutLabel}>{t('logout')}</span>
        </Button>
      </div>
    </header>
  );
}
