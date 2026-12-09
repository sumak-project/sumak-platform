import { describe, expect, it } from 'vitest';
import { firstNameFromToken } from './session';
import { isTelegramLink } from '../features/telegram/telegramLink';

const token = (claims: object) =>
  `h.${Buffer.from(JSON.stringify(claims)).toString('base64url')}.s`;

describe('firstNameFromToken', () => {
  it('reads given_name, then name', () => {
    expect(firstNameFromToken(token({ given_name: 'María José' }))).toBe('María');
    expect(firstNameFromToken(token({ name: 'Luis Pérez' }))).toBe('Luis');
  });

  it('returns null for missing claims or a malformed token', () => {
    expect(firstNameFromToken(token({}))).toBeNull();
    expect(firstNameFromToken('garbage')).toBeNull();
  });
});

describe('isTelegramLink', () => {
  it('accepts only Telegram links', () => {
    expect(isTelegramLink('https://t.me/bot?start=abc')).toBe(true);
    expect(isTelegramLink('tg://resolve?domain=bot')).toBe(true);
    expect(isTelegramLink('https://evil.example/t.me/')).toBe(false);
    expect(isTelegramLink('javascript:alert(1)')).toBe(false);
  });
});
