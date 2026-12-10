import { act, render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';
import { useT } from '../i18n/I18nContext';
import { mockMatchMedia } from '../test/helpers';
import { PreferencesProvider, usePreferences } from './PreferencesContext';

const KEY = 'sumak.preferences';
const html = document.documentElement;

function Probe() {
  const p = usePreferences();
  const t = useT();
  return (
    <div>
      <span data-testid="state">{`${p.theme}|${p.language}|${p.textSize}`}</span>
      <span data-testid="home">{t('nav_home')}</span>
      <button onClick={() => p.setTheme('dark')}>dark</button>
      <button onClick={() => p.setLanguage('ki')}>ki</button>
      <button onClick={() => p.setTextSize('xl')}>xl</button>
    </div>
  );
}

const mount = () => render(<PreferencesProvider><Probe /></PreferencesProvider>);
const state = () => screen.getByTestId('state').textContent;

describe('PreferencesProvider', () => {
  let media: ReturnType<typeof mockMatchMedia>;
  beforeEach(() => {
    media = mockMatchMedia(false);
  });

  it('uses system/es/md defaults and applies them to <html>', () => {
    mount();
    expect(state()).toBe('system|es|md');
    expect(html.dataset.theme).toBe('light');
    expect(html.dataset.textSize).toBe('md');
    expect(html.lang).toBe('es');
  });

  it('applies and persists changes (Kichwa sets lang=qu)', async () => {
    mount();
    act(() => screen.getByText('dark').click());
    act(() => screen.getByText('ki').click());
    act(() => screen.getByText('xl').click());
    expect(html.dataset.theme).toBe('dark');
    expect(html.dataset.textSize).toBe('xl');
    expect(html.lang).toBe('qu');
    expect(JSON.parse(localStorage.getItem(KEY)!)).toEqual({ theme: 'dark', language: 'ki', textSize: 'xl' });
    expect(screen.getByTestId('home')).toHaveTextContent('Kallari');
  });

  it('restores valid stored values', () => {
    localStorage.setItem(KEY, JSON.stringify({ theme: 'dark', language: 'ki', textSize: 'lg' }));
    mount();
    expect(state()).toBe('dark|ki|lg');
    expect(html.dataset.theme).toBe('dark');
  });

  it('ignores invalid stored values field by field', () => {
    localStorage.setItem(KEY, JSON.stringify({ theme: 'neon', language: 'ki', textSize: 99 }));
    mount();
    expect(state()).toBe('system|ki|md');
  });

  it('ignores corrupt JSON', () => {
    localStorage.setItem(KEY, '{not json');
    mount();
    expect(state()).toBe('system|es|md');
  });

  it('"system" resolves from matchMedia and follows live changes', () => {
    media.setDark(true);
    mount();
    expect(html.dataset.theme).toBe('dark');
    act(() => media.setDark(false));
    expect(html.dataset.theme).toBe('light');
  });

  it('an explicit theme ignores the operating system', () => {
    localStorage.setItem(KEY, JSON.stringify({ theme: 'light' }));
    media.setDark(true);
    mount();
    expect(html.dataset.theme).toBe('light');
    act(() => media.setDark(false));
    act(() => media.setDark(true));
    expect(html.dataset.theme).toBe('light');
  });
});
