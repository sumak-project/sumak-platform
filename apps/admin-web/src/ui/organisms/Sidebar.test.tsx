import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { Sidebar } from './Sidebar';

const items = [
  { id: 'home', icon: 'home', label: 'Inicio' },
  { id: 'users', icon: 'users', label: 'Usuarios' },
] as const;

function Harness({ onSelect = vi.fn() }: { onSelect?: (id: string) => void }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button onClick={() => setOpen(true)}>open</button>
      <Sidebar items={[...items]} activeId="home" onSelect={onSelect} open={open} onClose={() => setOpen(false)} />
    </>
  );
}

const scrim = () => document.querySelector('[aria-hidden="true"].scrim, div[aria-hidden="true"]') as HTMLElement;

describe('Sidebar', () => {
  it('marks the active item with aria-current', () => {
    render(<Harness />);
    expect(screen.getByRole('button', { name: 'Inicio' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('button', { name: 'Usuarios' })).not.toHaveAttribute('aria-current');
  });

  it('drawer opens, and closes on scrim click', async () => {
    const user = userEvent.setup();
    render(<Harness />);
    expect(scrim().className).not.toContain('scrimOpen');
    expect(screen.getByRole('complementary').className).not.toContain('open');
    await user.click(screen.getByText('open'));
    expect(scrim().className).toContain('scrimOpen');
    expect(screen.getByRole('complementary').className).toContain('open');
    await user.click(scrim());
    expect(scrim().className).not.toContain('scrimOpen');
  });

  it('selecting an item notifies and closes the drawer', async () => {
    const user = userEvent.setup();
    const onSelect = vi.fn();
    render(<Harness onSelect={onSelect} />);
    await user.click(screen.getByText('open'));
    await user.click(screen.getByRole('button', { name: 'Usuarios' }));
    expect(onSelect).toHaveBeenCalledWith('users');
    expect(screen.getByRole('complementary').className).not.toContain('open');
  });
});
