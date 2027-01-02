import React from 'react';
import { Pressable, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { entrySize, space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Logo } from '../atoms/Logo';
import { Typography } from '../atoms/Typography';
import { LanguagePill } from '../molecules/LanguagePill';

function TopbarButton({ icon, label, onPress }: { icon: IconName; label: string; onPress: () => void }) {
  const { colors } = useTheme();
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={label} onPress={onPress} hitSlop={space[2]} style={{ padding: space[2] }}>
      <Icon name={icon} color={colors.primary} />
    </Pressable>
  );
}

interface TopbarProps {
  /** Screen title: announced to screen readers; the visible title is drawn by each screen. */
  title: string;
  /** The menu button opens the preferences (theme, language, text size). */
  onSettings: () => void;
  onLogout?: () => void;
  onBack?: () => void;
}

/** Reference app bar: menu or back, SUMAK logo with "Pedro Moncayo", language pill and, when signed in, logout. */
export function Topbar({ title, onSettings, onLogout, onBack }: TopbarProps) {
  const { colors } = useTheme();
  const { t } = useI18n();
  return (
    <SafeAreaView edges={['top']} style={{ backgroundColor: colors.bg }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[2], paddingHorizontal: space[3], paddingVertical: space[2] }}>
        {onBack
          ? <TopbarButton icon="back" label={t('back')} onPress={onBack} />
          : <TopbarButton icon="menu" label={t('entry_menu')} onPress={onSettings} />}
        <Logo size={entrySize.appBarLogo} />
        <Typography variant="heading" tone="primary" style={{ flex: 1, fontWeight: '700' }} numberOfLines={1} accessibilityLabel={title} accessibilityRole="header">
          {t('entry_app_bar_name')}
        </Typography>
        <LanguagePill />
        {onLogout && <TopbarButton icon="logout" label={t('logout')} onPress={onLogout} />}
      </View>
    </SafeAreaView>
  );
}
