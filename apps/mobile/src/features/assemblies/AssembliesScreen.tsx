import React from 'react';
import { View } from 'react-native';
import { Typography } from '../../components/atoms/Typography';
import { MeetingCard } from '../../components/molecules/MeetingCard';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import type { AssembliesRepository } from './assembliesRepository';

interface Props {
  repository: AssembliesRepository;
  attendedIds: ReadonlyArray<string>;
  onRegister: (meetingId: string) => void;
}

/** Reuniones y Actas: upcoming meetings with the attendance button. */
export function AssembliesScreen({ repository, attendedIds, onRegister }: Props) {
  const { t } = useI18n();
  return (
    <>
      <View style={{ gap: space[2], paddingVertical: space[2] }}>
        <Typography variant="display" tone="primary" accessibilityRole="header">{t('assemblies_title')}</Typography>
        <Typography tone="muted">{t('assemblies_subtitle')}</Typography>
      </View>
      {repository.list().map((m) => (
        <MeetingCard key={m.id} tag={t(m.tag)} title={t(m.title)} when={t(m.when)} urgent={m.urgent} attended={attendedIds.includes(m.id)} onRegister={() => onRegister(m.id)} />
      ))}
    </>
  );
}
