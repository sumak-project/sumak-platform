import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import { Button } from '../../ui/atoms/Button';
import { Spinner } from '../../ui/atoms/Spinner';
import { BilingualField } from '../../ui/molecules/BilingualField';
import { Card } from '../../ui/molecules/Card';
import { ConfirmDialog } from '../../ui/molecules/ConfirmDialog';
import { DateField } from '../../ui/molecules/DateField';
import { NumberField } from '../../ui/molecules/NumberField';
import { Notice } from '../../ui/molecules/Notice';
import { SelectField } from '../../ui/molecules/SelectField';
import { TextField } from '../../ui/molecules/TextField';
import { FormErrorSummary, type FormError } from '../../ui/organisms/FormErrorSummary';
import { Repeater } from '../../ui/organisms/Repeater';
import { SaveBar, type SaveStatus } from '../../ui/organisms/SaveBar';
import { closeProcess, fetchProcess, openProcess } from './votingApi';
import {
  emptyForm, emptyProgram, emptyProject, errorFor, fieldId, fromProcess, ICONS, TINTS, UNITS, validate,
  type ProcessForm, type ProgramForm, type ProjectForm,
} from './votingForm';
import { saveDraft } from './votingSave';
import styles from './VotingPage.module.css';

/** Wrapper that the error summary can focus; the control keeps its own label association. */
function Anchor({ path, children }: { path: string; children: ReactNode }) {
  return <div id={fieldId(path)} tabIndex={-1} className={styles.anchor}>{children}</div>;
}

interface Props {
  accessToken: string;
  processId: string | null;
  onBack: () => void;
  onChanged: () => void;
}

