import React, { useEffect, useState } from 'react';
import { StatusBar } from 'expo-status-bar';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { API_BASE_URL } from './src/api/config';
import type { AdminIdentity } from './src/api/session';
import { PreferencesProvider, usePreferences } from './src/preferences/PreferencesContext';
import { startPush, stopPush } from './src/push/push';
import { LoginScreen } from './src/screens/LoginScreen';
import { MainScreen } from './src/screens/MainScreen';

function Root() {
  const { mode } = usePreferences();
  const [session, setSession] = useState<{ username: string; identity: AdminIdentity; accessToken: string } | null>(null);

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
    <>
      <StatusBar style={mode === 'dark' ? 'light' : 'dark'} />
      {session ? (
        <MainScreen username={session.username} identity={session.identity} accessToken={session.accessToken} onLogout={logout} />
      ) : (
        <LoginScreen onSignedIn={(username, result) => setSession({ username, ...result })} />
      )}
    </>
  );
}

export default function App() {
  return (
    <SafeAreaProvider>
      <PreferencesProvider>
        <Root />
      </PreferencesProvider>
    </SafeAreaProvider>
  );
}
