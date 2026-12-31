import { describe, expect, it } from 'vitest';
import { translate } from '../../i18n';
import type { VotingProcess } from './votingApi';
import { emptyForm, emptyProgram, emptyProject, fromProcess, optionInput, validate, type ProcessForm } from './votingForm';

const t = (key: Parameters<typeof translate>[1], params?: Record<string, string | number>) => translate('es', key, params);
const ids = (form: ProcessForm) => validate(form, t).map((e) => e.fieldId);

const valid = (): ProcessForm => {
  const program = { ...emptyProgram(), label: { es: 'Vialidad', ki: '' } };
  program.projects = [{ ...emptyProject(), name: { es: 'Adoquinado', ki: '' }, durationValue: '1.5', costUsd: '85000' }];
  return {
    ...emptyForm(),
    title: { es: 'Presupuesto 2027', ki: '' },
    opensAt: '2027-01-01',
    closesAt: '2027-01-10',
    ruleRef: 'b2000000-0000-4000-8000-000000000001',
    programs: [program],
  };
};

describe('validate', () => {
  it('accepts a complete form', () => {
    expect(validate(valid(), t)).toEqual([]);
  });

  it('explains every missing required field', () => {
    expect(ids(emptyForm())).toEqual(['vp-title', 'vp-opensAt', 'vp-closesAt', 'vp-ruleRef', 'vp-programs']);
  });

  it('rejects a closing date before the opening date', () => {
    expect(ids({ ...valid(), closesAt: '2026-12-31' })).toEqual(['vp-closesAt']);
  });

  it('rejects bad project numbers and an empty program name', () => {
    const form = valid();
    form.programs[0].label.es = ' ';
    form.programs[0].projects[0].durationValue = '0';
    form.programs[0].projects[0].costUsd = '10.123';
    expect(ids(form)).toEqual(['vp-program-0-label', 'vp-program-0-project-0-duration', 'vp-program-0-project-0-cost']);
  });

  it('does not ask for the rule when editing', () => {
    expect(ids({ ...valid(), processId: 'p', ruleRef: '' })).toEqual([]);
  });
});

describe('mapping', () => {
  it('turns blanks into null and formats decimals as the contract expects', () => {
    const input = optionInput(valid().programs[0], 2);
    expect(input.position).toBe(2);
    expect(input.content.labelKi).toBeNull();
    expect(input.content.audioSeconds).toBe(0);
    expect(input.projects[0]).toMatchObject({ nameKi: null, durationValue: '1.5', costUsd: '85000.00' });
  });

  it('fills the form from a process, ordered by position, with Kichwa kept', () => {
    const process: VotingProcess = {
      processId: 'p1', title: 'T', opensAt: '2027-01-01T00:00:00Z', closesAt: '2027-01-10T23:59:59Z', status: 'DRAFT', rowVersion: 3,
      content: { titleKi: 'TK', descriptionEs: 'D', descriptionKi: null },
      options: [
        { optionId: 'b', programRef: 'rb', parishRef: null, displayLabel: 'B', enabled: true, position: 1,
          content: { labelKi: null, descriptionEs: null, descriptionKi: null, icon: null, tint: null, audioSeconds: 0 }, projects: [] },
        { optionId: 'a', programRef: 'ra', parishRef: null, displayLabel: 'A', enabled: false, position: 0,
          content: { labelKi: 'AK', descriptionEs: 'x', descriptionKi: null, icon: 'car', tint: 'PINK', audioSeconds: 90 },
          projects: [{ nameEs: 'N', nameKi: 'NK', durationValue: '2.0', durationUnit: 'WEEKS', costUsd: '5.00' }] },
      ],
    };
    const form = fromProcess(process);
    expect(form).toMatchObject({ title: { es: 'T', ki: 'TK' }, opensAt: '2027-01-01', closesAt: '2027-01-10', rowVersion: 3 });
    expect(form.programs.map((p) => p.optionId)).toEqual(['a', 'b']);
    expect(form.programs[0]).toMatchObject({ icon: 'car', tint: 'PINK', audioSeconds: 90, enabled: false, label: { es: 'A', ki: 'AK' } });
    expect(form.programs[1].tint).toBe('BLUE');
  });
});
