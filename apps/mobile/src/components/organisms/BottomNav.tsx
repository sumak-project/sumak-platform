import React from 'react';
import { Pressable, View } from 'react-native';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { navCircleSize, navLift, radius, space } from '../../theme/tokens';
import { Icon } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';
import { NAV_TABS, type NavTab } from './navTabs';

interface BottomNavProps {
  /** null on screens that show the bar without a highlighted tab (Mantente Informado, Encuestas). */
  active: NavTab | null;
  onSelect: (tab: NavTab) => void;
}

/** Main-screen navigation: grey circles; the active tab is a raised brand circle with a bold label. */
export function BottomNav({ active, onSelect }: BottomNavProps) {
  const { colors } = useTheme();
  const { t } = useI18n();
  return (
    <View
      accessibilityRole="tablist"
      style={{
        flexDirection: 'row',
        justifyContent: 'space-around',
        alignItems: 'flex-end',
        backgroundColor: colors.surface,
        borderTopColor: colors.border,
        borderTopWidth: 1,
        paddingTop: space[3] + navLift,
        paddingBottom: space[2],
      }}
    >
      {NAV_TABS.map(({ tab, icon, label }) => {
        const selected = tab === active;
        return (
          <Pressable
            key={tab}
            accessibilityRole="tab"
            accessibilityLabel={t(label)}
            accessibilityState={{ selected }}
            onPress={() => onSelect(tab)}
            style={{ alignItems: 'center', gap: space[1], flex: 1, marginTop: selected ? -navLift : 0 }}
          >
            <View
              style={{
                width: navCircleSize,
                height: navCircleSize,
                borderRadius: radius.pill,
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: selected ? colors.brand : colors.navCircle,
                shadowColor: colors.shadow,
                shadowOpacity: selected ? 0.25 : 0,
                shadowRadius: 8,
                shadowOffset: { width: 0, height: 4 },
                elevation: selected ? 6 : 0,
              }}
            >
              <Icon name={icon} color={selected ? colors.onBrand : colors.navCircleIcon} />
            </View>
            <Typography
              variant="caption"
              style={{ color: selected ? colors.brand : colors.textMuted, fontWeight: selected ? '700' : '400' }}
            >
              {t(label)}
            </Typography>
          </Pressable>
        );
      })}
    </View>
  );
}
