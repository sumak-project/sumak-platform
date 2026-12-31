import React from 'react';
import { NewsCard } from '../../components/molecules/NewsCard';
import { Typography } from '../../components/atoms/Typography';
import { useI18n } from '../../i18n/I18nContext';
import type { NewsRepository } from './newsRepository';

interface NewsScreenProps {
  repository: NewsRepository;
  onOpen: (articleId: string) => void;
}

/** Community news list: one large card per article, the first one featured. */
export function NewsScreen({ repository, onOpen }: NewsScreenProps) {
  const { t } = useI18n();
  return (
    <>
      <Typography variant="display" tone="primary" align="center" accessibilityRole="header">{t('news_title')}</Typography>
      {repository.list().map((item, index) => (
        <NewsCard
          key={item.id}
          featured={index === 0}
          tag={t(item.tag)}
          tagIcon={item.tagIcon}
          time={t(item.time)}
          title={t(item.title)}
          excerpt={t(item.excerpt)}
          readMore={t('news_read_more')}
          onPress={() => onOpen(item.id)}
        />
      ))}
    </>
  );
}
