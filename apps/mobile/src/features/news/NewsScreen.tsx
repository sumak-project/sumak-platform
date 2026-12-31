import React from 'react';
import { View } from 'react-native';
import { Chip } from '../../components/atoms/Chip';
import { Typography } from '../../components/atoms/Typography';
import { Card } from '../../components/molecules/Card';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { MOCK_NEWS } from './newsMock';

/** Community news. Placeholder with mock cards until the news service exists. */
export function NewsScreen() {
  const { t } = useI18n();
  return (
    <>
      <Typography variant="display" tone="primary" accessibilityRole="header">{t('news_title')}</Typography>
      {MOCK_NEWS.map((item) => (
        <Card key={item.id}>
          <View style={{ gap: space[2] }}>
            <Chip tone="danger">{t(item.tag)}</Chip>
            <Typography variant="heading" tone="primary">{t(item.title)}</Typography>
            <Typography tone="muted">{t(item.excerpt)}</Typography>
            <Typography variant="caption" tone="muted">{t(item.time)}</Typography>
          </View>
        </Card>
      ))}
    </>
  );
}
