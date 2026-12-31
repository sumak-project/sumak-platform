import type { Translator } from '../../i18n';
import type { Bilingual } from '../../ui/molecules/BilingualField';
import type { FormError } from '../../ui/organisms/FormErrorSummary';
import type {
  DurationUnit, OptionContentInput, OptionInput, ProcessContentInput, ProjectInput, Tint, VotingProcess,
} from './votingApi';

/** Icons the citizen app can draw; the admin picks one per program. */
export const ICONS = ['car', 'pulse', 'book', 'leaf', 'shield', 'basket', 'location', 'wrench', 'megaphone', 'flame', 'chart', 'news'] as const;
export const TINTS: Tint[] = ['BLUE', 'PINK', 'TEAL', 'GREEN', 'ORANGE', 'PURPLE'];
export const UNITS: DurationUnit[] = ['MONTHS', 'WEEKS'];
export const DEFAULT_PROTOCOL = 'blind-v0';

export interface ProjectForm {
  name: Bilingual;
  durationValue: string;
  durationUnit: DurationUnit;
  costUsd: string;
}

export interface ProgramForm {
  /** Null while the program has not been saved yet. */
  optionId: string | null;
  programRef: string;
  parishRef: string | null;
  label: Bilingual;
  description: Bilingual;
  icon: string;
  tint: Tint;
  audioSeconds: number | null;
  enabled: boolean;
  projects: ProjectForm[];
}

export interface ProcessForm {
  processId: string | null;
  rowVersion: number;
  title: Bilingual;
  description: Bilingual;
  /** yyyy-mm-dd */
  opensAt: string;
  closesAt: string;
  ruleRef: string;
  protocolVersion: string;
  programs: ProgramForm[];
}

const blank = (): Bilingual => ({ es: '', ki: '' });

export const emptyProject = (): ProjectForm => ({ name: blank(), durationValue: '', durationUnit: 'MONTHS', costUsd: '' });

export const emptyProgram = (): ProgramForm => ({
  optionId: null,
  programRef: crypto.randomUUID(),
  parishRef: null,
  label: blank(),
  description: blank(),
  icon: ICONS[0],
  tint: 'BLUE',
  audioSeconds: null,
  enabled: true,
  projects: [],
});

export const emptyForm = (): ProcessForm => ({
  processId: null,
  rowVersion: 0,
  title: blank(),
  description: blank(),
  opensAt: '',
  closesAt: '',
  ruleRef: '',
  protocolVersion: DEFAULT_PROTOCOL,
  programs: [],
});

const day = (iso: string) => iso.slice(0, 10);

export function fromProcess(process: VotingProcess): ProcessForm {
  return {
    processId: process.processId,
    rowVersion: process.rowVersion,
    title: { es: process.title, ki: process.content.titleKi ?? '' },
    description: { es: process.content.descriptionEs ?? '', ki: process.content.descriptionKi ?? '' },
    opensAt: day(process.opensAt),
    closesAt: day(process.closesAt),
    ruleRef: '',
    protocolVersion: DEFAULT_PROTOCOL,
    programs: [...process.options]
      .sort((a, b) => a.position - b.position)
      .map((option) => ({
        optionId: option.optionId,
        programRef: option.programRef,
        parishRef: option.parishRef,
        label: { es: option.displayLabel, ki: option.content.labelKi ?? '' },
        description: { es: option.content.descriptionEs ?? '', ki: option.content.descriptionKi ?? '' },
        icon: option.content.icon ?? ICONS[0],
        tint: option.content.tint ?? 'BLUE',
        audioSeconds: option.content.audioSeconds,
        enabled: option.enabled,
        projects: option.projects.map((project) => ({
          name: { es: project.nameEs, ki: project.nameKi ?? '' },
          durationValue: project.durationValue,
          durationUnit: project.durationUnit,
          costUsd: project.costUsd,
        })),
      })),
  };
}

const orNull = (value: string): string | null => (value.trim() === '' ? null : value.trim());

export const opensInstant = (date: string) => `${date}T00:00:00Z`;
export const closesInstant = (date: string) => `${date}T23:59:59Z`;

export const processContent = (form: ProcessForm): ProcessContentInput => ({
  titleKi: orNull(form.title.ki),
  descriptionEs: orNull(form.description.es),
  descriptionKi: orNull(form.description.ki),
});

