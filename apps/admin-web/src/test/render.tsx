import { render } from '@testing-library/react';
import type { ReactElement } from 'react';
import { PreferencesProvider } from '../preferences/PreferencesContext';

export const renderWithPrefs = (ui: ReactElement) => render(<PreferencesProvider>{ui}</PreferencesProvider>);
