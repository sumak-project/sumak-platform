import React from 'react';
import { View } from 'react-native';
import { Typography } from '../../components/atoms/Typography';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { radius, space } from '../../theme/tokens';
import { ProjectSummaryCard } from './ProjectSummaryCard';
import { averageProgress, carryoverGroups, formatBudget, pick } from './trackingLogic';
import type { Project } from './trackingRepository';

/** Presupuesto de Arrastre: remaining investment, overall progress and the carried-over projects. */
export function CarryoverScreen({ projects: all, onProject }: { projects: ReadonlyArray<Project>; onProject: (projectId: string) => void }) {
  const { t, language } = useI18n();
  const { colors } = useTheme();
  const groups = carryoverGroups(all);
  const projects = groups.flatMap((g) => g.projects);
  const remaining = projects.reduce((sum, p) => sum + p.remaining, 0);
  const overall = averageProgress(projects.map((p) => p.progress));
  return (
    <>
      <View style={{ gap: space[2], paddingVertical: space[2] }}>
        <Typography variant="display" tone="primary" accessibilityRole="header">{t('carryover_title')}</Typography>
        <Typography tone="muted">{t('carryover_subtitle')}</Typography>
      </View>
      <View style={{ flexDirection: 'row', borderRadius: radius.xl, overflow: 'hidden', borderColor: colors.border, borderWidth: 1 }}>
        <View accessible accessibilityLabel={`${t('carryover_remaining')}: ${formatBudget(remaining)}`} style={{ flex: 1, backgroundColor: colors.surface, padding: space[4], gap: space[1] }}>
          <Typography variant="label" tone="muted">{t('carryover_remaining')}</Typography>
          <Typography variant="title" style={{ fontWeight: '700' }}>{formatBudget(remaining)}</Typography>
        </View>
        <View accessible accessibilityLabel={`${t('carryover_overall')}: ${overall}%`} style={{ flex: 1, backgroundColor: colors.indigo, padding: space[4], gap: space[1] }}>
          <Typography variant="label" style={{ color: colors.onBrand }}>{t('carryover_overall')}</Typography>
          <Typography variant="title" style={{ color: colors.onBrand, fontWeight: '700' }}>{`${overall}%`}</Typography>
        </View>
      </View>
      {groups.length === 0 && <Typography tone="muted">{t('carryover_empty')}</Typography>}
      {groups.map((group) => (
        <View key={group.id} style={{ gap: space[3] }}>
          <Typography variant="title" style={{ color: colors.indigo, fontWeight: '700' }} accessibilityRole="header">{t('carryover_group_title', { name: pick(group.name, language), year: group.year })}</Typography>
          {group.projects.map((project) => (
            <ProjectSummaryCard key={project.id} project={project} onPress={() => onProject(project.id)} />
          ))}
        </View>
      ))}
    </>
  );
}
