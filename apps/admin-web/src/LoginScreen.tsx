import { useState } from 'react';
import type { Translator } from './App';
import municipalityLogo from './assets/logoPedroMoncayo.jpeg';
import universityLogo from './assets/logo_uce.jpeg';
import type { TranslationKey } from './i18n';

interface LoginScreenProps {
  t: Translator;
  error: TranslationKey | null;
  /** Redirects to the Keycloak login page. */
  onLogin: () => Promise<void>;
}

export function LoginScreen({ t, error: initialError, onLogin }: LoginScreenProps) {
  const [error, setError] = useState<TranslationKey | null>(initialError);
  const [isLoading, setIsLoading] = useState(false);

  const start = async () => {
    setError(null);
    setIsLoading(true);
    try {
      await onLogin();
    } catch {
      setError('error_unexpected');
      setIsLoading(false);
    }
  };

  return (
    <>
      <h1>{t('login_title')}</h1>
      <p className="subtitle">{t('login_subtitle')}</p>

      <section className="card">
        {error && (
          <p className="error" role="alert">
            {t(error)}
          </p>
        )}
        <button type="button" className="primary" disabled={isLoading} aria-busy={isLoading} onClick={start}>
          {isLoading ? <span className="spinner" /> : t('login_button')}
        </button>
      </section>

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
