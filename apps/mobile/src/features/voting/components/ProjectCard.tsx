import React from 'react';
import { View } from 'react-native';
import { Chip } from '../../../components/atoms/Chip';
import { Typography } from '../../../components/atoms/Typography';
import { useI18n } from '../../../i18n/I18nContext';
import { useTheme } from '../../../preferences/PreferencesContext';
import { radius, space } from '../../../theme/tokens';
import { durationKey, formatCost } from '../votingLogic';
import { localize, type Project } from '../votingRepository';

/** One planned project with its duration (grey chip) and cost (red-tint chip). */
export function ProjectCard({ project }: { project: Project }) {
  const { colors } = useTheme();
  const { t, language } = useI18n();
  return (
    <View
      style={{
        backgroundColor: colors.surface,
        borderColor: colors.border,
        borderWidth: 1,
        borderLeftColor: colors.brand,
        borderLeftWidth: space[1],
        borderRadius: radius.lg,
        padding: space[4],
        gap: space[3],
      }}
    >
      <Typography variant="heading" style={{ fontWeight: '700' }}>{localize(project.name, language)}</Typography>
      <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: space[2] }}>
        <Chip icon="clock">{t(durationKey(project.duration), { n: project.duration.value })}</Chip>
        <Chip tone="danger" icon="cash">{formatCost(project.costUsd)}</Chip>
      </View>
    </View>
  );
}
