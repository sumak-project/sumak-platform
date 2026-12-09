import React from 'react';
import { Typography } from '../../components/atoms/Typography';
import { Card } from '../../components/molecules/Card';
import { useI18n } from '../../i18n/I18nContext';

/** Sections whose screens do not exist yet. */
export function SectionPlaceholder() {
  const { t } = useI18n();
  return (
    <Card>
      <Typography variant="heading">{t('under_construction')}</Typography>
      <Typography tone="muted">{t('under_construction_hint')}</Typography>
    </Card>
  );
}
