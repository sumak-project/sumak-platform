import React, { useState } from 'react';
import { Pressable, View } from 'react-native';
import { Chip } from '../../components/atoms/Chip';
import { Icon } from '../../components/atoms/Icon';
import { Typography } from '../../components/atoms/Typography';
import { Notice } from '../../components/molecules/Notice';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import type { VotingRepository } from './votingRepository';

interface VotesListScreenProps {
  repository: VotingRepository;
  voted: boolean;
  onVote: () => void;
}

/** Votaciones Ciudadanas: the active vote (red top border) and the history of finished processes. */
export function VotesListScreen({ repository, voted, onVote }: VotesListScreenProps) {
  const { t } = useI18n();
  const { colors } = useTheme();
  const [resultsSoon, setResultsSoon] = useState(false);
  const active = repository.getActiveVote();
  return (
    <>
      <Typography variant="display" tone="primary" accessibilityRole="header">{t('votes_title')}</Typography>
      <Typography tone="muted">{t('votes_intro')}</Typography>
      <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' }}>
        <Typography variant="heading" style={{ color: colors.alert, fontWeight: '700' }}>{t('votes_active_heading')}</Typography>
        <Typography variant="label" style={{ color: colors.alert }}>{t('votes_in_progress')}</Typography>
      </View>
      <View
        style={{
          backgroundColor: colors.surface,
          borderColor: colors.border,
          borderWidth: 1,
          borderTopColor: colors.alert,
          borderTopWidth: space[1],
          borderRadius: radius.xl,
          padding: space[4],
          gap: space[3],
        }}
      >
        <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' }}>
          <Chip tone="success">{t('votes_open')}</Chip>
          <View style={{ alignItems: 'flex-end' }}>
            <Typography variant="caption" tone="muted">{t('votes_days_left')}</Typography>
            <Typography style={{ color: colors.alert, fontWeight: '700' }}>{t('votes_days', { n: active.daysLeft })}</Typography>
          </View>
        </View>
        <Typography variant="heading" tone="primary" style={{ fontWeight: '700' }}>{t(active.title)}</Typography>
        <Typography tone="muted">{t(active.description)}</Typography>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={voted ? t('vote_already') : t('home_vote_cta')}
          accessibilityState={{ disabled: voted }}
          disabled={voted}
          onPress={onVote}
          style={({ pressed }) => ({
            minHeight: controlHeight,
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: voted ? colors.disabled : colors.brandStrong,
            borderRadius: radius.lg,
            opacity: pressed ? 0.85 : 1,
          })}
        >
          <Typography style={{ color: colors.onBrand, fontWeight: '700' }}>{voted ? t('vote_already') : t('home_vote_cta')}</Typography>
        </Pressable>
      </View>
      <Typography variant="title" accessibilityRole="header">{t('votes_history')}</Typography>
      {repository.listHistory().map((entry) => (
        <View
          key={entry.id}
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: space[3],
            padding: space[4],
            backgroundColor: colors.surface,
            borderColor: colors.border,
            borderWidth: 1,
            borderRadius: radius.xl,
          }}
        >
          <View style={{ flex: 1, gap: space[2] }}>
            <Chip>{t('votes_finished')}</Chip>
            <Typography variant="heading" tone="primary" style={{ fontWeight: '700' }}>{t(entry.title)}</Typography>
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={`${t('votes_view_results')}: ${t(entry.title)}`}
              onPress={() => setResultsSoon(true)}
              hitSlop={space[2]}
            >
              <Typography tone="primary" style={{ fontWeight: '700' }}>{t('votes_view_results')}</Typography>
            </Pressable>
          </View>
          <View
            style={{
              width: controlHeight,
              height: controlHeight,
              borderRadius: radius.lg,
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: colors.tintGrey,
            }}
          >
            <Icon name="chart" color={colors.textMuted} />
          </View>
        </View>
      ))}
      {resultsSoon && <Notice tone="warning">{t('home_soon')}</Notice>}
    </>
  );
}
