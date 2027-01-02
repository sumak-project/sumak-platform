import { describe, expect, it } from 'vitest';
import { isPreviewLogin, PREVIEW_CEDULA, PREVIEW_PASSWORD } from './preview';

describe('isPreviewLogin', () => {
  it('accepts the predefined synthetic credentials only when the preview build is on', () => {
    expect(isPreviewLogin(PREVIEW_CEDULA, PREVIEW_PASSWORD, true)).toBe(true);
    expect(isPreviewLogin(PREVIEW_CEDULA, PREVIEW_PASSWORD, false)).toBe(false);
  });
  it('rejects any other credentials', () => {
    expect(isPreviewLogin(PREVIEW_CEDULA, 'other', true)).toBe(false);
    expect(isPreviewLogin('1710034065', PREVIEW_PASSWORD, true)).toBe(false);
  });
});
