import { useCallback, useEffect, useRef, useState } from 'react';
import sumakLogo from './assets/logoSumak.jpeg';
import {
  AuthFailure,
  beginLogin,
  clearStored,
  completeLogin,
  hasStoredSession,
  logout,
  refreshTokens,
  takeCallback,
  type Tokens,
} from './auth';
import { translate, type Language, type TranslationKey } from './i18n';
import { LoginScreen } from './LoginScreen';
import { resolveConfig, type RuntimeConfig } from './runtimeConfig';
import { loadIdentity, SignInFailure, usernameFromToken, type AdminIdentity } from './session';
import { Shell } from './Shell';

export type Translator = (key: TranslationKey) => string;

interface Session {
  tokens: Tokens;
  identity: AdminIdentity;
}

// The authorization code is single use: React StrictMode runs effects twice in development.
let bootstrap: Promise<{ cfg: RuntimeConfig; tokens: Tokens | null; error: TranslationKey | null }> | null = null;

function boot() {
  bootstrap ??= (async () => {
    const cfg = await resolveConfig();
    const callback = takeCallback();
    try {
      if (callback && 'code' in callback) {
        return { cfg, tokens: await completeLogin(cfg, callback.code, callback.state), error: null };
      }
      const error: TranslationKey | null = callback ? 'error_unexpected' : null;
      return { cfg, tokens: hasStoredSession() ? await refreshTokens(cfg) : null, error };
    } catch (failure) {
      return { cfg, tokens: null, error: failure instanceof AuthFailure ? failure.code : 'error_unexpected' };
    }
  })();
  return bootstrap;
}

export function App() {
  const [language, setLanguage] = useState<Language>('es');
  const [cfg, setCfg] = useState<RuntimeConfig | null>(null);
  const [session, setSession] = useState<Session | null>(null);
  const [booting, setBooting] = useState(true);
  const [error, setError] = useState<TranslationKey | null>(null);
  const cfgRef = useRef<RuntimeConfig | null>(null);
  const t: Translator = (key) => translate(language, key);

  const startSession = useCallback(async (tokens: Tokens) => {
    try {
      setSession({ tokens, identity: await loadIdentity(tokens.accessToken) });
    } catch (failure) {
      clearStored();
      setError(failure instanceof SignInFailure ? failure.code : 'error_unexpected');
    }
  }, []);

  useEffect(() => {
    let active = true;
    void boot().then(async (result) => {
      cfgRef.current = result.cfg;
      if (!active) return;
      setCfg(result.cfg);
      setError(result.error);
      if (result.tokens) await startSession(result.tokens);
      if (active) setBooting(false);
    });
    return () => {
      active = false;
    };
  }, [startSession]);

  // Renew the access token shortly before it expires; an invalid session returns to the login.
  const expiresAt = session?.tokens.expiresAt;
  useEffect(() => {
    if (!expiresAt || !cfgRef.current) return;
    const timer = setTimeout(
      () => {
        void refreshTokens(cfgRef.current!)
          .then((tokens) =>
            setSession((current) => (current && tokens ? { ...current, tokens } : null)),
          )
          .catch(() => setSession(null));
      },
      Math.max(expiresAt - Date.now() - 30000, 5000),
    );
    return () => clearTimeout(timer);
  }, [expiresAt]);

  const signedIn = session !== null;
  return (
    <main className="screen">
      {!signedIn && (
        <button
          type="button"
          className="language"
          onClick={() => setLanguage(language === 'es' ? 'ki' : 'es')}
        >
          {language === 'es' ? 'ES / Kichwa' : 'Kichwa / ES'}
        </button>
      )}
      <img className={signedIn ? 'logo logo-small' : 'logo'} src={sumakLogo} alt="SUMAK" />
      {booting ? (
        <span className="spinner" role="status" aria-label={t('loading')} />
      ) : session && cfg ? (
        <Shell
          t={t}
          username={usernameFromToken(session.tokens.accessToken)}
          identity={session.identity}
          accessToken={session.tokens.accessToken}
          onLogout={() => logout(cfg)}
        />
      ) : (
        <LoginScreen t={t} error={error} onLogin={() => (cfg ? beginLogin(cfg) : Promise.resolve())} />
      )}
    </main>
  );
}
