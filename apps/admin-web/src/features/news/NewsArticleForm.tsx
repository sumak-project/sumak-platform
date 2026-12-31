import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import { Button } from '../../ui/atoms/Button';
import { Spinner } from '../../ui/atoms/Spinner';
import { BilingualField } from '../../ui/molecules/BilingualField';
import { Card } from '../../ui/molecules/Card';
import { ConfirmDialog } from '../../ui/molecules/ConfirmDialog';
import { Notice } from '../../ui/molecules/Notice';
import { SelectField } from '../../ui/molecules/SelectField';
import { FormErrorSummary, type FormError } from '../../ui/organisms/FormErrorSummary';
import { Repeater } from '../../ui/organisms/Repeater';
import { SaveBar, type SaveStatus } from '../../ui/organisms/SaveBar';
import { archiveNews, fetchArticle, publishNews, type NewsArticle, type NewsStatus } from './newsApi';
import {
  BLOCK_KINDS, emptyBlock, emptyForm, errorFor, fieldId, fromArticle, MAX_AUTHOR, MAX_BLOCK_TEXT, MAX_EXCERPT, MAX_TAG, MAX_TITLE, NEWS_ICONS,
  validate, type BlockForm, type NewsForm,
} from './newsForm';
import { saveArticle } from './newsSave';
import { NewsPreview } from './NewsPreview';
import styles from './NewsPage.module.css';

/** Wrapper that the error summary can focus; the control keeps its own label association. */
function Anchor({ path, children }: { path: string; children: ReactNode }) {
  return <div id={fieldId(path)} tabIndex={-1} className={styles.anchor}>{children}</div>;
}

interface Props {
  accessToken: string;
  newsId: string | null;
  onBack: () => void;
  onChanged: () => void;
}

