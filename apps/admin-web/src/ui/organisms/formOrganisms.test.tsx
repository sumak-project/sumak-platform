import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { FormErrorSummary } from './FormErrorSummary';
import { Repeater } from './Repeater';
import { SaveBar } from './SaveBar';

describe('FormErrorSummary', () => {
  it('renders nothing without errors', () => {
    const { container } = render(<FormErrorSummary errors={[]} />);
    expect(container).toBeEmptyDOMElement();
  });

  it('is an alert listing links that focus the offending field', async () => {
    render(
      <>
        <FormErrorSummary errors={[{ fieldId: 'title', message: 'Enter a title' }, { fieldId: 'date', message: 'Pick a date' }]} />
        <input id="title" aria-label="t" />
        <input id="date" aria-label="d" />
      </>,
    );
    expect(screen.getByRole('alert')).toHaveTextContent('2');
    await userEvent.setup().click(screen.getByRole('link', { name: 'Pick a date' }));
    expect(screen.getByLabelText('d')).toHaveFocus();
  });
});

describe('Repeater', () => {
  const Host = ({ onChange }: { onChange?: (r: string[]) => void }) => {
    const [rows, setRows] = useState(['a', 'b', 'c']);
    return (
      <Repeater
        legend="Milestones"
        rows={rows}
        onChange={(r) => { setRows(r); onChange?.(r); }}
        newRow={() => 'new'}
        addLabel="Add milestone"
        renderRow={(row, i) => <span>{`row ${i}: ${row}`}</span>}
      />
    );
  };

  it('is a labelled group of rows', () => {
    render(<Host />);
    expect(screen.getByRole('group', { name: 'Milestones' })).toBeInTheDocument();
    expect(screen.getAllByRole('listitem')).toHaveLength(3);
  });

  it('adds, removes and reorders rows with labelled buttons', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<Host onChange={onChange} />);
    await user.click(screen.getByRole('button', { name: 'Add milestone' }));
    expect(onChange).toHaveBeenLastCalledWith(['a', 'b', 'c', 'new']);
    await user.click(screen.getAllByRole('button', { name: /Move up/ })[2]);
    expect(onChange).toHaveBeenLastCalledWith(['a', 'c', 'b', 'new']);
    await user.click(screen.getAllByRole('button', { name: /Move down/ })[0]);
    expect(onChange).toHaveBeenLastCalledWith(['c', 'a', 'b', 'new']);
    await user.click(screen.getAllByRole('button', { name: /Remove/ })[1]);
    expect(onChange).toHaveBeenLastCalledWith(['c', 'b', 'new']);
  });

  it('disables move up on the first row and move down on the last', () => {
    render(<Host />);
    expect(screen.getAllByRole('button', { name: /Move up/ })[0]).toBeDisabled();
    expect(screen.getAllByRole('button', { name: /Move down/ })[2]).toBeDisabled();
  });

  it('respects maxRows', () => {
    render(<Repeater legend="L" rows={['a']} onChange={() => {}} newRow={() => 'x'} maxRows={1} addLabel="Add" renderRow={(r) => <span>{r}</span>} />);
    expect(screen.getByRole('button', { name: 'Add' })).toBeDisabled();
  });
});

describe('SaveBar (Nielsen: visibility of system status)', () => {
  const base = { onSave: () => {}, onPublish: () => {}, onDiscard: () => {} };

  it('shows the unsaved-changes indicator when dirty', () => {
    render(<SaveBar {...base} status="idle" dirty />);
    expect(screen.getByRole('status')).toHaveTextContent(/unsaved/i);
  });

  it('shows saving, saved and error states', () => {
    const { rerender } = render(<SaveBar {...base} status="saving" dirty />);
    expect(screen.getByRole('status')).toHaveTextContent(/saving/i);
    expect(screen.getByRole('button', { name: /save draft/i })).toBeDisabled();
    rerender(<SaveBar {...base} status="saved" dirty={false} />);
    expect(screen.getByRole('status')).toHaveTextContent(/saved/i);
    rerender(<SaveBar {...base} status="error" dirty errorMessage="No connection" />);
    expect(screen.getByRole('status')).toHaveTextContent('No connection');
  });

  it('disables save and discard when nothing changed', () => {
    render(<SaveBar {...base} status="idle" dirty={false} />);
    expect(screen.getByRole('button', { name: /save draft/i })).toBeDisabled();
    expect(screen.getByRole('button', { name: /discard/i })).toBeDisabled();
  });

  it('asks for confirmation before publishing and before discarding', async () => {
    const user = userEvent.setup();
    const onPublish = vi.fn();
    const onDiscard = vi.fn();
    render(<SaveBar {...base} onPublish={onPublish} onDiscard={onDiscard} status="idle" dirty />);
    await user.click(screen.getByRole('button', { name: /^publish$/i }));
    expect(onPublish).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: /confirm publish/i }));
    expect(onPublish).toHaveBeenCalledTimes(1);
    await user.click(screen.getByRole('button', { name: /^discard changes$/i }));
    await user.click(screen.getByRole('button', { name: /confirm discard/i }));
    expect(onDiscard).toHaveBeenCalledTimes(1);
  });

  it('saves a draft without confirmation', async () => {
    const onSave = vi.fn();
    render(<SaveBar {...base} onSave={onSave} status="idle" dirty />);
    await userEvent.setup().click(screen.getByRole('button', { name: /save draft/i }));
    expect(onSave).toHaveBeenCalledTimes(1);
  });
});
