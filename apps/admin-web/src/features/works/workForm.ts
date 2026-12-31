import type { TranslationKey } from '../../i18n';
import type { Bilingual } from '../../ui/molecules/BilingualField';
import type { WorkCard, WorkInput } from './worksApi';

/** Editable content of a work as the form holds it: text everywhere, converted once on submit. */
export interface WorkFormState {
  title: Bilingual;
  description: Bilingual;
  sector: Bilingual;
  category: Bilingual;
  cup: string;
  parishRef: string;
  programRef: string;
  budgetLineRef: string;
  sectorRef: string;
  workType: string;
  fiscalYear: string;
  plannedStart: string;
  plannedEnd: string;
  plannedAmount: string;
  supervisorName: string;
  phase: string;
  carryover: boolean;
}

export type WorkFieldKey =
  | 'title' | 'description' | 'sector' | 'category' | 'cup' | 'parishRef' | 'programRef' | 'budgetLineRef' | 'sectorRef'
  | 'workType' | 'fiscalYear' | 'plannedStart' | 'plannedEnd' | 'plannedAmount' | 'supervisorName';

export type WorkErrors = Partial<Record<WorkFieldKey, TranslationKey>>;

const blank: Bilingual = { es: '', ki: '' };

export const emptyWorkForm = (fiscalYear: number): WorkFormState => ({
  title: blank, description: blank, sector: blank, category: blank, cup: '', parishRef: '', programRef: '', budgetLineRef: '',
  sectorRef: '', workType: '', fiscalYear: String(fiscalYear), plannedStart: '', plannedEnd: '', plannedAmount: '',
  supervisorName: '', phase: '0', carryover: false,
});

export const formFromWork = (work: WorkCard): WorkFormState => ({
  title: { es: work.title, ki: work.titleKi ?? '' },
  description: { es: work.description, ki: work.descriptionKi ?? '' },
  sector: { es: work.sectorName, ki: work.sectorNameKi ?? '' },
  category: { es: work.categoryName, ki: work.categoryNameKi ?? '' },
  cup: work.cup,
  parishRef: work.parishRef,
  programRef: work.programRef,
  budgetLineRef: work.budgetLineRef,
  sectorRef: '',
  workType: work.workType,
  fiscalYear: String(work.fiscalYear),
  plannedStart: work.plannedStart,
  plannedEnd: work.plannedEnd,
  plannedAmount: work.plannedAmount,
  supervisorName: work.supervisorName,
  phase: String(work.phase),
  carryover: work.carryover,
});

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;
/** Positive USD amount with at most two decimals; works-svc applies the same rule. */
export const AMOUNT = /^(?!0+(\.0{1,2})?$)\d+(\.\d{1,2})?$/;

export const TITLE_MAX = 200;
export const DESCRIPTION_MAX = 2000;

/** Inline validation, one plain-language message per invalid field. Empty object means valid. */
export function validateWork(form: WorkFormState): WorkErrors {
  const errors: WorkErrors = {};
  const required = (key: WorkFieldKey, value: string) => {
    if (!value.trim()) errors[key] = 'works_err_required';
  };
  required('title', form.title.es);
  required('description', form.description.es);
  required('sector', form.sector.es);
  required('category', form.category.es);
  required('cup', form.cup);
  required('workType', form.workType);
  required('supervisorName', form.supervisorName);
  if (form.title.es.length > TITLE_MAX || form.title.ki.length > TITLE_MAX) errors.title = 'works_err_too_long';
  if (form.description.es.length > DESCRIPTION_MAX || form.description.ki.length > DESCRIPTION_MAX) errors.description = 'works_err_too_long';
  for (const key of ['parishRef', 'programRef', 'budgetLineRef'] as const) {
    if (!form[key].trim()) errors[key] = 'works_err_required';
    else if (!UUID.test(form[key].trim())) errors[key] = 'works_err_uuid';
  }
  if (form.sectorRef.trim() && !UUID.test(form.sectorRef.trim())) errors.sectorRef = 'works_err_uuid';
  const year = Number(form.fiscalYear);
  if (!Number.isInteger(year) || year < 2000 || year > 2100) errors.fiscalYear = 'works_err_year';
  if (!ISO_DATE.test(form.plannedStart)) errors.plannedStart = 'works_err_required';
  if (!ISO_DATE.test(form.plannedEnd)) errors.plannedEnd = 'works_err_required';
  else if (ISO_DATE.test(form.plannedStart) && form.plannedEnd < form.plannedStart) errors.plannedEnd = 'works_err_dates';
  if (!AMOUNT.test(form.plannedAmount.trim())) errors.plannedAmount = 'works_err_amount';
  return errors;
}

const optional = (value: string): string | null => (value.trim() ? value.trim() : null);

/** Converts a validated form to the GraphQL input; empty Kichwa texts become null so the app falls back to Spanish. */
export function toWorkInput(form: WorkFormState): WorkInput {
  return {
    title: form.title.es.trim(),
    titleKi: optional(form.title.ki),
    description: form.description.es.trim(),
    descriptionKi: optional(form.description.ki),
    cup: form.cup.trim(),
    parishRef: form.parishRef.trim(),
    programRef: form.programRef.trim(),
    budgetLineRef: form.budgetLineRef.trim(),
    sectorRef: optional(form.sectorRef),
    sectorName: form.sector.es.trim(),
    sectorNameKi: optional(form.sector.ki),
    categoryName: form.category.es.trim(),
    categoryNameKi: optional(form.category.ki),
    workType: form.workType.trim(),
    fiscalYear: Number(form.fiscalYear),
    plannedStart: form.plannedStart,
    plannedEnd: form.plannedEnd,
    plannedAmount: form.plannedAmount.trim(),
    supervisorName: form.supervisorName.trim(),
    phase: Number(form.phase),
    carryover: form.carryover,
  };
}

export interface ProgressFormState { physical: number | null; financial: number | null; phase: string }

/** Percent values must be inside 0..100; returns the invalid field names. */
export function validateProgress(form: ProgressFormState): Partial<Record<'physical' | 'financial', TranslationKey>> {
  const errors: Partial<Record<'physical' | 'financial', TranslationKey>> = {};
  for (const key of ['physical', 'financial'] as const) {
    const value = form[key];
    if (value === null || !Number.isFinite(value) || value < 0 || value > 100) errors[key] = 'works_err_percent';
  }
  return errors;
}
