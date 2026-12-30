import { describe, expect, it } from 'vitest';
import {
  birthYearOptions, buildBirthDate, composeName, daysInMonth, draftErrors, emptyDraft, passwordChecks,
  registrationError, toRegistrationForm, type RegistrationDraft,
} from './registration';

const NOW = new Date(2026, 11, 30);

const validDraft = (): RegistrationDraft => ({
  ...emptyDraft,
  cedula: '0123456789',
  firstName: 'Ana',
  secondName: 'María',
  firstSurname: 'Pérez',
  secondSurname: 'López',
  birthDay: 29,
  birthMonth: 2,
  birthYear: 2000,
  email: 'ana@example.test',
  phone: '+593991234567',
  password: 'StrongPass123!',
  confirmation: 'StrongPass123!',
});

describe('composeName', () => {
  it('joins first and second with a single space', () => expect(composeName('Ana', 'María')).toBe('Ana María'));
  it('returns only the first when the second is empty or blank', () => {
    expect(composeName('Ana', '')).toBe('Ana');
    expect(composeName('Ana', '   ')).toBe('Ana');
  });
  it('trims and collapses inner whitespace', () => expect(composeName('  Ana ', ' María  ')).toBe('Ana María'));
});

describe('birth date builder', () => {
  it('builds YYYY-MM-DD with zero padding', () => expect(buildBirthDate(5, 3, 1999)).toBe('1999-03-05'));
  it('accepts 29 February in a leap year only', () => {
    expect(buildBirthDate(29, 2, 2000)).toBe('2000-02-29');
    expect(buildBirthDate(29, 2, 2001)).toBe('');
  });
  it.each([[30, 2, 2000], [31, 4, 2000], [31, 6, 1990], [32, 1, 2000], [0, 1, 2000]])(
    'rejects the non-existent date %i/%i/%i', (d, m, y) => expect(buildBirthDate(d, m, y)).toBe(''),
  );
  it('returns empty when a part is missing', () => {
    expect(buildBirthDate(null, 1, 2000)).toBe('');
    expect(buildBirthDate(1, null, 2000)).toBe('');
    expect(buildBirthDate(1, 1, null)).toBe('');
  });
  it('knows the days of each month', () => {
    expect(daysInMonth(2000, 2)).toBe(29);
    expect(daysInMonth(1900, 2)).toBe(28);
    expect(daysInMonth(null, 2)).toBe(29);
    expect(daysInMonth(2000, null)).toBe(31);
    expect(daysInMonth(2000, 4)).toBe(30);
  });
  it('lists years from the current year down to 120 years ago', () => {
    const years = birthYearOptions(NOW);
    expect(years[0]).toBe(2026);
    expect(years[years.length - 1]).toBe(1906);
    expect(years).toHaveLength(121);
  });
});

describe('toRegistrationForm', () => {
  it('composes names and the birth date for the unchanged API contract', () => {
    expect(toRegistrationForm(validDraft())).toMatchObject({
      firstNames: 'Ana María', lastNames: 'Pérez López', birthDate: '2000-02-29', cedula: '0123456789',
    });
  });
  it('sends a single name when the second one is empty', () => {
    const form = toRegistrationForm({ ...validDraft(), secondName: '', secondSurname: ' ' });
    expect(form.firstNames).toBe('Ana');
    expect(form.lastNames).toBe('Pérez');
  });
  it('a valid draft passes the existing form validation', () => {
    expect(registrationError(toRegistrationForm(validDraft()))).toBeNull();
  });
});

describe('draftErrors (per field)', () => {
  it('has no errors for a valid draft', () => expect(draftErrors(validDraft(), NOW)).toEqual({}));
  it('reports every empty required field on its own key', () => {
    const errors = draftErrors(emptyDraft, NOW);
    expect(Object.keys(errors).sort()).toEqual(
      ['birthDate', 'cedula', 'confirmation', 'email', 'firstName', 'firstSurname', 'password', 'phone'].sort(),
    );
  });
  it('does not require the second name or second surname', () => {
    expect(draftErrors({ ...validDraft(), secondName: '', secondSurname: '' }, NOW)).toEqual({});
  });
  it('flags only the offending field', () => {
    expect(draftErrors({ ...validDraft(), cedula: '123' }, NOW)).toEqual({ cedula: 'error_cedula' });
    expect(draftErrors({ ...validDraft(), email: 'x' }, NOW)).toEqual({ email: 'error_email' });
    expect(draftErrors({ ...validDraft(), phone: '12' }, NOW)).toEqual({ phone: 'error_phone' });
    expect(draftErrors({ ...validDraft(), confirmation: 'other' }, NOW)).toEqual({ confirmation: 'error_confirmation' });
    expect(draftErrors({ ...validDraft(), password: 'short', confirmation: 'short' }, NOW)).toEqual({ password: 'password_policy' });
  });
  it('rejects composed names over 100 characters on the second field', () => {
    const errors = draftErrors({ ...validDraft(), firstName: 'a'.repeat(60), secondName: 'b'.repeat(60) }, NOW);
    expect(errors).toEqual({ secondName: 'error_name_too_long' });
    expect(draftErrors({ ...validDraft(), firstSurname: 'a'.repeat(101), secondSurname: '' }, NOW))
      .toEqual({ firstSurname: 'error_name_too_long' });
  });
  it('distinguishes an incomplete, impossible and future birth date', () => {
    expect(draftErrors({ ...validDraft(), birthDay: null }, NOW).birthDate).toBe('error_birth_date_incomplete');
    expect(draftErrors({ ...validDraft(), birthDay: 30, birthMonth: 2 }, NOW).birthDate).toBe('error_birth_date_invalid');
    expect(draftErrors({ ...validDraft(), birthDay: 31, birthMonth: 12, birthYear: 2026 }, NOW).birthDate)
      .toBe('error_birth_date_future');
  });
  it('accepts today as birth date boundary', () => {
    expect(draftErrors({ ...validDraft(), birthDay: 30, birthMonth: 12, birthYear: 2026 }, NOW).birthDate).toBeUndefined();
  });
});

describe('passwordChecks', () => {
  it('reports each rule independently', () => {
    expect(passwordChecks('')).toEqual({ length: false, lower: false, upper: false, digit: false, symbol: false });
    expect(passwordChecks('abcdefghijkl')).toEqual({ length: true, lower: true, upper: false, digit: false, symbol: false });
    expect(passwordChecks('StrongPass123!')).toEqual({ length: true, lower: true, upper: true, digit: true, symbol: true });
  });
  it('treats more than 128 characters as failing the length rule', () => {
    expect(passwordChecks(`Aa1!${'x'.repeat(125)}`).length).toBe(false);
  });
});
