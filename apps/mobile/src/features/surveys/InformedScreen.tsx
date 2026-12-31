import React from 'react';
import { View } from 'react-native';
import { Typography } from '../../components/atoms/Typography';
import { ActionCard } from '../../components/molecules/ActionCard';
import { MeetingCard } from '../../components/molecules/MeetingCard';
import type { Meeting } from '../assemblies/assembliesRepository';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';

interface InformedScreenProps {
  activeSurveys: number;
  urgentMeetings: number;
  /** The urgent meeting shown as a card under the rows. */
  featured?: Meeting;
  attended: boolean;
  onSurveys: () => void;
  onNews: () => void;
  onMeetings: () => void;
  onRegister: (meetingId: string) => void;
}

/** Mantente Informado hub: Encuestas (active count), Noticias, Reuniones y Actas (urgent count) and the urgent assembly. */
export function InformedScreen({ activeSurveys, urgentMeetings, featured, attended, onSurveys, onNews, onMeetings, onRegister }: InformedScreenProps) {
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
      <ActionCard
        title={t('informed_meetings')}
        subtitle={t('informed_meetings_desc')}
        icon="people"
        tint="lilac"
        badge={urgentMeetings > 0 ? t('informed_meetings_badge', { n: urgentMeetings }) : undefined}
        onPress={onMeetings}
      />
      {featured && (
        <MeetingCard
          tag={t('informed_urgent_today')}
          title={t(featured.title)}
          when={t(featured.when)}
          urgent
          attended={attended}
          onRegister={() => onRegister(featured.id)}
        />
      )}
    </>
  );
}
