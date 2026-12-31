import { describe, expect, it } from 'vitest';
import { PREVIEW_TOKEN } from '../../api/preview';
import { identityOf, isPreviewSession, maskCedula, PREVIEW_IDENTITY } from './identity';

describe('identity (SCRUM-429)', () => {
  it('masks the middle of a 10-digit cedula', () => {
    expect(maskCedula('1712345678')).toBe('17******78');
  });

  it('hides anything that is not a cedula', () => {
    expect(maskCedula(null)).toBe('**********');
    expect(maskCedula('juan.perez')).toBe('**********');
    expect(maskCedula('123')).toBe('**********');
  });

  it('recognizes the preview session and returns the synthetic identity without reading the token', () => {
    expect(isPreviewSession(PREVIEW_TOKEN)).toBe(true);
    expect(isPreviewSession('a.b.c')).toBe(false);
    expect(identityOf(PREVIEW_TOKEN)).toEqual({ name: PREVIEW_IDENTITY.name, maskedCedula: '17******78' });
  });

  it('returns no name and a hidden cedula for an unreadable token', () => {
    expect(identityOf('not-a-token')).toEqual({ name: null, maskedCedula: '**********' });
  });
});
