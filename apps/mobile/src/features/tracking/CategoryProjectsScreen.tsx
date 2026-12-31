import React from 'react';
import { View } from 'react-native';
import { Typography } from '../../components/atoms/Typography';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { ProjectSummaryCard } from './ProjectSummaryCard';
import { categoriesOf, pick, projectsOfCategory } from './trackingLogic';
import type { Project } from './trackingRepository';

interface Props {
  projects: ReadonlyArray<Project>;
  categoryId: string;
  year: number;
  onProject: (projectId: string) => void;
}

/** Projects of one category. */
export function CategoryProjectsScreen({ projects, categoryId, year, onProject }: Props) {
  const { t, language } = useI18n();
  const category = categoriesOf(projects, year).find((c) => c.id === categoryId);
  return (
    <>
      <View style={{ paddingVertical: space[2] }}>
        <Typography variant="display" tone="primary" accessibilityRole="header">{category ? pick(category.name, language) : t('tracking_title')}</Typography>
      </View>
      {projectsOfCategory(projects, categoryId, year).map((project) => (
        <ProjectSummaryCard key={project.id} project={project} onPress={() => onProject(project.id)} />
      ))}
    </>
  );
}
