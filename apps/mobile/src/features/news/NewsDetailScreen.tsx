import React from 'react';
import { View } from 'react-native';
import { Icon } from '../../components/atoms/Icon';
import { Typography } from '../../components/atoms/Typography';
import { NewsPicture } from '../../components/molecules/NewsCard';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { heroHeight, radius, space } from '../../theme/tokens';
import { formatPublished, localize, type NewsArticle, type NewsBlock } from './newsRepository';

/** One body block: paragraph, pull quote (grey box, brand bar), section heading or bullet. */
function Block({ block, text }: { block: NewsBlock; text: string }) {
  const { colors } = useTheme();
  switch (block.kind) {
    case 'quote':
      return (
        <View
          style={{
            backgroundColor: colors.surfaceSunken,
            borderLeftColor: colors.brand,
            borderLeftWidth: space[1],
            borderRadius: radius.md,
            padding: space[4],
            gap: space[2],
          }}
        >
          <Icon name="chat" color={colors.brand} />
          <Typography style={{ fontStyle: 'italic' }}>{text}</Typography>
        </View>
      );
    case 'heading':
      return <Typography variant="title" tone="primary" accessibilityRole="header">{text}</Typography>;
    case 'bullet':
      return (
        <View style={{ flexDirection: 'row', gap: space[2] }}>
          <Typography tone="primary">{'\u2022'}</Typography>
          <Typography style={{ flex: 1 }}>{text}</Typography>
        </View>
      );
    default:
      return <Typography>{text}</Typography>;
  }
}

/** Article detail: picture, time, title, lead with a brand bar, body blocks and the author row. */
export function NewsDetailScreen({ article }: { article: NewsArticle }) {
  const { t, language } = useI18n();
  const { colors } = useTheme();
  return (
    <>
      <NewsPicture tag={localize(article.tag, language)} tagIcon={article.tagIcon} height={heroHeight} />
      <View style={{ gap: space[4] }}>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[1] }}>
          <Icon name="calendar" color={colors.textMuted} size={16} />
          <Typography variant="caption" tone="muted">{formatPublished(article.publishedAt)}</Typography>
        </View>
        <Typography variant="display" accessibilityRole="header">{localize(article.title, language)}</Typography>
        <View style={{ borderLeftColor: colors.brand, borderLeftWidth: space[1], paddingLeft: space[3] }}>
          <Typography variant="subtitle" tone="muted">{localize(article.excerpt, language)}</Typography>
        </View>
        {article.blocks.map((block, index) => (
          <Block key={`${index}-${block.kind}`} block={block} text={localize(block.text, language)} />
        ))}
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[3], paddingTop: space[3] }}>
          <View style={{ backgroundColor: colors.tintPink, borderRadius: radius.pill, padding: space[3] }}>
            <Icon name="person" color={colors.alert} />
          </View>
          <View style={{ flex: 1 }}>
            <Typography style={{ fontWeight: '700' }}>{localize(article.author, language)}</Typography>
            <Typography variant="caption" tone="muted">{t('news_author_org')}</Typography>
          </View>
        </View>
      </View>
    </>
  );
}
