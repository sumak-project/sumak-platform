import { useCallback, useEffect, useRef, useState } from 'react';
import {
  AuthFailure,
  beginLogin,
  clearStored,
  completeLogin,
  hasStoredSession,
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
import { revokePush } from './push';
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
}

let bootstrap: Promise<Boot> | null = null;

function boot(): Promise<Boot> {
  bootstrap ??= (async () => {
    const cfg = await resolveConfig();
    const callback = takeCallback();
    try {
      if (callback && 'code' in callback) {
        clearRedirectAttempt();
        return { cfg, tokens: await completeLogin(cfg, callback.code, callback.state), error: null };
      }
      if (callback) {
        const error = callback.cancelled ? ('error_session_cancelled' as const) : ('error_unexpected' as const);
        return { cfg, tokens: null, error };
      }
      const tokens = hasStoredSession() ? await refreshTokens(cfg) : null;
      if (tokens) clearRedirectAttempt();
      return { cfg, tokens, error: null };
    } catch (failure) {
      return {
        cfg,
        tokens: null,
        error: failure instanceof AuthFailure ? failure.code : 'error_unexpected',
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

  // No session: go straight to Keycloak, also after a logout (Keycloak shows its own login page).
  // Never after an error or a redirect that just happened (those show a message with a retry link),
  // so there is no redirect loop.
  const needsLogin = !booting && cfg !== null && session === null;
  const mayRedirect = needsLogin && !error && !recentAttempt;
  useEffect(() => {
    if (!mayRedirect || !cfg) return;
    markRedirectAttempt();
    void beginLogin(cfg).catch(() => setError('error_unexpected'));
  }, [mayRedirect, cfg]);

  const signedIn = session !== null;
  const message: TranslationKey | null = error ?? (needsLogin && !mayRedirect ? 'error_unexpected' : null);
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
          firebase={cfg.firebase}
          onLogout={() => void revokePush(session.tokens.accessToken).finally(() => logout(cfg))}
        />
      ) : (
        <section className="card" role="alert">
          <p className="error">{message ? t(message) : ''}</p>
          <button type="button" className="primary" onClick={retry}>
            {t('login_retry')}
          </button>
        </section>
      )}
    </main>
  );
}
