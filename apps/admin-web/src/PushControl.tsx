import { useEffect, useRef, useState } from 'react';
import type { Translator } from './App';
import { enablePush, listenForeground, pushState, type PushMessage, type PushState } from './push';
import type { FirebaseWebConfig } from './runtimeConfig';

interface PushControlProps {
  t: Translator;
  firebase: FirebaseWebConfig | null;
  accessToken: string;
}

/** Explicit opt-in for browser push plus the in-app toast for messages received in the foreground. */
export function PushControl({ t, firebase, accessToken }: PushControlProps) {
  const [state, setState] = useState<PushState>(() => pushState(firebase));
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const [reason, setReason] = useState('');
  const [toast, setToast] = useState<PushMessage | null>(null);
  const timer = useRef<ReturnType<typeof setTimeout>>();
  const resumed = useRef(false);

  useEffect(
    () =>
      listenForeground((message) => {
        setToast(message);
        clearTimeout(timer.current);
        timer.current = setTimeout(() => setToast(null), 8000);
      }),
    [],
  );

  // Logout revokes this browser's device; once the permission was granted, sign-in registers it again
  // without a prompt (no click needed). Failures stay silent: the button remains available.
  useEffect(() => {
    if (!firebase || resumed.current || state !== 'available' || Notification.permission !== 'granted') return;
    resumed.current = true;
    enablePush(firebase, accessToken)
      .then(setState)
      .catch(() => undefined);
  }, [firebase, state, accessToken]);

  const enable = async () => {
    if (!firebase) return;
    setBusy(true);
    setFailed(false);
    try {
      setState(await enablePush(firebase, accessToken));
    } catch (failure) {
      // Only the error code/name (never the token or the message body) to make failures diagnosable.
      const code = (failure as { code?: string; name?: string })?.code ?? (failure as Error)?.name ?? 'unknown';
      setReason(String(code).slice(0, 80));
      setFailed(true);
    } finally {
      setBusy(false);
    }
  };

  return (
    <>
      {state === 'available' && (
        <button type="button" className="secondary push-enable" disabled={busy} onClick={enable}>
          {t('push_enable')}
        </button>
      )}
      {state === 'enabled' && (
        <p className="chip chip-linked" role="status">
          {t('push_enabled')}
        </p>
      )}
      {state === 'blocked' && <p className="notice">{t('push_blocked')}</p>}
      {failed && (
        <p className="error" role="alert">
          {t('push_error')}
          {reason && <small> ({reason})</small>}
        </p>
      )}
      {toast && (
        <div className="toast" role="status" onClick={() => setToast(null)}>
          <strong>{toast.title}</strong>
          {toast.body && <span>{toast.body}</span>}
        </div>
      )}
    </>
  );
}
