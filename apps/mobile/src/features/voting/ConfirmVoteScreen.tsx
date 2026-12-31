import React from 'react';
import { View } from 'react-native';
import { Icon } from '../../components/atoms/Icon';
import { Typography } from '../../components/atoms/Typography';
import { Notice } from '../../components/molecules/Notice';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import type { VotingRepository } from './votingRepository';

interface ConfirmVoteScreenProps {
  repository: VotingRepository;
  picks: readonly string[];
  name: string;
  failed: boolean;
}

/** Numbered recap of the picks in the order chosen; the confirm bar lives in the layout footer. */
export function ConfirmVoteScreen({ repository, picks, name, failed }: ConfirmVoteScreenProps) {
  const { t } = useI18n();
  const { colors } = useTheme();
  const badgeColors = [colors.brand, colors.alert, colors.teal];
  return (
    <>
      <Typography variant="display" tone="primary" align="center" accessibilityRole="header">{t('vote_confirm_title')}</Typography>
      <Typography tone="muted" align="center">{t('vote_confirm_intro', { name })}</Typography>
      {failed && <Notice tone="danger">{t('vote_confirm_error')}</Notice>}
      {picks.map((id, index) => {
        const program = repository.getProgram(id);
        if (!program) return null;
        return (
          <View
            key={id}
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: space[3],
              padding: space[3],
              backgroundColor: colors.surface,
              borderColor: colors.border,
              borderWidth: 1,
              borderRadius: radius.xl,
            }}
          >
            <View
              style={{
                width: controlHeight - space[2],
                height: controlHeight - space[2],
                borderRadius: radius.pill,
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: badgeColors[index % badgeColors.length],
              }}
            >
              <Typography style={{ color: colors.onBrand, fontWeight: '700' }}>{String(index + 1)}</Typography>
            </View>
            <View style={{ flex: 1, gap: space[1] }}>
              <Typography style={{ fontWeight: '700' }}>{t(program.title)}</Typography>
              <Typography variant="caption" tone="muted" numberOfLines={1}>{t(program.description)}</Typography>
            </View>
            <Icon name={program.icon} color={colors.textMuted} />
          </View>
        );
      })}
    </>
  );
}
