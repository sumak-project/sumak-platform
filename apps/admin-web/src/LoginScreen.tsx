import { useState, type FormEvent } from 'react';
import type { Translator } from './App';
import municipalityLogo from './assets/logoPedroMoncayo.jpeg';
import universityLogo from './assets/logo_uce.jpeg';
import type { TranslationKey } from './i18n';
import { resolveRealm } from './runtimeConfig';
import { signIn, SignInFailure, type AdminIdentity } from './session';

interface LoginScreenProps {
  t: Translator;
  onSignedIn: (username: string, identity: AdminIdentity) => void;
}

export function LoginScreen({ t, onSignedIn }: LoginScreenProps) {
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [error, setError] = useState<TranslationKey | null>(null);
  const [isLoading, setIsLoading] = useState(false);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (!username.trim() || !password) {
      setError('error_missing');
      return;
    }
    setError(null);
    setIsLoading(true);
    try {
      // Same origin: the gateway itself, or the Vite proxy in development.
      const realm = await resolveRealm();
      const identity = await signIn('', realm, username.trim(), password);
      onSignedIn(username.trim(), identity);
    } catch (failure) {
      setError(failure instanceof SignInFailure ? failure.code : 'error_unexpected');
      setIsLoading(false);
    }
  };

  return (
    <>
      <h1>{t('login_title')}</h1>
      <p className="subtitle">{t('login_subtitle')}</p>

      <form className="card" onSubmit={submit} noValidate>
        <label htmlFor="username">{t('login_username_label')}</label>
        <div className="field">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="12" cy="8" r="4" />
            <path d="M4 21c0-4 3.6-6 8-6s8 2 8 6" />
          </svg>
          <input
            id="username"
            autoComplete="username"
            autoCapitalize="none"
            spellCheck={false}
            placeholder={t('login_username_placeholder')}
            value={username}
            onChange={(e) => setUsername(e.target.value)}
          />
        </div>
        <label htmlFor="password">{t('login_password_label')}</label>
        <div className="field">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <rect x="5" y="11" width="14" height="10" rx="2" />
            <path d="M8 11V7a4 4 0 0 1 8 0v4" />
          </svg>
          <input
            id="password"
            type={showPassword ? 'text' : 'password'}
            autoComplete="current-password"
            placeholder={t('login_password_placeholder')}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
          />
          <button
            type="button"
            className="reveal"
            aria-label={t('login_password_label')}
            aria-pressed={showPassword}
            onClick={() => setShowPassword(!showPassword)}
          >
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7-10-7-10-7Z" />
              <circle cx="12" cy="12" r="3" />
              {!showPassword && <path d="M3 21 21 3" />}
            </svg>
          </button>
        </div>

        {error && (
          <p className="error" role="alert">
            {t(error)}
          </p>
        )}

        <button type="submit" className="primary" disabled={isLoading} aria-busy={isLoading}>
          {isLoading ? <span className="spinner" /> : t('login_button')}
        </button>
      </form>

      <footer>
        <span>{t('footer_initiative')}</span>
        <div>
          <img className="logo-uce" src={universityLogo} alt="Universidad Central del Ecuador" />
          <img className="logo-pm" src={municipalityLogo} alt="GAD Municipal de Pedro Moncayo" />
        </div>
      </footer>
    </>
  );
}
