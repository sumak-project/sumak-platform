import { useEffect, useId, useRef, useState } from 'react';
import { LANGUAGES } from '../../i18n';
import { useT } from '../../i18n/I18nContext';
import { TEXT_SIZES, THEMES, usePreferences } from '../../preferences/PreferencesContext';
import { IconButton } from '../atoms/Button';
import { SegmentedControl } from '../molecules/SegmentedControl';
import styles from './SettingsMenu.module.css';

const THEME_ICONS = { system: 'system', light: 'sun', dark: 'moon' } as const;

/** Theme, language and text size. Available before and after sign-in; stored in this browser only. */
export function SettingsMenu() {
  const t = useT();
  const { theme, language, textSize, setTheme, setLanguage, setTextSize } = usePreferences();
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  const panelId = useId();

  useEffect(() => {
    if (!open) return;
    const onKey = (event: KeyboardEvent) => event.key === 'Escape' && setOpen(false);
    const onPointer = (event: PointerEvent) => !root.current?.contains(event.target as Node) && setOpen(false);
    document.addEventListener('keydown', onKey);
    document.addEventListener('pointerdown', onPointer);
    return () => {
      document.removeEventListener('keydown', onKey);
      document.removeEventListener('pointerdown', onPointer);
    };
  }, [open]);

  return (
    <div ref={root} className={styles.root}>
      <IconButton icon="settings" label={t('settings')} aria-expanded={open} aria-controls={panelId} onClick={() => setOpen(!open)} />
      {open && (
        <div id={panelId} className={styles.panel} role="group" aria-label={t('settings')}>
          <SegmentedControl
            legend={t('settings_theme')}
            name="theme"
            value={theme}
            onChange={setTheme}
            options={THEMES.map((value) => ({ value, icon: THEME_ICONS[value], label: t(`settings_theme_${value}`) }))}
          />
          <SegmentedControl
            legend={t('settings_language')}
            name="language"
            value={language}
            onChange={setLanguage}
            options={LANGUAGES.map((value) => ({ value, label: t(`settings_language_${value}`) }))}
          />
          <SegmentedControl
            legend={t('settings_text_size')}
            name="text-size"
            value={textSize}
            onChange={setTextSize}
            options={TEXT_SIZES.map((value) => ({ value, label: 'Aa', title: t(`settings_text_size_${value}`) }))}
          />
          <p className={styles.note}>{t('settings_note')}</p>
        </div>
      )}
    </div>
  );
}
