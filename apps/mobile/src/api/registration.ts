import type { TranslationKey } from '../i18n/translate';

export interface RegistrationForm {
  cedula: string;
  firstNames: string;
  lastNames: string;
  birthDate: string;
  email: string;
  phone: string;
  password: string;
  confirmation: string;
}

export const validCedula = (value: string) => /^[0-9]{10}$/.test(value);

function validDate(value: string, now: Date = new Date()) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value) || value.startsWith('0000')) return false;
  const date = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(date.getTime()) && date.toISOString().startsWith(value) &&
    date.getTime() <= Date.UTC(now.getFullYear(), now.getMonth(), now.getDate());
}

/** No whitespace, one `@` with text before it, and a dot inside the domain; checked in linear time. */
function validEmail(email: string) {
  const at = email.indexOf('@');
  if (at < 1 || at !== email.lastIndexOf('@') || /\s/.test(email)) return false;
  const dot = email.indexOf('.', at + 2);
  return dot > 0 && dot < email.length - 1;
}

export function registrationError(form: RegistrationForm) {
  if (!validCedula(form.cedula)) return 'error_cedula';
  if ([form.firstNames, form.lastNames].some(name => !name.trim() || name.trim().length > 100)) return 'error_names';
  if (!validDate(form.birthDate)) return 'error_birth_date';
  const email = form.email.trim();
  if (email.length > 254 || !validEmail(email)) return 'error_email';
  if (!/^\+?[0-9]{7,15}$/.test(form.phone)) return 'error_phone';
  const { password } = form;
  if (password.length < 12 || password.length > 128 || !/[a-z]/.test(password) ||
      !/[A-Z]/.test(password) || !/[0-9]/.test(password) || !/[^a-zA-Z0-9]/.test(password)) return 'password_policy';
  if (password !== form.confirmation) return 'error_confirmation';
  return null;
}

/** What the registration screen edits: split names and a day/month/year pick, mapped to `RegistrationForm` before sending. */
export interface RegistrationDraft {
  cedula: string;
  firstName: string;
  secondName: string;
  firstSurname: string;
  secondSurname: string;
  birthDay: number | null;
  birthMonth: number | null;
  birthYear: number | null;
  email: string;
  phone: string;
  password: string;
  confirmation: string;
}

export const emptyDraft: RegistrationDraft = {
  cedula: '', firstName: '', secondName: '', firstSurname: '', secondSurname: '',
  birthDay: null, birthMonth: null, birthYear: null, email: '', phone: '', password: '', confirmation: '',
};

export type DraftField = 'cedula' | 'firstName' | 'secondName' | 'firstSurname' | 'secondSurname' |
  'birthDate' | 'email' | 'phone' | 'password' | 'confirmation';
export type DraftErrors = Partial<Record<DraftField, TranslationKey>>;

const MAX_NAME = 100;
export const MAX_BIRTH_AGE_YEARS = 120;

/** First and optional second name joined by a single space; blanks are dropped. */
export function composeName(first: string, second: string) {
  return [first, second].map(part => part.trim().replace(/\s+/g, ' ')).filter(Boolean).join(' ');
}

export function daysInMonth(year: number | null, month: number | null) {
  if (!month) return 31;
  // Year 2000 is a leap year, used while the year is not yet chosen so 29 February stays selectable.
  return new Date(Date.UTC(year ?? 2000, month, 0)).getUTCDate();
}

/** Years from the current one down to 120 years ago, newest first. */
export function birthYearOptions(now: Date = new Date()) {
  const current = now.getFullYear();
  return Array.from({ length: MAX_BIRTH_AGE_YEARS + 1 }, (_, index) => current - index);
}

/** `YYYY-MM-DD` for a real calendar date, or an empty string when a part is missing or the date does not exist. */
export function buildBirthDate(day: number | null, month: number | null, year: number | null) {
  if (!day || !month || !year || month < 1 || month > 12 || year < 1) return '';
  if (day < 1 || day > daysInMonth(year, month)) return '';
  const pad = (value: number, size: number) => String(value).padStart(size, '0');
  return `${pad(year, 4)}-${pad(month, 2)}-${pad(day, 2)}`;
}

export function toRegistrationForm(draft: RegistrationDraft): RegistrationForm {
  return {
    cedula: draft.cedula,
    firstNames: composeName(draft.firstName, draft.secondName),
    lastNames: composeName(draft.firstSurname, draft.secondSurname),
    birthDate: buildBirthDate(draft.birthDay, draft.birthMonth, draft.birthYear),
    email: draft.email,
    phone: draft.phone,
    password: draft.password,
    confirmation: draft.confirmation,
  };
}

export function passwordChecks(password: string) {
  return {
    length: password.length >= 12 && password.length <= 128,
    lower: /[a-z]/.test(password),
    upper: /[A-Z]/.test(password),
    digit: /[0-9]/.test(password),
    symbol: /[^a-zA-Z0-9]/.test(password),
  };
}

function nameErrors(first: string, second: string, firstKey: DraftField, secondKey: DraftField): DraftErrors {
  if (!first.trim()) return { [firstKey]: 'error_required' };
  if (first.trim().length > MAX_NAME) return { [firstKey]: 'error_name_too_long' };
  if (composeName(first, second).length > MAX_NAME) return { [secondKey]: 'error_name_too_long' };
  return {};
}

function birthDateError(draft: RegistrationDraft, now: Date): TranslationKey | undefined {
  const { birthDay, birthMonth, birthYear } = draft;
  if (!birthDay || !birthMonth || !birthYear) return 'error_birth_date_incomplete';
  const value = buildBirthDate(birthDay, birthMonth, birthYear);
  if (!value) return 'error_birth_date_invalid';
  return validDate(value, now) ? undefined : 'error_birth_date_future';
}

/** Field-level problems, so the screen can show each message next to its own input. */
export function draftErrors(draft: RegistrationDraft, now: Date = new Date()): DraftErrors {
  const errors: DraftErrors = {
    ...nameErrors(draft.firstName, draft.secondName, 'firstName', 'secondName'),
    ...nameErrors(draft.firstSurname, draft.secondSurname, 'firstSurname', 'secondSurname'),
  };
  if (!validCedula(draft.cedula)) errors.cedula = 'error_cedula';
  const birth = birthDateError(draft, now);
  if (birth) errors.birthDate = birth;
  const email = draft.email.trim();
  if (email.length > 254 || !validEmail(email)) errors.email = 'error_email';
  if (!/^\+?[0-9]{7,15}$/.test(draft.phone)) errors.phone = 'error_phone';
  if (!Object.values(passwordChecks(draft.password)).every(Boolean)) errors.password = 'password_policy';
  if (draft.password !== draft.confirmation || !draft.confirmation) errors.confirmation = 'error_confirmation';
  return errors;
}
