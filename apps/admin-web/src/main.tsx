import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from './App';
import { applyPreferences, PreferencesProvider } from './preferences/PreferencesContext';
import './design/base.css';

// Theme and text size are on <html> before the first paint, so there is no flash of the wrong theme.
applyPreferences();

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <PreferencesProvider>
      <App />
    </PreferencesProvider>
  </StrictMode>,
);
