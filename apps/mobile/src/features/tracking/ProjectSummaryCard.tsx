import React from 'react';
import { Pressable, View } from 'react-native';
import { Typography } from '../../components/atoms/Typography';
import { ProgressBar } from '../../components/atoms/ProgressBar';
import { PhotoPlaceholder } from '../../components/molecules/PhotoPlaceholder';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { radius, space } from '../../theme/tokens';
import { formatExact, pick } from './trackingLogic';
import type { Project } from './trackingRepository';

const Fact = ({ label, value }: { label: string; value: string }) => (
  <View style={{ flex: 1, gap: space[1] }}>
    <Typography variant="label" tone="muted">{label}</Typography>
    <Typography style={{ fontWeight: '700' }}>{value}</Typography>
  </View>
);

/** Project card of the tracking lists: photo with status pill, title, amounts, dates and progress. */
export function ProjectSummaryCard({ project, onPress }: { project: Project; onPress: () => void }) {
  const { t, language } = useI18n();
  const { colors } = useTheme();
  const title = pick(project.title, language);
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${title}. ${t('project_progress_work')} ${project.progress}%`}
      onPress={onPress}
      style={({ pressed }) => ({
        backgroundColor: colors.surface,
        borderColor: colors.border,
        borderWidth: 1,
        borderRadius: radius.xl,
        padding: space[3],
        gap: space[3],
        opacity: pressed ? 0.9 : 1,
      })}
    >
      <PhotoPlaceholder pill={t(project.status === 'executing' ? 'project_status_executing' : 'project_status_process')} />
      <Typography variant="heading" style={{ fontWeight: '700' }}>{title}</Typography>
      <View style={{ flexDirection: 'row', gap: space[3] }}>
        <Fact label={t('project_label_amount')} value={formatExact(project.amount)} />
        <Fact label={t('project_label_term')} value={t('project_term_months', { n: project.termMonths })} />
      </View>
      <View style={{ flexDirection: 'row', gap: space[3] }}>
        <Fact label={t('project_label_start')} value={project.start} />
        <Fact label={t('project_label_end')} value={project.end} />
      </View>
      <ProgressBar value={project.progress} label={`${t('project_progress_work')} ${project.progress}%`} />
    </Pressable>
  );
}
