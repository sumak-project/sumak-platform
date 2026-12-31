import { describe, expect, it } from 'vitest';
import { emptyWorkForm, formFromWork, toWorkInput, validateProgress, validateWork, type WorkFormState } from './workForm';
import type { WorkCard } from './worksApi';

const UUID = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa';
const valid = (): WorkFormState => ({
  ...emptyWorkForm(2027),
  title: { es: 'Puente', ki: '' }, description: { es: 'Puente vehicular', ki: 'Chaka' },
  sector: { es: 'Tabacundo', ki: '' }, category: { es: 'Vialidad', ki: '' },
  cup: '123', parishRef: UUID, programRef: UUID, budgetLineRef: UUID, workType: 'Puente',
  plannedStart: '2027-01-10', plannedEnd: '2027-06-10', plannedAmount: '22000.50', supervisorName: 'Ing. Ana',
});

describe('validateWork', () => {
  it('accepts a complete form', () => {
    expect(validateWork(valid())).toEqual({});
  });

  it('flags every required field of an empty form', () => {
    const errors = validateWork(emptyWorkForm(2027));
    expect(Object.keys(errors).sort()).toEqual([
      'budgetLineRef', 'category', 'cup', 'description', 'parishRef', 'plannedAmount', 'plannedEnd', 'plannedStart',
      'programRef', 'sector', 'supervisorName', 'title', 'workType',
    ]);
  });

  it('rejects malformed references, amounts, years and inverted dates', () => {
    const errors = validateWork({
      ...valid(), parishRef: 'nope', sectorRef: 'x', plannedAmount: '10.999', fiscalYear: '27', plannedStart: '2027-06-10', plannedEnd: '2027-01-10',
    });
    expect(errors).toMatchObject({
      parishRef: 'works_err_uuid', sectorRef: 'works_err_uuid', plannedAmount: 'works_err_amount', fiscalYear: 'works_err_year', plannedEnd: 'works_err_dates',
    });
  });

  it('rejects a zero amount', () => {
    expect(validateWork({ ...valid(), plannedAmount: '0.00' }).plannedAmount).toBe('works_err_amount');
  });
});

describe('toWorkInput', () => {
  it('sends empty Kichwa texts and the empty sector reference as null and numbers as numbers', () => {
    const input = toWorkInput({ ...valid(), phase: '2', carryover: true });
    expect(input).toMatchObject({
      title: 'Puente', titleKi: null, descriptionKi: 'Chaka', sectorRef: null, fiscalYear: 2027, phase: 2, carryover: true, plannedAmount: '22000.50',
    });
  });
});

describe('formFromWork', () => {
  it('round-trips an existing work', () => {
    const work = {
      workId: UUID, title: 'Puente', titleKi: null, description: 'D', descriptionKi: null, cup: '1', parishRef: UUID, programRef: UUID,
      budgetLineRef: UUID, sectorName: 'S', sectorNameKi: null, categoryName: 'C', categoryNameKi: 'K', workType: 'T', fiscalYear: 2026,
      plannedStart: '2026-01-01', plannedEnd: '2026-02-01', plannedAmount: '10.00', supervisorName: 'X', phase: 1, carryover: false,
    } as WorkCard;
    const form = formFromWork(work);
    expect(form.category).toEqual({ es: 'C', ki: 'K' });
    expect(toWorkInput(form)).toMatchObject({ title: 'Puente', titleKi: null, categoryNameKi: 'K', fiscalYear: 2026, phase: 1 });
  });
});

describe('validateProgress', () => {
  it('accepts 0..100 and rejects empty or out-of-range values', () => {
    expect(validateProgress({ physical: 0, financial: 100, phase: '1' })).toEqual({});
    expect(validateProgress({ physical: null, financial: 101, phase: '1' })).toEqual({ physical: 'works_err_percent', financial: 'works_err_percent' });
  });
});
