import { useEffect, useMemo, useRef, useState } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import { BilingualField } from '../../ui/molecules/BilingualField';
import { DateField } from '../../ui/molecules/DateField';
import { Notice } from '../../ui/molecules/Notice';
import { SelectField } from '../../ui/molecules/SelectField';
import { TextField } from '../../ui/molecules/TextField';
import { FormErrorSummary, type FormError } from '../../ui/organisms/FormErrorSummary';
import { SaveBar, type SaveStatus } from '../../ui/organisms/SaveBar';
import styles from './WorkEditor.module.css';
import {
  DESCRIPTION_MAX, TITLE_MAX, emptyWorkForm, formFromWork, toWorkInput, validateWork, type WorkErrors, type WorkFieldKey, type WorkFormState,
} from './workForm';
import { createWork, fetchParishes, isVersionConflict, type ParishOption, publishWork, updateWork, type WorkCard } from './worksApi';

interface Props {
  accessToken: string;
  /** The published work being edited; null creates a new draft. */
  work: WorkCard | null;
  /** Called after a successful publish so the list reloads. */
  onPublished: () => void;
}

type Message = { tone: 'success' | 'danger'; text: string } | null;

/** Create or edit one work: every field the mobile tracking screens show is an input here (Spanish required, Kichwa optional). */
export function WorkEditor({ accessToken, work, onPublished }: Props) {
  const { t } = useI18n();
  const initial = useMemo(() => (work ? formFromWork(work) : emptyWorkForm(new Date().getFullYear())), [work]);
  const [form, setForm] = useState<WorkFormState>(initial);
  const [saved, setSaved] = useState<WorkFormState>(initial);
  const [errors, setErrors] = useState<WorkErrors>({});
  const [status, setStatus] = useState<SaveStatus>('idle');
  const [message, setMessage] = useState<Message>(null);
  // Identity and optimistic version of the stored work; a new draft gets them from the first save.
  const stored = useRef<{ workId: string; version: number } | null>(work ? { workId: work.workId, version: work.version } : null);
  const [published, setPublished] = useState(work !== null);
  // Reused while the same save is retried after a failure so the backend deduplicates it.
  const commandId = useRef(crypto.randomUUID());

  // Parish dropdown; if the list cannot load the field stays a free identifier input.
  const [parishes, setParishes] = useState<ParishOption[]>([]);
  useEffect(() => {
    let live = true;
    fetchParishes(accessToken).then((list) => { if (live) setParishes(list); }).catch(() => undefined);
    return () => { live = false; };
  }, [accessToken]);

  const dirty = JSON.stringify(form) !== JSON.stringify(saved);
  const set = <K extends keyof WorkFormState>(key: K, value: WorkFormState[K]) => setForm((current) => ({ ...current, [key]: value }));

  const formRef = useRef<HTMLFormElement>(null);
  // After a refused submit, move focus to the first invalid control so the user lands on the problem.
  useEffect(() => {
    if (Object.keys(errors).length > 0) formRef.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus();
  }, [errors]);
  const errorOf = (key: WorkFieldKey) => (errors[key] ? t(errors[key]!) : undefined);
  const summary: FormError[] = (Object.keys(errors) as WorkFieldKey[]).map((key) => ({ fieldId: key, message: t(errors[key]!) }));

  const check = (): boolean => {
    const found = validateWork(form);
    setErrors(found);
    if (Object.keys(found).length > 0) {
      setStatus('idle');
      return false;
    }
    return true;
  };

  /** Persists the form; returns false when validation or the backend refused it. */
  const persist = async (): Promise<boolean> => {
    if (!check()) return false;
    setStatus('saving');
    setMessage(null);
    try {
      const input = toWorkInput(form);
      const result = stored.current
        ? await updateWork(accessToken, stored.current.workId, stored.current.version, commandId.current, input)
        : await createWork(accessToken, commandId.current, input);
      stored.current = { workId: result.workId, version: result.version };
      commandId.current = crypto.randomUUID();
      setSaved(form);
      setStatus('saved');
      return true;
    } catch (failure) {
      setStatus('error');
      setMessage({ tone: 'danger', text: t(isVersionConflict(failure) ? 'works_conflict' : 'works_save_error') });
      return false;
    }
  };

  const save = async () => {
    if (await persist()) setMessage({ tone: 'success', text: t(published ? 'works_saved' : 'works_saved_draft') });
  };

  const publish = async () => {
    // A published work is live as soon as it is saved; a draft needs the explicit publish command.
    if (dirty || !stored.current) {
      if (!(await persist())) return;
    }
    if (published) {
      setMessage({ tone: 'success', text: t('works_saved') });
      return;
    }
    setStatus('saving');
    try {
      const target = stored.current!;
      const result = await publishWork(accessToken, target.workId, target.version, crypto.randomUUID());
      stored.current = { workId: result.workId, version: result.version };
      setPublished(true);
      setStatus('saved');
      setMessage({ tone: 'success', text: t('works_published_ok') });
      onPublished();
    } catch (failure) {
      setStatus('error');
      setMessage({ tone: 'danger', text: t(isVersionConflict(failure) ? 'works_conflict' : 'works_publish_error') });
    }
  };

  const discard = () => {
    setForm(saved);
    setErrors({});
    setMessage(null);
    setStatus('idle');
  };

  const bilingual = { es: t('works_lang_es'), ki: t('works_lang_ki'), optional: t('works_optional') };
  const phases = [0, 1, 2].map((phase) => ({ value: String(phase), label: t(`works_phase_${phase}` as 'works_phase_0') }));

  return (
    <form ref={formRef} noValidate className={styles.form} onSubmit={(event) => event.preventDefault()} aria-label={t(work ? 'works_edit_title' : 'works_new_title')}>
      <FormErrorSummary errors={summary} title={t('works_errors_title')} />
      <fieldset className={styles.section}>
        <legend className={styles.legend}>{t('works_section_general')}</legend>
        <BilingualField label={t('works_f_title')} help={t('works_help_title')} labels={bilingual} maxLength={TITLE_MAX}
          value={form.title} onChange={(v) => set('title', v)} errors={{ es: errorOf('title') }} />
        <BilingualField multiline label={t('works_f_description')} help={t('works_help_description')} labels={bilingual} maxLength={DESCRIPTION_MAX}
          value={form.description} onChange={(v) => set('description', v)} errors={{ es: errorOf('description') }} />
        <BilingualField label={t('works_f_category')} help={t('works_help_category')} labels={bilingual}
          value={form.category} onChange={(v) => set('category', v)} errors={{ es: errorOf('category') }} />
        <BilingualField label={t('works_f_sector')} labels={bilingual}
          value={form.sector} onChange={(v) => set('sector', v)} errors={{ es: errorOf('sector') }} />
        <div className={styles.grid}>
          <TextField required label={t('works_f_work_type')} value={form.workType} error={errorOf('workType')} onChange={(v) => set('workType', v)} />
          <TextField required label={t('works_f_supervisor')} value={form.supervisorName} error={errorOf('supervisorName')} onChange={(v) => set('supervisorName', v)} />
          <TextField required label={t('works_f_cup')} help={t('works_help_cup')} value={form.cup} error={errorOf('cup')} onChange={(v) => set('cup', v)} />
        </div>
      </fieldset>
      <fieldset className={styles.section}>
        <legend className={styles.legend}>{t('works_section_budget')}</legend>
        <div className={styles.grid}>
          <TextField required inputMode="decimal" label={t('works_f_amount')} help={t('works_help_amount')} value={form.plannedAmount}
            error={errorOf('plannedAmount')} onChange={(v) => set('plannedAmount', v)} placeholder="22000.00" />
          <TextField required inputMode="numeric" label={t('works_f_year')} value={form.fiscalYear} error={errorOf('fiscalYear')} onChange={(v) => set('fiscalYear', v)} />
          <DateField required label={t('works_f_start')} value={form.plannedStart} error={errorOf('plannedStart')} onChange={(v) => set('plannedStart', v)} />
          <DateField required label={t('works_f_end')} value={form.plannedEnd} error={errorOf('plannedEnd')} onChange={(v) => set('plannedEnd', v)} />
          <SelectField label={t('works_f_phase')} options={phases} value={form.phase} onChange={(event) => set('phase', event.target.value)} />
        </div>
        <label className={styles.check}>
          <input type="checkbox" checked={form.carryover} onChange={(event) => set('carryover', event.target.checked)} />
          {t('works_f_carryover')}
        </label>
      </fieldset>
      <fieldset className={styles.section}>
        <legend className={styles.legend}>{t('works_section_refs')}</legend>
        <p>{t('works_help_refs')}</p>
        <div className={styles.grid}>
          {parishes.length > 0 ? (
            <SelectField required label={t('works_parish')} placeholder="—" value={form.parishRef} error={errorOf('parishRef')}
              options={parishes.map((p) => ({ value: p.parishRef, label: p.name }))} onChange={(event) => set('parishRef', event.target.value)} />
          ) : (
            <TextField required label={t('works_f_parish')} value={form.parishRef} error={errorOf('parishRef')} onChange={(v) => set('parishRef', v)} />
          )}
          <TextField required label={t('works_f_program')} value={form.programRef} error={errorOf('programRef')} onChange={(v) => set('programRef', v)} />
          <TextField required label={t('works_f_line')} value={form.budgetLineRef} error={errorOf('budgetLineRef')} onChange={(v) => set('budgetLineRef', v)} />
          <TextField optionalLabel={t('works_optional')} label={t('works_f_sector_ref')} help={t('works_help_sector_ref')} value={form.sectorRef}
            error={errorOf('sectorRef')} onChange={(v) => set('sectorRef', v)} />
        </div>
      </fieldset>
      {message && <Notice tone={message.tone} alert={message.tone === 'danger'}>{message.text}</Notice>}
      <SaveBar
        status={status}
        dirty={dirty}
        onSave={() => void (published ? publish() : save())}
        onPublish={() => void publish()}
        onDiscard={discard}
        labels={{
          unsaved: t('works_label_unsaved'), saving: t('works_label_saving'), saved: t('works_label_saved'), error: t('works_save_error'),
          saveDraft: t(published ? 'works_label_save' : 'works_label_save_draft'), publish: t(published ? 'works_label_publish_changes' : 'works_label_publish'),
          discard: t('works_label_discard'), confirmPublish: t(published ? 'works_label_confirm_publish_changes' : 'works_label_confirm_publish'),
          confirmDiscard: t('works_label_confirm_discard'), keepEditing: t('works_label_keep'),
          publishTitle: t(published ? 'works_update_title' : 'works_publish_title'), publishMessage: t(published ? 'works_update_message' : 'works_publish_message'),
          discardTitle: t('works_discard_title'), discardMessage: t('works_discard_message'),
        }}
      />
    </form>
  );
}
