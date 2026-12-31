import React from 'react';
import { View } from 'react-native';
import { Typography } from '../../components/atoms/Typography';
import { ActionCard } from '../../components/molecules/ActionCard';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';

interface InformedScreenProps {
  activeSurveys: number;
  onSurveys: () => void;
  onNews: () => void;
}

/** Mantente Informado hub: links to Encuestas (with the active count) and Noticias. */
export function InformedScreen({ activeSurveys, onSurveys, onNews }: InformedScreenProps) {
  const { t } = useI18n();
  return (
    <>
      <View style={{ gap: space[2], paddingVertical: space[2] }}>
        <Typography variant="display" tone="primary" accessibilityRole="header">{t('informed_title')}</Typography>
        <Typography tone="muted">{t('informed_subtitle')}</Typography>
      </View>
      <ActionCard
        title={t('informed_surveys')}
        subtitle={t('informed_surveys_desc')}
        icon="edit"
        tint="blue"
        badge={activeSurveys > 0 ? t('informed_surveys_badge', { n: activeSurveys }) : undefined}
        onPress={onSurveys}
      />
      <ActionCard title={t('informed_news')} subtitle={t('informed_news_desc')} icon="news" tint="grey" onPress={onNews} />
    </>
  );
}