export function NewsArticleForm({ accessToken, newsId, onBack, onChanged }: Props) {
  const { t } = useI18n();
  const [baseline, setBaseline] = useState<NewsForm | null>(newsId ? null : emptyForm());
  const [form, setForm] = useState<NewsForm>(emptyForm());
  const [status, setStatus] = useState<NewsStatus>('DRAFT');
  const [loadFailed, setLoadFailed] = useState(false);
  const [saveStatus, setSaveStatus] = useState<SaveStatus>('idle');
  const [errors, setErrors] = useState<FormError[]>([]);
  const [conflict, setConflict] = useState<NewsArticle | null>(null);
  const [pendingArchive, setPendingArchive] = useState(false);

  const apply = useCallback((article: NewsArticle) => {
    const loaded = fromArticle(article);
    setBaseline(loaded);
    setForm(loaded);
    setStatus(article.status);
  }, []);

  useEffect(() => {
    if (!newsId) return;
    let active = true;
    fetchArticle(accessToken, newsId)
      .then((article) => active && apply(article))
      .catch(() => active && setLoadFailed(true));
    return () => {
      active = false;
    };
  }, [accessToken, newsId, apply]);

  if (loadFailed) {
    return (
      <Card>
        <Notice tone="danger" alert>{t('news_load_error')}</Notice>
        <Button variant="secondary" onClick={onBack}>{t('news_back')}</Button>
      </Card>
    );
  }
  if (!baseline) return <Spinner />;

  const readOnly = status === 'ARCHIVED';
  const dirty = JSON.stringify(form) !== JSON.stringify(baseline);
  const patch = (changes: Partial<NewsForm>) => setForm({ ...form, ...changes });
  const patchBlock = (index: number, changes: Partial<BlockForm>) =>
    patch({ blocks: form.blocks.map((block, i) => (i === index ? { ...block, ...changes } : block)) });

  const check = (forPublish: boolean): boolean => {
    const found = validate(form, t, forPublish);
    setErrors(found);
    if (found.length > 0) {
      setSaveStatus('error');
      return false;
    }
    return true;
  };

  /** A failed write with a newer server version means someone else edited meanwhile; anything else is a plain failure. */
  const fail = async () => {
    if (form.newsId) {
      try {
        const latest = await fetchArticle(accessToken, form.newsId);
        if (latest.rowVersion !== form.rowVersion) {
          setSaveStatus('idle');
          setConflict(latest);
          return;
        }
      } catch {
        // The read failed too: report the original failure below.
      }
    }
    setSaveStatus('error');
  };

  const persist = async (publish: boolean) => {
    if (!check(publish || status === 'PUBLISHED')) return;
    setSaveStatus('saving');
    try {
      let saved = { newsId: form.newsId ?? '', rowVersion: form.rowVersion };
      if (dirty || form.newsId === null) saved = await saveArticle(accessToken, form);
      if (publish) {
        await publishNews(accessToken, saved.newsId, saved.rowVersion);
        setSaveStatus('saved');
        onChanged();
        onBack();
        return;
      }
      apply(await fetchArticle(accessToken, saved.newsId));
      setSaveStatus('saved');
      onChanged();
    } catch {
      await fail();
    }
  };

  const archive = async () => {
    setPendingArchive(false);
    try {
      await archiveNews(accessToken, form.newsId ?? '', form.rowVersion);
      onChanged();
      onBack();
    } catch {
      await fail();
    }
  };

  const keepMine = () => {
    if (!conflict) return;
    setBaseline({ ...baseline, rowVersion: conflict.rowVersion });
    setForm({ ...form, rowVersion: conflict.rowVersion });
    setStatus(conflict.status);
    setConflict(null);
  };
  const loadLatest = () => {
    if (!conflict) return;
    apply(conflict);
    setErrors([]);
    setSaveStatus('idle');
    setConflict(null);
  };

  const labels = {
    unsaved: t('news_bar_unsaved'), saving: t('news_bar_saving'), saved: t('news_bar_saved'), error: t('news_bar_error'),
    saveDraft: t('news_bar_save'), publish: t('news_bar_publish'), discard: t('news_bar_discard'),
    confirmPublish: t('news_bar_confirm_publish'), confirmDiscard: t('news_bar_confirm_discard'),
    publishTitle: t('news_bar_publish_title'), publishMessage: t('news_bar_publish_message'),
    discardTitle: t('news_bar_discard_title'), discardMessage: t('news_bar_discard_message'),
    keepEditing: t('news_bar_keep_editing'),
  };
  const bilingual = { es: t('voting_lang_es'), ki: t('voting_lang_ki'), optional: t('voting_optional') };
  const repeaterLabels = { moveUp: t('voting_move_up'), moveDown: t('voting_move_down'), remove: t('voting_remove') };
  const published = status === 'PUBLISHED';
  const discard = () => {
    setForm(baseline);
    setErrors([]);
    setSaveStatus('idle');
  };

  return (
    <div className={styles.stack}>
      <div className={styles.toolbar}>
        <Button variant="ghost" onClick={onBack}>{t('news_back')}</Button>
        {form.newsId && !readOnly && <Button variant="secondary" onClick={() => setPendingArchive(true)}>{t('news_archive')}</Button>}
      </div>
      {readOnly && <Notice tone="warning">{t('news_readonly')}</Notice>}
      {published && <Notice tone="warning">{t('news_published_notice')}</Notice>}
      {readOnly && saveStatus === 'error' && <Notice tone="danger" alert>{t('news_save_error')}</Notice>}
      <FormErrorSummary errors={errors} title={t('news_error_summary')} />
      <fieldset className={styles.plain} disabled={readOnly}>
        <div className={styles.stack}>
          <Card title={t('news_section_content')}>
            <div className={styles.section}>
              <Anchor path="tag">
                <BilingualField label={t('news_f_tag')} help={t('news_f_tag_help')} value={form.tag} maxLength={MAX_TAG}
                  labels={bilingual} errors={{ es: errorFor(errors, 'tag') }} onChange={(tag) => patch({ tag })} />
              </Anchor>
              <SelectField label={t('news_f_icon')} help={t('news_f_icon_help')} value={form.icon}
                options={NEWS_ICONS.map((icon) => ({ value: icon, label: t(`news_icon_${icon}`) }))}
                onChange={(e) => patch({ icon: e.target.value })} />
              <Anchor path="title">
                <BilingualField label={t('news_f_title')} help={t('news_f_title_help')} value={form.title} maxLength={MAX_TITLE}
                  labels={bilingual} errors={{ es: errorFor(errors, 'title') }} onChange={(title) => patch({ title })} />
              </Anchor>
              <Anchor path="excerpt">
                <BilingualField multiline label={t('news_f_excerpt')} help={t('news_f_excerpt_help')} value={form.excerpt} maxLength={MAX_EXCERPT}
                  labels={bilingual} errors={{ es: errorFor(errors, 'excerpt') }} onChange={(excerpt) => patch({ excerpt })} />
              </Anchor>
              <Anchor path="author">
                <BilingualField label={t('news_f_author')} help={t('news_f_author_help')} value={form.author} maxLength={MAX_AUTHOR}
                  labels={bilingual} errors={{ es: errorFor(errors, 'author') }} onChange={(author) => patch({ author })} />
              </Anchor>
            </div>
          </Card>
          <Card title={t('news_section_blocks')}>
            <Anchor path="blocks">
              <p>{t('news_blocks_help')}</p>
              {errorFor(errors, 'blocks') && <Notice tone="danger" alert>{errorFor(errors, 'blocks')}</Notice>}
              <Repeater
                legend={t('news_blocks_legend')}
                rows={form.blocks}
                onChange={(blocks) => patch({ blocks })}
                newRow={emptyBlock}
                addLabel={t('news_add_block')}
                labels={repeaterLabels}
                renderRow={(block, i) => (
                  <div className={styles.nested}>
                    <SelectField label={t('news_f_kind')} value={block.kind}
                      options={BLOCK_KINDS.map((kind) => ({ value: kind, label: t(`news_kind_${kind}`) }))}
                      onChange={(e) => patchBlock(i, { kind: e.target.value as BlockForm['kind'] })} />
                    <Anchor path={`block-${i}`}>
                      <BilingualField multiline label={t('news_f_text')} value={block.text} maxLength={MAX_BLOCK_TEXT}
                        labels={bilingual} errors={{ es: errorFor(errors, `block-${i}`) }} onChange={(text) => patchBlock(i, { text })} />
                    </Anchor>
                  </div>
                )}
              />
            </Anchor>
          </Card>
        </div>
      </fieldset>
      <NewsPreview form={form} />
      {status === 'DRAFT' && (
        <SaveBar
          status={saveStatus}
          dirty={dirty}
          errorMessage={errors.length > 0 ? t('news_bar_invalid') : t('news_save_error')}
          labels={labels}
          onSave={() => void persist(false)}
          onPublish={() => void persist(true)}
          onDiscard={discard}
        />
      )}
      {published && (
        <div className={styles.bar}>
          <p role="status">{saveStatus === 'saving' ? t('news_bar_saving') : saveStatus === 'error' ? (errors.length > 0 ? t('news_bar_invalid') : t('news_save_error')) : dirty ? t('news_bar_unsaved') : saveStatus === 'saved' ? t('news_bar_saved') : ''}</p>
          <Button variant="ghost" disabled={!dirty || saveStatus === 'saving'} onClick={discard}>{t('news_bar_discard')}</Button>
          <Button variant="primary" disabled={!dirty || saveStatus === 'saving'} onClick={() => void persist(false)}>{t('news_save_changes')}</Button>
        </div>
      )}
      {pendingArchive && (
        <ConfirmDialog destructive title={t('news_archive_title')} message={t('news_archive_message')}
          confirmLabel={t('news_archive_confirm')} cancelLabel={t('news_cancel')} onConfirm={() => void archive()} onCancel={() => setPendingArchive(false)} />
      )}
      {conflict && (
        <ConfirmDialog title={t('news_conflict_title')} message={t('news_conflict_message')}
          confirmLabel={t('news_conflict_reload')} cancelLabel={t('news_conflict_keep')} onConfirm={loadLatest} onCancel={keepMine} />
      )}
    </div>
  );
}
