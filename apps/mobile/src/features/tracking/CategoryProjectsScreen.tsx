import React from 'react';
import { View } from 'react-native';
import { Typography } from '../../components/atoms/Typography';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { ProjectSummaryCard } from './ProjectSummaryCard';
import type { TrackingRepository } from './trackingRepository';

interface Props {
  repository: TrackingRepository;
  categoryId: string;
  year: number;
  onProject: (projectId: string) => void;
}

/** Projects of one category. */
export function CategoryProjectsScreen({ repository, categoryId, year, onProject }: Props) {
  const { t } = useI18n();
  const category = repository.categories(year).find((c) => c.id === categoryId);
  return (
    <>
      <View style={{ paddingVertical: space[2] }}>
        <Typography variant="display" tone="primary" accessibilityRole="header">{category ? t(category.name) : t('tracking_title')}</Typography>
      </View>
      {repository.projectsOf(categoryId).map((project) => (
        <ProjectSummaryCard key={project.id} project={project} onPress={() => onProject(project.id)} />
      ))}
    </>
  );
}
