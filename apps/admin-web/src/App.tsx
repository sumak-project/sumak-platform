import { useCallback, useEffect, useRef, useState } from 'react';
import {
  AuthFailure,
  beginLogin,
  clearStored,
  completeLogin,
  hasStoredSession,
  consumeLoggedOut,
  logout,
  markRedirectAttempt,
  recentRedirectAttempt,
  clearRedirectAttempt,
  refreshTokens,
  takeCallback,
  type Tokens,
} from './auth';
import { translate, type Language, type TranslationKey } from './i18n';
import { resolveConfig, type RuntimeConfig } from './runtimeConfig';
import { loadIdentity, SignInFailure, usernameFromToken, type AdminIdentity } from './session';
import { Shell } from './Shell';

export type Translator = (key: TranslationKey) => string;

interface Session {
  tokens: Tokens;
  identity: AdminIdentity;
}

// The authorization code is single use: React StrictMode runs effects twice in development.
interface Boot {
  cfg: RuntimeConfig;
  tokens: Tokens | null;
  error: TranslationKey | null;
  /** True when the user just logged out: the app waits for an explicit sign-in. */
  loggedOut: boolean;
}

let bootstrap: Promise<Boot> | null = null;

function boot(): Promise<Boot> {
  bootstrap ??= (async () => {
    const cfg = await resolveConfig();
    const loggedOut = consumeLoggedOut();
    const callback = takeCallback();
    try {
      if (callback && 'code' in callback) {
        clearRedirectAttempt();
        return { cfg, tokens: await completeLogin(cfg, callback.code, callback.state), error: null, loggedOut };
      }
      if (callback) return { cfg, tokens: null, error: 'error_unexpected' as const, loggedOut };
      const tokens = hasStoredSession() ? await refreshTokens(cfg) : null;
      if (tokens) clearRedirectAttempt();
      return { cfg, tokens, error: null, loggedOut };
    } catch (failure) {
      return {
        cfg,
        tokens: null,
        error: failure instanceof AuthFailure ? failure.code : 'error_unexpected',
        loggedOut,
      };
    }
  })();
  return bootstrap;
}

export function App() {
  const [language, setLanguage] = useState<Language>('es');
  const [cfg, setCfg] = useState<RuntimeConfig | null>(null);
  const [session, setSession] = useState<Session | null>(null);
  const [booting, setBooting] = useState(true);
  const [loggedOut, setLoggedOut] = useState(false);
  // Read once at mount: marking a new attempt must not flip the decision on re-render.
  const [recentAttempt] = useState(recentRedirectAttempt);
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
      setLoggedOut(result.loggedOut);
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

  // No session: go straight to Keycloak. Never after an error, a logout or a redirect that just
  // happened (those show a message with a retry link), so there is no redirect loop.
  const needsLogin = !booting && cfg !== null && session === null;
  const mayRedirect = needsLogin && !error && !loggedOut && !recentAttempt;
  useEffect(() => {
    if (!mayRedirect || !cfg) return;
    markRedirectAttempt();
    void beginLogin(cfg).catch(() => setError('error_unexpected'));
  }, [mayRedirect, cfg]);

  const signedIn = session !== null;
  const message: TranslationKey | null = error ?? (loggedOut ? 'logged_out' : needsLogin && !mayRedirect ? 'error_unexpected' : null);
  const retry = () => {
    clearRedirectAttempt();
    if (cfg) void beginLogin(cfg).catch(() => setError('error_unexpected'));
  };
  return (
    <main className="screen">
      {signedIn && (
        <button
          type="button"
          className="language"
          onClick={() => setLanguage(language === 'es' ? 'ki' : 'es')}
        >
          {language === 'es' ? 'ES / Kichwa' : 'Kichwa / ES'}
        </button>
      )}
      <img className={signedIn ? 'logo logo-small' : 'logo'} src="/brand/logo_SUMAK.jpeg" alt="SUMAK" />
      {booting || (needsLogin && mayRedirect && !message) ? (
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
        <section className="card" role="alert">
          <p className={error || !loggedOut ? 'error' : 'notice'}>{message ? t(message) : ''}</p>
          <button type="button" className="primary" onClick={retry}>
            {t('login_retry')}
          </button>
        </section>
      )}
    </main>
  );
}
