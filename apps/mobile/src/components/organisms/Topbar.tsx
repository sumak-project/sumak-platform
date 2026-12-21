import React from 'react';
import { Pressable, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

function TopbarButton({ icon, label, onPress }: { icon: IconName; label: string; onPress: () => void }) {
  const { colors } = useTheme();
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={label} onPress={onPress} hitSlop={space[2]} style={{ padding: space[2] }}>
      <Icon name={icon} color={colors.textMuted} />
    </Pressable>
  );
}

interface TopbarProps {
  title: string;
  onSettings: () => void;
  onLogout?: () => void;
  onBack?: () => void;
}

export function Topbar({ title, onSettings, onLogout, onBack }: TopbarProps) {
  const { colors } = useTheme();
  const { t } = useI18n();
  return (
    <SafeAreaView edges={['top']} style={{ backgroundColor: colors.navBg, borderBottomColor: colors.border, borderBottomWidth: 1 }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', paddingHorizontal: space[4], paddingVertical: space[2] }}>
        {onBack && <TopbarButton icon="back" label={t('back')} onPress={onBack} />}
        <Typography variant="heading" style={{ flex: 1 }} numberOfLines={1} accessibilityRole="header">{title}</Typography>
        <TopbarButton icon="settings" label={t('settings')} onPress={onSettings} />
        {onLogout && <TopbarButton icon="logout" label={t('logout')} onPress={onLogout} />}
      </View>
    </SafeAreaView>
  );
}
