import { describe, expect, it } from 'vitest';
import { es } from '../../i18n/es';
import { ki } from '../../i18n/ki';
import { createInMemoryAssembliesRepository } from './assembliesRepository';

describe('in-memory assemblies repository (mock, SCRUM-433)', () => {
  it('has two urgent meetings and features the first one', () => {
    const repo = createInMemoryAssembliesRepository();
    expect(repo.urgentCount()).toBe(2);
    expect(repo.featured()?.id).toBe('budget');
  });

  it('registers attendance once and keeps it per instance', () => {
    const repo = createInMemoryAssembliesRepository();
    expect(repo.hasAttended('budget')).toBe(false);
    expect(repo.registerAttendance('budget')).toBe(true);
    expect(repo.hasAttended('budget')).toBe(true);
    expect(repo.registerAttendance('budget')).toBe(false);
    expect(repo.registerAttendance('nope')).toBe(false);
    expect(createInMemoryAssembliesRepository().hasAttended('budget')).toBe(false);
  });

  it('has Spanish and Kichwa text for every meeting', () => {
    for (const m of createInMemoryAssembliesRepository().list()) {
      for (const key of [m.tag, m.title, m.when]) {
        expect(es[key], key).toBeTruthy();
        expect(ki[key as keyof typeof ki], key).toBeTruthy();
      }
    }
  });
});