export function VotingProcessForm({ accessToken, processId, onBack, onChanged }: Props) {
  const { t } = useI18n();
  const [baseline, setBaseline] = useState<ProcessForm | null>(processId ? null : emptyForm());
  const [form, setForm] = useState<ProcessForm>(emptyForm());
  const [status, setStatus] = useState<'DRAFT' | 'OPEN' | 'CLOSED'>('DRAFT');
  const [loadFailed, setLoadFailed] = useState(false);
  const [saveStatus, setSaveStatus] = useState<SaveStatus>('idle');
  const [errors, setErrors] = useState<FormError[]>([]);
  const [pendingClose, setPendingClose] = useState(false);

  const apply = useCallback((loaded: ProcessForm, nextStatus: 'DRAFT' | 'OPEN' | 'CLOSED') => {
    setBaseline(loaded);
    setForm(loaded);
    setStatus(nextStatus);
  }, []);

  useEffect(() => {
    if (!processId) return;
    let active = true;
    fetchProcess(accessToken, processId)
      .then((process) => active && apply(fromProcess(process), process.status))
      .catch(() => active && setLoadFailed(true));
    return () => {
      active = false;
    };
  }, [accessToken, processId, apply]);

  if (loadFailed) {
    return (
      <Card>
        <Notice tone="danger" alert>{t('voting_load_error')}</Notice>
        <Button variant="secondary" onClick={onBack}>{t('voting_back')}</Button>
      </Card>
    );
  }
  if (!baseline) return <Spinner />;

  const readOnly = status !== 'DRAFT';
  const dirty = JSON.stringify(form) !== JSON.stringify(baseline);
  const patch = (changes: Partial<ProcessForm>) => setForm({ ...form, ...changes });
  const patchProgram = (index: number, changes: Partial<ProgramForm>) =>
    patch({ programs: form.programs.map((program, i) => (i === index ? { ...program, ...changes } : program)) });
  const patchProject = (programIndex: number, projectIndex: number, changes: Partial<ProjectForm>) =>
    patchProgram(programIndex, {
      projects: form.programs[programIndex].projects.map((project, j) => (j === projectIndex ? { ...project, ...changes } : project)),
    });

  const check = (): boolean => {
    const found = validate(form, t);
    setErrors(found);
    if (found.length > 0) {
      setSaveStatus('error');
      return false;
    }
    return true;
  };

  const persist = async (open: boolean) => {
    if (!check()) return;
    setSaveStatus('saving');
    try {
      let saved = { processId: form.processId ?? '', rowVersion: form.rowVersion };
      if (dirty || form.processId === null) saved = await saveDraft(accessToken, form);
      if (open) {
        await openProcess(accessToken, saved.processId, saved.rowVersion);
        setSaveStatus('saved');
        onChanged();
        onBack();
        return;
      }
      const reloaded = await fetchProcess(accessToken, saved.processId);
      apply(fromProcess(reloaded), reloaded.status);
      setSaveStatus('saved');
      onChanged();
    } catch {
      setSaveStatus('error');
    }
  };

  const labels = {
    unsaved: t('voting_bar_unsaved'), saving: t('voting_bar_saving'), saved: t('voting_bar_saved'), error: t('voting_bar_error'),
    saveDraft: t('voting_bar_save'), publish: t('voting_bar_publish'), discard: t('voting_bar_discard'),
    confirmPublish: t('voting_bar_confirm_publish'), confirmDiscard: t('voting_bar_confirm_discard'),
    publishTitle: t('voting_bar_publish_title'), publishMessage: t('voting_bar_publish_message'),
    discardTitle: t('voting_bar_discard_title'), discardMessage: t('voting_bar_discard_message'),
    keepEditing: t('voting_bar_keep_editing'),
  };
  const bilingual = { es: t('voting_lang_es'), ki: t('voting_lang_ki'), optional: t('voting_optional') };
  const repeaterLabels = { moveUp: t('voting_move_up'), moveDown: t('voting_move_down'), remove: t('voting_remove') };
  const isNew = form.processId === null;

  return (
    <div className={styles.stack}>
      <div className={styles.toolbar}>
        <Button variant="ghost" onClick={onBack}>{t('voting_back')}</Button>
        {status === 'OPEN' && <Button variant="secondary" onClick={() => setPendingClose(true)}>{t('voting_close')}</Button>}
      </div>
      {readOnly && <Notice tone="warning">{t('voting_readonly')}</Notice>}
      {readOnly && saveStatus === 'error' && <Notice tone="danger" alert>{t('voting_save_error')}</Notice>}
      <FormErrorSummary errors={errors} title={t('voting_error_summary')} />
      <fieldset className={styles.plain} disabled={readOnly}>
        <div className={styles.stack}>
          <Card title={t('voting_section_process')}>
            <div className={styles.section}>
              <Anchor path="title">
                <BilingualField label={t('voting_title')} help={t('voting_title_help')} value={form.title} maxLength={220}
                  labels={bilingual} errors={{ es: errorFor(errors, 'title') }} onChange={(title) => patch({ title })} />
              </Anchor>
              <Anchor path="description">
                <BilingualField multiline label={t('voting_description')} help={t('voting_description_help')} value={form.description}
                  maxLength={2000} labels={bilingual} errors={{ es: errorFor(errors, 'description') }} onChange={(description) => patch({ description })} />
              </Anchor>
              <div className={styles.grid}>
                <Anchor path="opensAt">
                  <DateField required label={t('voting_opens')} help={t('voting_opens_help')} value={form.opensAt}
                    error={errorFor(errors, 'opensAt')} onChange={(opensAt) => patch({ opensAt })} />
                </Anchor>
                <Anchor path="closesAt">
                  <DateField required label={t('voting_closes')} help={t('voting_closes_help')} value={form.closesAt}
                    error={errorFor(errors, 'closesAt')} onChange={(closesAt) => patch({ closesAt })} />
                </Anchor>
              </div>
              {isNew && (
                <div className={styles.grid}>
                  <Anchor path="ruleRef">
                    <TextField required label={t('voting_rule')} help={t('voting_rule_help')} value={form.ruleRef}
                      error={errorFor(errors, 'ruleRef')} onChange={(ruleRef) => patch({ ruleRef })} />
                  </Anchor>
                  <Anchor path="protocolVersion">
                    <TextField required label={t('voting_protocol')} help={t('voting_protocol_help')} value={form.protocolVersion}
                      maxLength={40} error={errorFor(errors, 'protocolVersion')} onChange={(protocolVersion) => patch({ protocolVersion })} />
                  </Anchor>
                </div>
              )}
            </div>
          </Card>
          <Card title={t('voting_section_programs')}>
            <Anchor path="programs">
              {errorFor(errors, 'programs') && <Notice tone="danger" alert>{errorFor(errors, 'programs')}</Notice>}
              <Repeater
                legend={t('voting_programs')}
                rows={form.programs}
                onChange={(programs) => patch({ programs })}
                newRow={emptyProgram}
                addLabel={t('voting_add_program')}
                labels={repeaterLabels}
                renderRow={(program, i) => (
                  <div className={styles.nested}>
                    <Anchor path={`program-${i}-label`}>
                      <BilingualField label={t('voting_program_label')} help={t('voting_program_label_help')} value={program.label} maxLength={200}
                        labels={bilingual} errors={{ es: errorFor(errors, `program-${i}-label`) }} onChange={(label) => patchProgram(i, { label })} />
                    </Anchor>
                    <Anchor path={`program-${i}-description`}>
                      <BilingualField multiline label={t('voting_program_description')} help={t('voting_program_description_help')} value={program.description}
                        maxLength={2000} labels={bilingual} errors={{ es: errorFor(errors, `program-${i}-description`) }}
                        onChange={(description) => patchProgram(i, { description })} />
                    </Anchor>
                    <div className={styles.grid}>
                      <SelectField label={t('voting_icon')} help={t('voting_icon_help')} value={program.icon}
                        options={ICONS.map((icon) => ({ value: icon, label: t(`voting_icon_${icon}`) }))} onChange={(e) => patchProgram(i, { icon: e.target.value })} />
                      <SelectField label={t('voting_tint')} help={t('voting_tint_help')} value={program.tint}
                        options={TINTS.map((tint) => ({ value: tint, label: t(`voting_tint_${tint}`) }))}
                        onChange={(e) => patchProgram(i, { tint: e.target.value as ProgramForm['tint'] })} />
                      <Anchor path={`program-${i}-audio`}>
                        <NumberField label={t('voting_audio')} help={t('voting_audio_help')} optionalLabel={t('voting_optional')} min={0} max={3600}
                          value={program.audioSeconds} error={errorFor(errors, `program-${i}-audio`)} onChange={(audioSeconds) => patchProgram(i, { audioSeconds })} />
                      </Anchor>
                      {!isNew && program.optionId && (
                        <SelectField label={t('voting_visibility')} help={t('voting_visibility_help')} value={program.enabled ? 'yes' : 'no'}
                          options={[{ value: 'yes', label: t('voting_visible') }, { value: 'no', label: t('voting_hidden') }]}
                          onChange={(e) => patchProgram(i, { enabled: e.target.value === 'yes' })} />
                      )}
                    </div>
                    <Repeater
                      legend={t('voting_projects')}
                      rows={program.projects}
                      onChange={(projects) => patchProgram(i, { projects })}
                      newRow={emptyProject}
                      addLabel={t('voting_add_project')}
                      labels={repeaterLabels}
                      renderRow={(project, j) => (
                        <div className={styles.nested}>
                          <Anchor path={`program-${i}-project-${j}-name`}>
                            <BilingualField label={t('voting_project_name')} value={project.name} maxLength={200} labels={bilingual}
                              errors={{ es: errorFor(errors, `program-${i}-project-${j}-name`) }} onChange={(name) => patchProject(i, j, { name })} />
                          </Anchor>
                          <div className={styles.grid}>
                            <Anchor path={`program-${i}-project-${j}-duration`}>
                              <TextField required inputMode="decimal" label={t('voting_project_duration')} help={t('voting_project_duration_help')}
                                value={project.durationValue} error={errorFor(errors, `program-${i}-project-${j}-duration`)}
                                onChange={(durationValue) => patchProject(i, j, { durationValue })} />
                            </Anchor>
                            <SelectField label={t('voting_project_unit')} value={project.durationUnit}
                              options={UNITS.map((unit) => ({ value: unit, label: t(`voting_unit_${unit}`) }))}
                              onChange={(e) => patchProject(i, j, { durationUnit: e.target.value as ProjectForm['durationUnit'] })} />
                            <Anchor path={`program-${i}-project-${j}-cost`}>
                              <TextField required inputMode="decimal" label={t('voting_project_cost')} help={t('voting_project_cost_help')}
                                value={project.costUsd} error={errorFor(errors, `program-${i}-project-${j}-cost`)}
                                onChange={(costUsd) => patchProject(i, j, { costUsd })} />
                            </Anchor>
                          </div>
                        </div>
                      )}
                    />
                  </div>
                )}
              />
            </Anchor>
          </Card>
        </div>
      </fieldset>
      {!readOnly && (
        <SaveBar
          status={saveStatus}
          dirty={dirty}
          errorMessage={errors.length > 0 ? t('voting_bar_invalid') : t('voting_save_error')}
          labels={labels}
          onSave={() => void persist(false)}
          onPublish={() => void persist(true)}
          onDiscard={() => {
            setForm(baseline);
            setErrors([]);
            setSaveStatus('idle');
          }}
        />
      )}
      {pendingClose && (
        <CloseConfirm
          onCancel={() => setPendingClose(false)}
          onConfirm={async () => {
            setPendingClose(false);
            try {
              await closeProcess(accessToken, form.processId ?? '', form.rowVersion);
              onChanged();
              onBack();
            } catch {
              setSaveStatus('error');
            }
          }}
        />
      )}
    </div>
  );
}


function CloseConfirm({ onConfirm, onCancel }: { onConfirm: () => void; onCancel: () => void }) {
  const { t } = useI18n();
  return (
    <ConfirmDialog destructive title={t('voting_close_title')} message={t('voting_close_message')}
      confirmLabel={t('voting_close_confirm')} cancelLabel={t('voting_cancel')} onConfirm={onConfirm} onCancel={onCancel} />
  );
}
