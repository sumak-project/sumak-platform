import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { ConfirmDialog } from './ConfirmDialog';

const open = (extra = {}) => {
  const onConfirm = vi.fn();
  const onCancel = vi.fn();
  render(<ConfirmDialog title="Publish news?" message="Citizens will see it." confirmLabel="Publish" cancelLabel="Keep editing" onConfirm={onConfirm} onCancel={onCancel} {...extra} />);
  return { onConfirm, onCancel };
};

describe('ConfirmDialog (Nielsen: error prevention)', () => {
  it('names and describes the dialog', () => {
    open();
    const dialog = screen.getByRole('dialog', { name: 'Publish news?' });
    expect(dialog).toHaveAccessibleDescription('Citizens will see it.');
  });

  it('focuses the safe (cancel) action first', () => {
    open();
    expect(screen.getByRole('button', { name: 'Keep editing' })).toHaveFocus();
  });

  it('confirms and cancels via buttons and Escape', async () => {
    const user = userEvent.setup();
    const { onConfirm, onCancel } = open();
    await user.click(screen.getByRole('button', { name: 'Publish' }));
    expect(onConfirm).toHaveBeenCalledTimes(1);
    await user.keyboard('{Escape}');
    expect(onCancel).toHaveBeenCalledTimes(1);
  });

  it('marks destructive confirmations', () => {
    open({ destructive: true });
    expect(screen.getByRole('button', { name: 'Publish' })).toHaveAttribute('data-destructive', 'true');
  });
});
