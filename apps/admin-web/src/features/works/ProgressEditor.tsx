import { useRef, useState } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import { Button } from '../../ui/atoms/Button';
import { NumberField } from '../../ui/molecules/NumberField';
import { Notice } from '../../ui/molecules/Notice';
import { SelectField } from '../../ui/molecules/SelectField';
import styles from './WorkEditor.module.css';
import { validateProgress } from './workForm';
import { isVersionConflict, updateWorkProgress, type WorkCard } from './worksApi';

type Message = { tone: 'success' | 'danger'; text: string } | null;

/** Records physical and financial progress and the phase; the backend moves the status with it. */
export function ProgressEditor({ accessToken, work, onSaved }: { accessToken: string; work: WorkCard; onSaved: () => void }) {
  const { t } = useI18n();
  const [physical, setPhysical] = useState<number | null>(work.physicalProgress);
  const [financial, setFinancial] = useState<number | null>(work.financialProgress);
  const [phase, setPhase] = useState(String(work.phase));
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<Message>(null);
  const version = useRef(work.version);
  const commandId = useRef(crypto.randomUUID());
  const errors = validateProgress({ physical, financial, phase });
  const [showErrors, setShowErrors] = useState(false);
  const phases = [0, 1, 2].map((value) => ({ value: String(value), label: t(`works_phase_${value}` as 'works_phase_0') }));

  const submit = async () => {
    setShowErrors(true);
    if (Object.keys(validateProgress({ physical, financial, phase })).length > 0) return;
    setBusy(true);
    setMessage(null);
    try {
      const result = await updateWorkProgress(accessToken, work.workId, version.current, commandId.current, {
        physicalProgress: physical!, financialProgress: financial!, phase: Number(phase),
      });
      version.current = result.version;
      commandId.current = crypto.randomUUID();
      setMessage({ tone: 'success', text: t('works_progress_saved') });
      onSaved();
    } catch (failure) {
      setMessage({ tone: 'danger', text: t(isVersionConflict(failure) ? 'works_conflict' : 'works_save_error') });
    } finally {
      setBusy(false);
    }
  };

  const shown = (key: 'physical' | 'financial') => (showErrors && errors[key] ? t(errors[key]!) : undefined);
  return (
    <form noValidate className={styles.form} onSubmit={(event) => { event.preventDefault(); void submit(); }} aria-label={t('works_progress_title')}>
      <p>{t('works_progress_help')}</p>
      <div className={styles.grid}>
        <NumberField required min={0} max={100} step={1} label={`${t('works_physical')} (%)`} value={physical} error={shown('physical')} onChange={setPhysical} />
        <NumberField required min={0} max={100} step={1} label={`${t('works_financial')} (%)`} value={financial} error={shown('financial')} onChange={setFinancial} />
        <SelectField label={t('works_f_phase')} options={phases} value={phase} onChange={(event) => setPhase(event.target.value)} />
      </div>
      {message && <Notice tone={message.tone} alert={message.tone === 'danger'}>{message.text}</Notice>}
      <div><Button type="submit" disabled={busy}>{t('works_progress_save')}</Button></div>
    </form>
  );
}
