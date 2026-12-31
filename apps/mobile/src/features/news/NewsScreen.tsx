import React from 'react';
import { ActivityIndicator, View } from 'react-native';
import { Button } from '../../components/atoms/Button';
import { NewsCard } from '../../components/molecules/NewsCard';
import { Notice } from '../../components/molecules/Notice';
import { Typography } from '../../components/atoms/Typography';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { space } from '../../theme/tokens';
import { formatPublished, localize } from './newsRepository';
import type { NewsState } from './useNews';

interface NewsScreenProps {
  state: NewsState;
  onRetry: () => void;
  onOpen: (articleId: string) => void;
}

/** Community news list: loading, error with retry, empty, or one large card per article with the first featured. */
export function NewsScreen({ state, onRetry, onOpen }: NewsScreenProps) {
  const { t, language } = useI18n();
  const { colors } = useTheme();
  return (
    <>
      <Typography variant="display" tone="primary" align="center" accessibilityRole="header">{t('news_title')}</Typography>
      {state.status === 'loading' && (
        <View accessibilityLabel={t('news_loading')} style={{ paddingVertical: space[5] }}>
          <ActivityIndicator color={colors.brand} />
        </View>
      )}
      {state.status === 'error' && (
        <View style={{ gap: space[2] }}>
          <Notice tone="danger">{t('news_load_error')}</Notice>
          <Button title={t('news_retry')} variant="secondary" onPress={onRetry} />
        </View>
      )}
      {state.status === 'ready' && state.articles.length === 0 && <Notice>{t('news_empty')}</Notice>}
      {state.status === 'ready' &&
        state.articles.map((item, index) => (
          <NewsCard
            key={item.id}
            featured={index === 0}
            tag={localize(item.tag, language)}
            tagIcon={item.tagIcon}
            time={formatPublished(item.publishedAt)}
            title={localize(item.title, language)}
            excerpt={localize(item.excerpt, language)}
            readMore={t('news_read_more')}
            onPress={() => onOpen(item.id)}
          />
        ))}
    </>
  );
}
