import React, { useState } from 'react';
import { Pressable, ScrollView, View } from 'react-native';
import { log } from '../../api/log';
import { Icon } from '../../components/atoms/Icon';
import { ProgressBar } from '../../components/atoms/ProgressBar';
import { Typography } from '../../components/atoms/Typography';
import { Card } from '../../components/molecules/Card';
import { FactTile } from '../../components/molecules/FactTile';
import { Notice } from '../../components/molecules/Notice';
import { PhaseStepper } from '../../components/molecules/PhaseStepper';
import { PhotoPlaceholder } from '../../components/molecules/PhotoPlaceholder';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, heroHeight, radius, space } from '../../theme/tokens';
import { formatExact, phaseStates, pick } from './trackingLogic';
import type { Project } from './trackingRepository';

/** Project detail: progress bars, description, facts, map placeholder, phases, incident banner and photos. */
export function ProjectDetailScreen({ project, onReport }: { project: Project; onReport: () => void }) {
  const { t, language } = useI18n();
  const { colors } = useTheme();
  const [mapSoon, setMapSoon] = useState(false);
  const states = phaseStates(project.phase, 3);
  const steps = [
    { label: t('phase_start'), icon: 'person' as const, state: states[0] ?? 'pending' },
    { label: t('phase_works'), icon: 'wrench' as const, state: states[1] ?? 'pending' },
    { label: t('phase_delivery'), icon: 'check' as const, state: states[2] ?? 'pending' },
  ];
  const openMap = () => {
    log('INFO', { operation: 'project_map', message: 'Project map placeholder opened' });
    setMapSoon(true);
  };
  return (
    <>
      <View style={{ gap: space[3] }}>
        <View style={{ alignSelf: 'flex-start', backgroundColor: colors.tintPink, borderRadius: radius.pill, paddingHorizontal: space[3], paddingVertical: space[1] }}>
          <Typography variant="label" style={{ color: colors.alert }}>{pick(project.tag, language)}</Typography>
        </View>
        <Typography variant="display" accessibilityRole="header">{pick(project.title, language)}</Typography>
        <View style={{ alignSelf: 'flex-start', flexDirection: 'row', alignItems: 'center', gap: space[1], backgroundColor: colors.positiveSoft, borderRadius: radius.pill, paddingHorizontal: space[3], paddingVertical: space[1] }}>
          <Icon name="wrench" color={colors.positive} size={16} />
          <Typography variant="caption" style={{ color: colors.positive, fontWeight: '700' }}>
            {t(project.status === 'executing' ? 'project_status_executing' : 'project_status_process')}
          </Typography>
        </View>
      </View>
      <Card>
        <View style={{ gap: space[2] }}>
          <View style={{ flexDirection: 'row', justifyContent: 'space-between' }}>
            <Typography style={{ fontWeight: '700' }}>{t('project_progress_work')}</Typography>
            <Typography tone="primary" style={{ fontWeight: '700' }}>{`${project.progress}%`}</Typography>
          </View>
          <ProgressBar value={project.progress} label={`${t('project_progress_work')} ${project.progress}%`} />
        </View>
        <View style={{ gap: space[2] }}>
          <View style={{ flexDirection: 'row', justifyContent: 'space-between' }}>
            <Typography style={{ fontWeight: '700' }}>{t('project_accrued')}</Typography>
            <Typography style={{ color: colors.crimson, fontWeight: '700' }}>{`${project.accrued}%`}</Typography>
          </View>
          <ProgressBar tone="crimson" value={project.accrued} label={`${t('project_accrued')} ${project.accrued}%`} />
        </View>
      </Card>
      <Card>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[2] }}>
          <Icon name="info" color={colors.brand} />
          <Typography variant="heading" accessibilityRole="header">{t('project_description_title')}</Typography>
        </View>
        <Typography tone="muted">{pick(project.description, language)}</Typography>
        <View style={{ flexDirection: 'row', gap: space[3] }}>
          <FactTile label={t('project_label_amount')} value={formatExact(project.amount)} />
          <FactTile label={t('project_label_term')} value={t('project_term_months', { n: project.termMonths })} />
        </View>
        <View style={{ flexDirection: 'row', gap: space[3] }}>
          <FactTile label={t('project_label_start')} value={project.start} />
          <FactTile label={t('project_label_sector')} value={pick(project.sector, language)} />
        </View>
      </Card>
      <View>
        <PhotoPlaceholder icon="map" height={heroHeight} />
        <Pressable
          accessibilityRole="button"
          onPress={openMap}
          style={{
            position: 'absolute',
            right: space[3],
            bottom: space[3],
            minHeight: controlHeight - space[2],
            flexDirection: 'row',
            alignItems: 'center',
            gap: space[1],
            backgroundColor: colors.surface,
            borderRadius: radius.pill,
            paddingHorizontal: space[4],
          }}
        >
          <Icon name="map" color={colors.brand} size={16} />
          <Typography variant="caption" tone="primary" style={{ fontWeight: '700' }}>{t('project_map')}</Typography>
        </Pressable>
      </View>
      {mapSoon && <Notice tone="warning">{t('home_soon')}</Notice>}
      <Card title={t('project_phases')}>
        <PhaseStepper steps={steps} />
      </Card>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={`${t('project_problem_title')} ${t('project_problem_cta')}`}
        onPress={onReport}
        style={{ backgroundColor: colors.tintPink, borderColor: colors.alert, borderWidth: 1, borderRadius: radius.xl, padding: space[4], gap: space[1] }}
      >
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[2] }}>
          <Icon name="warning" color={colors.alert} />
          <Typography style={{ color: colors.alert, fontWeight: '700', flex: 1 }}>{t('project_problem_title')}</Typography>
        </View>
        <Typography variant="caption" style={{ color: colors.alert }}>{t('project_problem_cta')}</Typography>
      </Pressable>
      <Typography variant="title" accessibilityRole="header">{t('project_visual')}</Typography>
      <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={{ gap: space[3] }}>
        <PhotoPlaceholder pill={t('photo_before')} pillTone="grey" height={heroHeight} width={heroHeight * 1.4} />
        <PhotoPlaceholder pill={t('photo_progress')} pillTone="brand" height={heroHeight} width={heroHeight * 1.4} />
      </ScrollView>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[3] }}>
        <View style={{ backgroundColor: colors.brand, borderRadius: radius.pill, padding: space[3] }}>
          <Icon name="person" color={colors.onBrand} />
        </View>
        <View style={{ flex: 1 }}>
          <Typography style={{ fontWeight: '700' }}>{project.supervisor}</Typography>
          <Typography variant="caption" tone="muted">{t('project_supervisor_role')}</Typography>
        </View>
      </View>
    </>
  );
}
