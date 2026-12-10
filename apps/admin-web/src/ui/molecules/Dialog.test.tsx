import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { Dialog } from './Dialog';

const body = (onDismiss?: () => void) => (
  <Dialog titleId="t" bodyId="b" onDismiss={onDismiss}>
    <h2 id="t">Title</h2>
    <p id="b">Body</p>
  </Dialog>
);

describe('Dialog', () => {
  it('exposes modal dialog semantics', () => {
    render(body());
    const dialog = screen.getByRole('dialog', { name: 'Title' });
    expect(dialog).toHaveAttribute('aria-modal', 'true');
    expect(dialog).toHaveAccessibleDescription('Body');
  });

  it('dismisses on Escape and on backdrop click, not on inner click', async () => {
    const user = userEvent.setup();
    const onDismiss = vi.fn();
    render(body(onDismiss));
    await user.click(screen.getByText('Body'));
    expect(onDismiss).not.toHaveBeenCalled();
    await user.keyboard('{Escape}');
    expect(onDismiss).toHaveBeenCalledTimes(1);
    await user.click(screen.getByRole('dialog').parentElement!);
    expect(onDismiss).toHaveBeenCalledTimes(2);
  });

  it('is not dismissible without onDismiss', async () => {
    const user = userEvent.setup();
    render(body());
    await user.keyboard('{Escape}');
    await user.click(screen.getByRole('dialog').parentElement!);
    expect(screen.getByRole('dialog')).toBeInTheDocument();
  });
});
