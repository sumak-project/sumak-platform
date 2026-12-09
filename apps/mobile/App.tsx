import React, { useEffect, useState } from 'react';
import { StatusBar } from 'expo-status-bar';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { AdminIdentity } from './src/api/session';
import { API_BASE_URL } from './src/api/config';
import { startPush, stopPush } from './src/push/push';
import { LanguageProvider } from './src/i18n/LanguageContext';
import { IdentityScreen } from './src/screens/IdentityScreen';
import { LoginScreen } from './src/screens/LoginScreen';

export default function App() {
  const [session, setSession] = useState<{
    username: string;
    identity: AdminIdentity;
    accessToken: string;
  } | null>(null);

  // The access token stays in memory only; push registration follows each sign-in.
  const accessToken = session?.accessToken;
  useEffect(() => {
    if (!accessToken) return;
    let stop: () => void = () => undefined;
    let active = true;
    void startPush(API_BASE_URL, accessToken).then((stopper) => {
      if (active) stop = stopper;
      else stopper();
    });
    return () => {
      active = false;
      stop();
    };
  }, [accessToken]);

  const logout = () => {
    const current = session;
    setSession(null);
    if (current) void stopPush(API_BASE_URL, current.accessToken);
  };

  return (
    <SafeAreaProvider>
      <LanguageProvider>
        <StatusBar style="dark" />
        {session ? (
          <IdentityScreen username={session.username} identity={session.identity} onLogout={logout} />
        ) : (
          <LoginScreen onSignedIn={(username, result) => setSession({ username, ...result })} />
        )}
      </LanguageProvider>
    </SafeAreaProvider>
  );
}
