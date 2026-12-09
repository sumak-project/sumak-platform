import type { ReactNode } from 'react';
import { Watermark } from '../atoms/Logo';
import styles from './AppLayout.module.css';

/** Signed-in page frame: sidebar and topbar slots, faint logo behind, animated content area. */
export function AppLayout({ sidebar, topbar, pageKey, children }: { sidebar: ReactNode; topbar: ReactNode; pageKey: string; children: ReactNode }) {
  return (
    <div className={styles.layout}>
      <Watermark />
      {sidebar}
      <div className={styles.main}>
        {topbar}
        <main key={pageKey} className={styles.content}>{children}</main>
      </div>
    </div>
  );
}