const projectInput = (project: ProjectForm): ProjectInput => ({
  nameEs: project.name.es.trim(),
  nameKi: orNull(project.name.ki),
  durationValue: Number(project.durationValue).toFixed(1),
  durationUnit: project.durationUnit,
  costUsd: Number(project.costUsd).toFixed(2),
});

export const optionContent = (program: ProgramForm): OptionContentInput => ({
  labelKi: orNull(program.label.ki),
  descriptionEs: orNull(program.description.es),
  descriptionKi: orNull(program.description.ki),
  icon: program.icon,
  tint: program.tint,
  audioSeconds: program.audioSeconds ?? 0,
});

export const optionInput = (program: ProgramForm, position: number): OptionInput => ({
  programRef: program.programRef,
  parishRef: program.parishRef,
  displayLabel: program.label.es.trim(),
  content: optionContent(program),
  position,
  projects: program.projects.map(projectInput),
});

export const projectInputs = (program: ProgramForm): ProjectInput[] => program.projects.map(projectInput);

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const DURATION = /^\d{1,4}(\.\d)?$/;
const COST = /^\d{1,12}(\.\d{1,2})?$/;
const MAX_TITLE = 220;
const MAX_LABEL = 200;
const MAX_DESCRIPTION = 2000;
const MAX_AUDIO = 3600;

export const fieldId = (path: string) => `vp-${path}`;

/** Every rule is explained in plain language next to the field (Nielsen: error prevention and recovery). */
export function validate(form: ProcessForm, t: Translator): FormError[] {
  const errors: FormError[] = [];
  const add = (path: string, message: string) => errors.push({ fieldId: fieldId(path), message });
  const long = (value: string, max: number) => value.trim().length > max;

  if (!form.title.es.trim()) add('title', t('voting_err_title_required'));
  else if (long(form.title.es, MAX_TITLE) || long(form.title.ki, MAX_TITLE)) add('title', t('voting_err_too_long', { max: MAX_TITLE }));
  if (long(form.description.es, MAX_DESCRIPTION) || long(form.description.ki, MAX_DESCRIPTION)) {
    add('description', t('voting_err_too_long', { max: MAX_DESCRIPTION }));
  }
  if (!form.opensAt) add('opensAt', t('voting_err_date_required'));
  if (!form.closesAt) add('closesAt', t('voting_err_date_required'));
  else if (form.opensAt && form.closesAt < form.opensAt) add('closesAt', t('voting_err_dates_order'));
  if (form.processId === null) {
    if (!UUID.test(form.ruleRef.trim())) add('ruleRef', t('voting_err_uuid'));
    if (!form.protocolVersion.trim() || form.protocolVersion.length > 40) add('protocolVersion', t('voting_err_protocol'));
  }
  if (form.programs.length === 0) add('programs', t('voting_err_programs_required'));
  form.programs.forEach((program, i) => {
    const base = `program-${i}`;
    if (!program.label.es.trim()) add(`${base}-label`, t('voting_err_program_label', { n: i + 1 }));
    else if (long(program.label.es, MAX_LABEL) || long(program.label.ki, MAX_LABEL)) add(`${base}-label`, t('voting_err_too_long', { max: MAX_LABEL }));
    if (long(program.description.es, MAX_DESCRIPTION) || long(program.description.ki, MAX_DESCRIPTION)) {
      add(`${base}-description`, t('voting_err_too_long', { max: MAX_DESCRIPTION }));
    }
    if (program.audioSeconds !== null && (!Number.isInteger(program.audioSeconds) || program.audioSeconds < 0 || program.audioSeconds > MAX_AUDIO)) {
      add(`${base}-audio`, t('voting_err_audio', { max: MAX_AUDIO }));
    }
    program.projects.forEach((project, j) => {
      const key = `${base}-project-${j}`;
      if (!project.name.es.trim()) add(`${key}-name`, t('voting_err_project_name', { n: i + 1, m: j + 1 }));
      else if (long(project.name.es, MAX_LABEL) || long(project.name.ki, MAX_LABEL)) add(`${key}-name`, t('voting_err_too_long', { max: MAX_LABEL }));
      if (!DURATION.test(project.durationValue.trim()) || Number(project.durationValue) <= 0) add(`${key}-duration`, t('voting_err_duration'));
      if (!COST.test(project.costUsd.trim())) add(`${key}-cost`, t('voting_err_cost'));
    });
  });
  return errors;
}

/** Message of the first error on a field path, for inline display. */
export const errorFor = (errors: FormError[], path: string): string | undefined =>
  errors.find((error) => error.fieldId === fieldId(path))?.message;
