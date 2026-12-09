import type { ReactNode } from 'react';
import { Logo, Watermark } from '../atoms/Logo';
import { SettingsMenu } from '../organisms/SettingsMenu';
import styles from './CenteredLayout.module.css';

/** Pre-session frame (boot, redirect, errors): centered content with the settings menu still reachable. */
export function CenteredLayout({ children }: { children: ReactNode }) {
  return (
    <div className={styles.layout}>
      <Watermark />
      <div className={styles.settings}><SettingsMenu /></div>
      <main className={styles.content}>
        <Logo size={96} />
        {children}
      </main>
    </div>
  );
}
