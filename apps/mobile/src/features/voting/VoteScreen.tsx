import React from 'react';
import { View } from 'react-native';
import { Typography } from '../../components/atoms/Typography';
import { Notice } from '../../components/molecules/Notice';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { space } from '../../theme/tokens';
import { ProgramCard } from './components/ProgramCard';
import { MAX_PICKS, priorityOf } from './votingLogic';
import type { VotingRepository } from './votingRepository';

interface VoteScreenProps {
  repository: VotingRepository;
  picks: readonly string[];
  onToggle: (id: string) => void;
  onDetails: (id: string) => void;
}

/** Pick up to three priorities, in order; the submit bar lives in the layout footer. */
export function VoteScreen({ repository, picks, onToggle, onDetails }: VoteScreenProps) {
  const { t } = useI18n();
  const { colors } = useTheme();
  return (
    <>
      <Typography variant="display" tone="primary" accessibilityRole="header">{t('vote_title')}</Typography>
      <Typography tone="muted">{t('vote_intro')}</Typography>
      <Notice tone="warning">{t('vote_mock_notice')}</Notice>
      <View
        style={{
          flexDirection: 'row',
          justifyContent: 'space-between',
          alignItems: 'center',
          paddingBottom: space[2],
          borderBottomColor: colors.border,
          borderBottomWidth: 1,
        }}
      >
        <Typography variant="label" tone="muted">{t('vote_counter_label')}</Typography>
        <Typography variant="label" tone="primary" accessibilityLiveRegion="polite">
          {t('vote_counter', { n: picks.length, max: MAX_PICKS })}
        </Typography>
      </View>
      {repository.listPrograms().map((program) => (
        <ProgramCard
          key={program.id}
          program={program}
          priority={priorityOf(picks, program.id)}
          onToggle={() => onToggle(program.id)}
          onDetails={() => onDetails(program.id)}
        />
      ))}
    </>
  );
}
