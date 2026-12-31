import { useCallback, useEffect, useState } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import { Button } from '../../ui/atoms/Button';
import { Chip } from '../../ui/atoms/Chip';
import { Spinner } from '../../ui/atoms/Spinner';
import { Card } from '../../ui/molecules/Card';
import { ConfirmDialog } from '../../ui/molecules/ConfirmDialog';
import { Notice } from '../../ui/molecules/Notice';
import { SegmentedControl } from '../../ui/molecules/SegmentedControl';
import { DataTable, type Column } from '../../ui/organisms/DataTable';
import { archiveNews, fetchNews, publishNews, type NewsArticle, type NewsStatus } from './newsApi';
import { NewsArticleForm } from './NewsArticleForm';
import styles from './NewsPage.module.css';

type View = { name: 'list' } | { name: 'edit'; newsId: string | null };
type Filter = NewsStatus | 'ALL';
type Pending = { kind: 'publish' | 'archive'; article: NewsArticle } | null;

const FILTERS: Filter[] = ['ALL', 'DRAFT', 'PUBLISHED', 'ARCHIVED'];
const day = (iso: string) => iso.slice(0, 10);

export function NewsPage({ accessToken }: { accessToken: string }) {
  const { t, code } = useI18n();
  const [view, setView] = useState<View>({ name: 'list' });
  const [filter, setFilter] = useState<Filter>('ALL');
  const [articles, setArticles] = useState<NewsArticle[] | null>(null);
  const [nextToken, setNextToken] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);
  const [pending, setPending] = useState<Pending>(null);
  const [actionFailed, setActionFailed] = useState(false);

  const status = filter === 'ALL' ? null : filter;

  const load = useCallback(() => {
    setFailed(false);
    return fetchNews(accessToken, status, null)
      .then((page) => {
        setArticles(page.items);
        setNextToken(page.nextPageToken || null);
      })
      .catch(() => setFailed(true));
  }, [accessToken, status]);

  useEffect(() => {
    setArticles(null);
    void load();
  }, [load]);

  const more = async () => {
    if (!nextToken) return;
    try {
      const page = await fetchNews(accessToken, status, nextToken);
      setArticles((current) => [...(current ?? []), ...page.items]);
      setNextToken(page.nextPageToken || null);
    } catch {
      setFailed(true);
    }
  };

  if (view.name === 'edit') {
    return <NewsArticleForm accessToken={accessToken} newsId={view.newsId} onBack={() => setView({ name: 'list' })} onChanged={() => void load()} />;
  }

  const confirm = async () => {
    if (!pending) return;
    const { kind, article } = pending;
    setPending(null);
    setActionFailed(false);
    try {
      await (kind === 'publish' ? publishNews : archiveNews)(accessToken, article.newsId, article.rowVersion);
      await load();
    } catch {
      setActionFailed(true);
      void load();
    }
  };

  const columns: Column<NewsArticle>[] = [
    { header: t('news_col_title'), render: (row) => row.content.title.es },
    { header: t('news_col_status'), render: (row) => <Chip tone={row.status === 'PUBLISHED' ? 'success' : 'neutral'}>{code('news_status', row.status)}</Chip> },
    { header: t('news_col_published'), render: (row) => (row.publishedAt ? day(row.publishedAt) : t('news_not_published')) },
    {
      header: t('news_col_actions'),
      render: (row) => (
        <span className={styles.actions}>
          <Button variant="secondary" onClick={() => setView({ name: 'edit', newsId: row.newsId })}>
            {row.status === 'ARCHIVED' ? t('news_view') : t('news_edit')}
          </Button>
          {row.status === 'DRAFT' && <Button variant="primary" onClick={() => setPending({ kind: 'publish', article: row })}>{t('news_publish')}</Button>}
          {row.status !== 'ARCHIVED' && <Button variant="ghost" onClick={() => setPending({ kind: 'archive', article: row })}>{t('news_archive')}</Button>}
        </span>
      ),
    },
  ];

  return (
    <div className={styles.stack}>
      <Card
        title={articles ? t('news_count', { count: articles.length }) : t('nav_news')}
        actions={<Button icon="plus" onClick={() => setView({ name: 'edit', newsId: null })}>{t('news_new')}</Button>}
      >
        <p>{t('news_intro')}</p>
        <SegmentedControl
          legend={t('news_filter')}
          name="news-filter"
          value={filter}
          options={FILTERS.map((value) => ({ value, label: value === 'ALL' ? t('news_filter_all') : t(`news_filter_${value}`) }))}
          onChange={setFilter}
        />
        {actionFailed && <Notice tone="danger" alert>{t('news_action_error')}</Notice>}
        {failed && <Notice tone="danger" alert>{t('news_error')}</Notice>}
        {!articles && !failed && <Spinner />}
        {articles && articles.length === 0 && <Notice>{t('news_empty')}</Notice>}
        {articles && articles.length > 0 && <DataTable columns={columns} rows={articles} rowKey={(row) => row.newsId} />}
        {nextToken && <Button variant="secondary" onClick={() => void more()}>{t('news_more')}</Button>}
      </Card>
      {pending && (
        <ConfirmDialog
          destructive={pending.kind === 'archive'}
          title={t(pending.kind === 'publish' ? 'news_publish_title' : 'news_archive_title')}
          message={t(pending.kind === 'publish' ? 'news_publish_message' : 'news_archive_message')}
          confirmLabel={t(pending.kind === 'publish' ? 'news_publish_confirm' : 'news_archive_confirm')}
          cancelLabel={t('news_cancel')}
          onConfirm={() => void confirm()}
          onCancel={() => setPending(null)}
        />
      )}
    </div>
  );
}
