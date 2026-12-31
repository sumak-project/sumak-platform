import React from 'react';
import { Pressable, View } from 'react-native';
import { Icon } from '../../../components/atoms/Icon';
import { Typography } from '../../../components/atoms/Typography';
import { useI18n } from '../../../i18n/I18nContext';
import { useTheme } from '../../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../../theme/tokens';
import { localize, type Program } from '../votingRepository';
import { tintColor } from './tint';

interface ProgramCardProps {
  program: Program;
  /** 1-based priority when picked, null otherwise. */
  priority: number | null;
  onToggle: () => void;
  onDetails: () => void;
}

/** Selectable priority option: green border, check badge and p1..p3 badge when picked. */
export function ProgramCard({ program, priority, onToggle, onDetails }: ProgramCardProps) {
  const { colors } = useTheme();
  const { t, language } = useI18n();
  const title = localize(program.title, language);
  const picked = priority !== null;
  return (
    <Pressable
      accessibilityRole="checkbox"
      accessibilityLabel={`${title}${picked ? `. ${t('vote_selected', { n: priority })}` : ''}`}
      accessibilityState={{ checked: picked }}
      onPress={onToggle}
      style={({ pressed }) => ({
        flexDirection: 'row',
        gap: space[3],
        padding: space[4],
        backgroundColor: picked ? colors.positiveSoft : colors.surface,
        borderColor: picked ? colors.positive : colors.border,
        borderWidth: picked ? 2 : 1,
        borderRadius: radius.xl,
        opacity: pressed ? 0.9 : 1,
      })}
    >
      <View>
        <View
          style={{
            width: controlHeight + space[2],
            height: controlHeight + space[2],
            borderRadius: radius.lg,
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: tintColor(colors, program.tint),
          }}
        >
          <Icon name={program.icon} color={colors.brand} size={28} />
        </View>
        {picked && (
          <View
            style={{
              position: 'absolute',
              right: -space[1],
              bottom: -space[1],
              width: space[5],
              height: space[5],
              borderRadius: radius.pill,
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: colors.positive,
            }}
          >
            <Icon name="check" color={colors.onPositive} size={14} />
          </View>
        )}
      </View>
      <View style={{ flex: 1, gap: space[2] }}>
        <View style={{ flexDirection: 'row', alignItems: 'flex-start', gap: space[2] }}>
          <Typography variant="heading" style={{ flex: 1, fontWeight: '700' }}>{title}</Typography>
          {picked && (
            <View style={{ backgroundColor: colors.positive, borderRadius: radius.pill, paddingHorizontal: space[2], paddingVertical: space[1] }}>
              <Typography variant="caption" style={{ color: colors.onPositive, fontWeight: '700' }}>{`p${priority}`}</Typography>
            </View>
          )}
        </View>
        <Typography tone="muted">{localize(program.description, language)}</Typography>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={`${t('vote_details')}: ${title}`}
          onPress={onDetails}
          hitSlop={space[2]}
          style={{ flexDirection: 'row', alignItems: 'center', gap: space[1], minHeight: controlHeight - space[3] }}
        >
          <Typography tone="primary" style={{ fontWeight: '700' }}>{t('vote_details')}</Typography>
          <Icon name="chevronDown" color={colors.brand} size={16} />
        </Pressable>
      </View>
    </Pressable>
  );
}
