import { afterEach, describe, expect, it, vi } from 'vitest';
import { registrationError, validCedula, type RegistrationForm } from './registration';
import { registerCitizen, SignInFailure } from './session';

const validForm = (): RegistrationForm => ({
  cedula: '0123456789',
  firstNames: 'Ana María',
  lastNames: 'Pérez López',
  birthDate: '2000-02-29',
  email: 'ana@example.test',
  phone: '+593991234567',
  password: 'StrongPass123!',
  confirmation: 'StrongPass123!',
});

afterEach(() => vi.unstubAllGlobals());

describe('validCedula', () => {
  it('accepts exactly ten digits, including a leading zero', () => {
    expect(validCedula('0123456789')).toBe(true);
  });

  it.each(['123456789', '12345678901', '01234a6789', ' 0123456789', '012345678 '])(
    'rejects a malformed cedula without logging or exposing it: %s',
    (cedula) => expect(validCedula(cedula)).toBe(false),
  );
});

describe('registrationError', () => {
  it('accepts a valid form without imposing an age threshold', () => {
    const form = validForm();
    form.birthDate = '2020-01-01';
    expect(registrationError(form)).toBeNull();
  });

  it.each([
    ['cedula', { cedula: '123' }, 'error_cedula'],
    ['names', { firstNames: '  ' }, 'error_names'],
    ['names over limit', { lastNames: 'a'.repeat(101) }, 'error_names'],
    ['invalid calendar date', { birthDate: '2023-02-29' }, 'error_birth_date'],
    ['future date', { birthDate: '2999-01-01' }, 'error_birth_date'],
    ['date format', { birthDate: '01-02-2000' }, 'error_birth_date'],
    ['email', { email: 'not-an-email' }, 'error_email'],
    ['phone', { phone: '123456' }, 'error_phone'],
    ['phone with non-digits', { phone: '123-4567' }, 'error_phone'],
    ['password too short', { password: 'Aa1!short', confirmation: 'Aa1!short' }, 'password_policy'],
    ['password too long', { password: `Aa1!${'x'.repeat(125)}`, confirmation: `Aa1!${'x'.repeat(125)}` }, 'password_policy'],
    ['password missing complexity', { password: 'lowercaseonly1', confirmation: 'lowercaseonly1' }, 'password_policy'],
    ['confirmation', { confirmation: 'OtherPass123!' }, 'error_confirmation'],
  ] as const)('returns the expected key for %s', (_case, changes, expected) => {
    expect(registrationError({ ...validForm(), ...changes })).toBe(expected);
  });
});

describe('registrationError email shape', () => {
  it.each(['ana', '@example.test', 'ana@', 'ana@example', 'ana@.test', 'ana@example.', 'ana@@example.test',
    'ana@exa@mple.test', 'an a@example.test', 'ana@exa\u00a0mple.test'])('rejects %j', (email) => {
    expect(registrationError({ ...validForm(), email })).toBe('error_email');
  });

  it.each(['a@b.c', 'a@..b', 'a@b..', 'ana.maria+x@mail.example.test'])('accepts %j', (email) => {
    expect(registrationError({ ...validForm(), email })).toBeNull();
  });
});

describe('registerCitizen', () => {
  it('sends an anonymous GraphQL registration with only the six allowed input keys', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(
      JSON.stringify({ data: { registerCitizen: true } }),
      { status: 200, headers: { 'Content-Type': 'application/json' } },
    ));
    vi.stubGlobal('fetch', fetchMock);
    const form = validForm();

    await expect(registerCitizen('https://api.example.test', 'cmd-1', form)).resolves.toBeUndefined();

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, request] = fetchMock.mock.calls[0];
    expect(url).toBe('https://api.example.test/graphql');
    expect(request.method).toBe('POST');
    expect(request.headers).toEqual({ 'Content-Type': 'application/json' });
    expect(request.headers.Authorization).toBeUndefined();
    const body = JSON.parse(request.body);
    expect(body.variables).toEqual({
      input: {
        commandId: 'cmd-1',
        cedula: form.cedula,
        firstNames: form.firstNames,
        lastNames: form.lastNames,
        email: form.email,
        password: form.password,
      },
    });
    expect(Object.keys(body.variables.input).sort()).toEqual(
      ['cedula', 'commandId', 'email', 'firstNames', 'lastNames', 'password'].sort(),
    );
    expect(body.query).toContain('registerCitizen(input: $input)');
  });

  it('trims names and email in the submitted command', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(
      JSON.stringify({ data: { registerCitizen: true } }), { status: 200 },
    )));
    await registerCitizen('https://api.example.test', 'cmd-2', {
      ...validForm(), firstNames: ' Ana ', lastNames: ' Pérez ', email: ' ana@example.test ',
    });
    const body = JSON.parse(vi.mocked(fetch).mock.calls[0][1]?.body as string);
    expect(body.variables.input).toMatchObject({
      firstNames: 'Ana', lastNames: 'Pérez', email: 'ana@example.test',
    });
  });

  it.each([
    ['false result', new Response(JSON.stringify({ data: { registerCitizen: false } }), { status: 200 })],
    ['GraphQL error', new Response(JSON.stringify({ data: { registerCitizen: true }, errors: [{}] }), { status: 200 })],
    ['HTTP failure', new Response(null, { status: 503 })],
    ['invalid response JSON', new Response('not-json', { status: 200 })],
  ])('maps %s to error_registration', async (_case, response) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response));
    await expect(registerCitizen('https://api.example.test', 'cmd-3', validForm()))
      .rejects.toMatchObject({ code: 'error_registration' });
  });

  it('maps network errors to error_registration', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')));
    await expect(registerCitizen('https://api.example.test', 'cmd-4', validForm()))
      .rejects.toMatchObject({ code: 'error_registration' });
  });

  it('throws the declared registration failure type on rejection', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(
      JSON.stringify({ data: { registerCitizen: false } }), { status: 200 },
    )));
    await expect(registerCitizen('https://api.example.test', 'cmd-5', validForm()))
      .rejects.toBeInstanceOf(SignInFailure);
  });
});
