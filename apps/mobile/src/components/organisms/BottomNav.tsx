import React from 'react';
import { Pressable, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import type { Section } from '../../sections/sections';
import { navHeight, radius, space } from '../../theme/tokens';
import { Icon } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

export function BottomNav({ sections, active, onSelect }: { sections: Section[]; active: string; onSelect: (id: string) => void }) {
  const { colors } = useTheme();
  const { t } = useI18n();
  return (
    <SafeAreaView edges={['bottom']} style={{ backgroundColor: colors.navBg, borderTopColor: colors.border, borderTopWidth: 1 }}>
      <View accessibilityRole="tablist" accessibilityLabel={t('nav_label')} style={{ flexDirection: 'row', minHeight: navHeight }}>
        {sections.map((section) => {
          const selected = section.id === active;
          const color = selected ? colors.navActiveText : colors.textMuted;
          return (
            <Pressable
              key={section.id}
              accessibilityRole="tab"
              accessibilityState={{ selected }}
              onPress={() => onSelect(section.id)}
              style={{ flex: 1, alignItems: 'center', justifyContent: 'center', gap: space[1], paddingHorizontal: space[1] }}
            >
              <View style={{ backgroundColor: selected ? colors.navActiveBg : 'transparent', borderRadius: radius.pill, paddingHorizontal: space[4], paddingVertical: space[1] }}>
                <Icon name={section.icon} color={color} />
              </View>
              <Typography variant="caption" numberOfLines={1} style={{ color, fontWeight: selected ? '600' : '400' }}>
                {t(section.label)}
              </Typography>
            </Pressable>
          );
        })}
      </View>
    </SafeAreaView>
  );
}
