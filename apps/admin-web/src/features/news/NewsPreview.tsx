import { useState } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import { Icon, type IconName } from '../../ui/atoms/Icon';
import { Card } from '../../ui/molecules/Card';
import { SegmentedControl } from '../../ui/molecules/SegmentedControl';
import type { Bilingual } from '../../ui/molecules/BilingualField';
import type { NewsForm } from './newsForm';
import styles from './NewsPage.module.css';

type Lang = 'es' | 'ki';

/** Kichwa falls back to Spanish when empty, exactly like the citizen app. */
const pick = (value: Bilingual, lang: Lang) => (lang === 'ki' && value.ki.trim() ? value.ki : value.es);

/** Approximation of the citizen app card and article, so the author sees the result before publishing. */
export function NewsPreview({ form }: { form: NewsForm }) {
  const { t } = useI18n();
  const [lang, setLang] = useState<Lang>('es');
  const picture: IconName = 'news';
  return (
    <section aria-label={t('news_section_preview')}>
      <Card title={t('news_section_preview')}>
        <div className={styles.stack}>
          <SegmentedControl
            legend={t('news_preview_lang')}
            name="news-preview-lang"
            value={lang}
            options={[{ value: 'es', label: t('voting_lang_es') }, { value: 'ki', label: t('voting_lang_ki') }]}
            onChange={setLang}
          />
          <article className={styles.preview}>
            <div className={styles.picture}>
              <Icon name={picture} size={48} />
              {form.tag.es.trim() && <span className={styles.tag}>{pick(form.tag, lang)}</span>}
            </div>
            <div className={styles.body}>
              <p className={styles.meta}>{t('news_preview_pending')}</p>
              {form.title.es.trim() ? <h3 className={styles.headline}>{pick(form.title, lang)}</h3> : <p className={styles.meta}>{t('news_preview_empty')}</p>}
              {form.excerpt.es.trim() && <p className={styles.lead}>{pick(form.excerpt, lang)}</p>}
              {form.blocks.map((block, i) => {
                const text = pick(block.text, lang);
                if (!text.trim()) return null;
                if (block.kind === 'QUOTE') return <blockquote key={i} className={styles.quote}>{text}</blockquote>;
                if (block.kind === 'HEADING') return <h4 key={i} className={styles.subtitle}>{text}</h4>;
                if (block.kind === 'BULLET') return <ul key={i} className={styles.bullets}><li>{text}</li></ul>;
                return <p key={i}>{text}</p>;
              })}
              {form.author.es.trim() && <p className={styles.author}>{pick(form.author, lang)}</p>}
            </div>
          </article>
        </div>
      </Card>
    </section>
  );
}
