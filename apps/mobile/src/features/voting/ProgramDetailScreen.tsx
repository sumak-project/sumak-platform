import React from 'react';
import { View } from 'react-native';
import { Icon } from '../../components/atoms/Icon';
import { Typography } from '../../components/atoms/Typography';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { AudioPlayerPlaceholder } from './components/AudioPlayerPlaceholder';
import { ProjectCard } from './components/ProjectCard';
import { tintColor } from './components/tint';
import { localize, type Program } from './votingRepository';

/** Program description, audio placeholder and the planned projects with duration and cost. */
export function ProgramDetailScreen({ program }: { program: Program }) {
  const { t, language } = useI18n();
  const { colors } = useTheme();
  return (
    <>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[3] }}>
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
        <View style={{ flex: 1, gap: space[1] }}>
          <Typography variant="title" tone="primary" accessibilityRole="header" style={{ fontWeight: '700' }}>
            {localize(program.title, language)}
          </Typography>
          <Typography variant="label" tone="muted">{t('vote_org')}</Typography>
        </View>
      </View>
      <AudioPlayerPlaceholder seconds={program.audioSeconds} />
      <Typography variant="heading" tone="primary">{t('vote_includes')}</Typography>
      <Typography tone="muted">{localize(program.description, language)}</Typography>
      <Typography variant="heading" tone="primary">{t('vote_projects_title')}</Typography>
      {program.projects.map((project) => (
        <ProjectCard key={project.id} project={project} />
      ))}
      <View
        style={{
          flexDirection: 'row',
          gap: space[2],
          padding: space[3],
          borderColor: colors.brand,
          borderWidth: 1,
          borderRadius: radius.lg,
          backgroundColor: colors.tintBlue,
        }}
      >
        <Icon name="info" color={colors.brand} />
        <Typography variant="caption" tone="muted" style={{ flex: 1 }}>{t('vote_projects_note')}</Typography>
      </View>
    </>
  );
}
