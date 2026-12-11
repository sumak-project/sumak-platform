import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';
import { mockMatchMedia } from '../../test/helpers';
import { renderWithPrefs } from '../../test/render';
import { SettingsMenu } from './SettingsMenu';

const html = document.documentElement;

describe('SettingsMenu', () => {
  beforeEach(() => {
    mockMatchMedia(false);
  });

  it('opens from the gear button and closes with Esc', async () => {
    const user = userEvent.setup();
    renderWithPrefs(<SettingsMenu />);
    const gear = screen.getByRole('button', { name: 'Preferencias' });
    expect(gear).toHaveAttribute('aria-expanded', 'false');
    await user.click(gear);
    expect(gear).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByRole('group', { name: 'Preferencias' })).toBeInTheDocument();
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('group')).not.toBeInTheDocument();
  });

  it('closes on an outside pointer press', async () => {
    const user = userEvent.setup();
    renderWithPrefs(<SettingsMenu />);
    await user.click(screen.getByRole('button', { name: 'Preferencias' }));
    await user.click(document.body);
    expect(screen.queryByRole('group')).not.toBeInTheDocument();
  });

  it('changes theme and text size on <html>', async () => {
    const user = userEvent.setup();
    renderWithPrefs(<SettingsMenu />);
    await user.click(screen.getByRole('button', { name: 'Preferencias' }));
    await user.click(screen.getByLabelText('Oscuro'));
    expect(html.dataset.theme).toBe('dark');
    await user.click(screen.getByLabelText('Muy grande'));
    expect(html.dataset.textSize).toBe('xl');
  });

  it('switches the visible labels to Kichwa', async () => {
    const user = userEvent.setup();
    renderWithPrefs(<SettingsMenu />);
    await user.click(screen.getByRole('button', { name: 'Preferencias' }));
    expect(screen.getByText('Idioma')).toBeInTheDocument();
    await user.click(screen.getByLabelText('Kichwa'));
    expect(html.lang).toBe('qu');
    expect(screen.getByRole('button', { name: 'Allichiykuna' })).toBeInTheDocument();
    expect(screen.getByText('Shimi')).toBeInTheDocument();
    expect(screen.queryByText('Idioma')).not.toBeInTheDocument();
    expect(screen.getByLabelText('Tuta')).toBeInTheDocument();
  });
});
