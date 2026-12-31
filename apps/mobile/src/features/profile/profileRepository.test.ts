import { describe, expect, it } from 'vitest';
import { PREVIEW_TOKEN } from '../../api/preview';
import { createInMemoryProfileRepository, initialsOf } from './profileRepository';

describe('initialsOf (SCRUM-431)', () => {
  it('uses the first letters of the first two words in upper case', () => {
    expect(initialsOf('Juan Pérez')).toBe('JP');
    expect(initialsOf('maría de los ángeles')).toBe('MD');
  });

  it('handles one word, extra spaces and missing names', () => {
    expect(initialsOf('Juan')).toBe('J');
    expect(initialsOf('  Ana   Ruiz  ')).toBe('AR');
    expect(initialsOf(null)).toBe('?');
    expect(initialsOf('   ')).toBe('?');
  });
});

describe('in-memory profile repository (SCRUM-431)', () => {
  const repository = createInMemoryProfileRepository();

  it('returns the synthetic profile for the preview session', () => {
    const profile = repository.getProfile(PREVIEW_TOKEN);
    expect(profile.name).toBe('Juan Pérez');
    expect(profile.initials).toBe('JP');
    expect(profile.userId).toBe('usr_001');
    expect(profile.email).toBe('juan.perez@ejemplo.com');
    expect(profile.activity).toEqual({ votes: 12, reports: 3, surveys: 8 });
  });

  it('never invents contact data for a real session', () => {
    const profile = repository.getProfile('not-a-preview-token');
    expect(profile.email).toBeNull();
    expect(profile.phone).toBeNull();
    expect(profile.parish).toBeNull();
    expect(profile.activity).toBeNull();
  });
});
