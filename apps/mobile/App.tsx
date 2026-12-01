import React, { useState } from 'react';
import { StatusBar } from 'expo-status-bar';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { AdminIdentity } from './src/api/session';
import { LanguageProvider } from './src/i18n/LanguageContext';
import { IdentityScreen } from './src/screens/IdentityScreen';
import { LoginScreen } from './src/screens/LoginScreen';

export default function App() {
  const [session, setSession] = useState<{ username: string; identity: AdminIdentity } | null>(null);

  return (
    <SafeAreaProvider>
      <LanguageProvider>
        <StatusBar style="dark" />
        {session ? (
          <IdentityScreen {...session} onLogout={() => setSession(null)} />
        ) : (
          <LoginScreen onSignedIn={(username, identity) => setSession({ username, identity })} />
        )}
      </LanguageProvider>
    </SafeAreaProvider>
  );
}
