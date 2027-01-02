import React from 'react';
import { View } from 'react-native';
import { Icon } from '../../../components/atoms/Icon';
import { Typography } from '../../../components/atoms/Typography';
import { useI18n } from '../../../i18n/I18nContext';
import { useTheme } from '../../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../../theme/tokens';
import { formatClock } from '../votingLogic';

/** Static audio-player look (no playback yet): play circle, progress track and total length. */
export function AudioPlayerPlaceholder({ seconds }: { seconds: number }) {
  const { colors } = useTheme();
  const { t } = useI18n();
  return (
    <View
      accessible
      accessibilityLabel={`${t('audio_play')}. ${t('audio_soon')}`}
      accessibilityState={{ disabled: true }}
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        gap: space[3],
        backgroundColor: colors.surface,
        borderColor: colors.border,
        borderWidth: 1,
        borderRadius: radius.xl,
        padding: space[3],
      }}
    >
      <View
        style={{
          width: controlHeight,
          height: controlHeight,
          borderRadius: radius.pill,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: colors.brandStrong,
        }}
      >
        <Icon name="play" color={colors.onBrand} />
      </View>
      <Typography variant="caption" tone="muted">{formatClock(0)}</Typography>
      <View style={{ flex: 1, height: space[1], borderRadius: radius.pill, backgroundColor: colors.border }} />
      <Typography variant="caption" tone="muted">{formatClock(seconds)}</Typography>
      <Icon name="volume" color={colors.textMuted} />
    </View>
  );
}
