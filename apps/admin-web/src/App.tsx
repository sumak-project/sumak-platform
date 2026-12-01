import { useState } from 'react';
import sumakLogo from './assets/logoSumak.jpeg';
import { IdentityScreen } from './IdentityScreen';
import { translate, type Language, type TranslationKey } from './i18n';
import { LoginScreen } from './LoginScreen';
import type { AdminIdentity } from './session';

export type Translator = (key: TranslationKey) => string;

export function App() {
  const [language, setLanguage] = useState<Language>('es');
  // Memory only: reloading the page signs the user out.
  const [session, setSession] = useState<{ username: string; identity: AdminIdentity } | null>(null);
  const t: Translator = (key) => translate(language, key);

  return (
    <main className="screen">
      {!session && (
        <button
          type="button"
          className="language"
          onClick={() => setLanguage(language === 'es' ? 'ki' : 'es')}
        >
          {language === 'es' ? 'ES / Kichwa' : 'Kichwa / ES'}
        </button>
      )}
      <img className={session ? 'logo logo-small' : 'logo'} src={sumakLogo} alt="SUMAK" />
      {session ? (
        <IdentityScreen t={t} {...session} onLogout={() => setSession(null)} />
      ) : (
        <LoginScreen t={t} onSignedIn={(username, identity) => setSession({ username, identity })} />
      )}
    </main>
  );
}
