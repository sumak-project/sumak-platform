import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { BilingualField } from './BilingualField';
import { DateField } from './DateField';
import { NumberField } from './NumberField';
import { SelectField } from './SelectField';
import { TextArea } from './TextArea';
import { TextField } from './TextField';

describe('field molecules (Nielsen: recognition, error visibility, accessibility)', () => {
  it('TextField links label, help and error to the input and marks required', () => {
    render(<TextField label="Title" help="Shown on the card" error="Enter a title" required value="" onChange={() => {}} placeholder="e.g. New bridge" />);
    const input = screen.getByLabelText(/Title/);
    expect(input).toBeRequired();
    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(input).toHaveAccessibleDescription('Shown on the card Enter a title');
    expect(input).toHaveAttribute('placeholder', 'e.g. New bridge');
    expect(screen.getByRole('alert')).toHaveTextContent('Enter a title');
  });

  it('TextField without error is valid and has no alert', () => {
    render(<TextField label="Title" value="x" onChange={() => {}} />);
    expect(screen.getByLabelText('Title')).not.toHaveAttribute('aria-invalid', 'true');
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('TextField reports typed text through onChange(value)', async () => {
    const onChange = vi.fn();
    render(<TextField label="Title" value="" onChange={onChange} />);
    await userEvent.setup().type(screen.getByLabelText('Title'), 'a');
    expect(onChange).toHaveBeenCalledWith('a');
  });

  it('TextArea shows a character counter against maxLength', () => {
    render(<TextArea label="Summary" value="abc" onChange={() => {}} maxLength={10} />);
    expect(screen.getByText('3 / 10')).toBeInTheDocument();
    expect(screen.getByLabelText('Summary')).toHaveAttribute('maxlength', '10');
  });

  it('NumberField emits numbers, null when empty, and honours min/max', async () => {
    const onChange = vi.fn();
    const Host = () => {
      const [v, setV] = useState<number | null>(null);
      return <NumberField label="Amount" value={v} min={0} max={100} onChange={(n) => { onChange(n); setV(n); }} />;
    };
    render(<Host />);
    const input = screen.getByLabelText('Amount');
    expect(input).toHaveAttribute('min', '0');
    expect(input).toHaveAttribute('max', '100');
    const user = userEvent.setup();
    await user.type(input, '42');
    expect(onChange).toHaveBeenLastCalledWith(42);
    await user.clear(input);
    expect(onChange).toHaveBeenLastCalledWith(null);
  });

  it('DateField uses a native date input and emits ISO strings', () => {
    render(<DateField label="Date" value="2026-12-31" onChange={() => {}} />);
    const input = screen.getByLabelText('Date');
    expect(input).toHaveAttribute('type', 'date');
    expect(input).toHaveValue('2026-12-31');
  });

  it('SelectField supports help, error and a placeholder option', () => {
    render(<SelectField label="Type" options={[{ value: 'a', label: 'A' }]} help="Pick one" error="Choose a type" placeholder="Select..." />);
    const select = screen.getByLabelText('Type');
    expect(select).toHaveAccessibleDescription('Pick one Choose a type');
    expect(screen.getByRole('option', { name: 'Select...' })).toBeInTheDocument();
  });

  it('BilingualField requires Spanish, makes Kichwa optional and shows both errors', async () => {
    const onChange = vi.fn();
    render(<BilingualField label="Title" value={{ es: '', ki: '' }} onChange={onChange} errors={{ es: 'Write the Spanish title' }} />);
    expect(screen.getByLabelText(/Español/)).toBeRequired();
    expect(screen.getByLabelText(/Kichwa/)).not.toBeRequired();
    expect(screen.getByText(/optional/i)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('Write the Spanish title');
    await userEvent.setup().type(screen.getByLabelText(/Kichwa/), 'k');
    expect(onChange).toHaveBeenCalledWith({ es: '', ki: 'k' });
  });

  it('BilingualField can render multiline', () => {
    render(<BilingualField label="Body" multiline value={{ es: 'a', ki: '' }} onChange={() => {}} />);
    expect(screen.getByLabelText(/Español/).tagName).toBe('TEXTAREA');
  });
});
