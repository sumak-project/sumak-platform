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

function validDate(value: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value) || value.startsWith('0000')) return false;
  const date = new Date(`${value}T00:00:00Z`);
  const now = new Date();
  return !isNaN(date.getTime()) && date.toISOString().startsWith(value) &&
    date.getTime() <= Date.UTC(now.getFullYear(), now.getMonth(), now.getDate());
}

export function registrationError(form: RegistrationForm) {
  if (!validCedula(form.cedula)) return 'error_cedula';
  if ([form.firstNames, form.lastNames].some(name => !name.trim() || name.trim().length > 100)) return 'error_names';
  if (!validDate(form.birthDate)) return 'error_birth_date';
  const email = form.email.trim();
  if (email.length > 254 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) return 'error_email';
  if (!/^\+?[0-9]{7,15}$/.test(form.phone)) return 'error_phone';
  const { password } = form;
  if (password.length < 12 || password.length > 128 || !/[a-z]/.test(password) ||
      !/[A-Z]/.test(password) || !/[0-9]/.test(password) || !/[^a-zA-Z0-9]/.test(password)) return 'password_policy';
  if (password !== form.confirmation) return 'error_confirmation';
  return null;
}
