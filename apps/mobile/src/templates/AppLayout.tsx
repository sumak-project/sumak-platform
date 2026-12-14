import React from 'react';
import { ScrollView, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { Watermark } from '../components/atoms/Logo';
import { Topbar } from '../components/organisms/Topbar';
import { useTheme } from '../preferences/PreferencesContext';
import { contentMax, space } from '../theme/tokens';

interface AppLayoutProps {
  title: string;
  onSettings: () => void;
  onLogout: () => void;
  children: React.ReactNode;
}

/** Signed-in frame: top bar and scrolling content over the logo watermark. */
export function AppLayout({ title, onSettings, onLogout, children }: AppLayoutProps) {
  const { colors } = useTheme();
  return (
    <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.bg }}>
      <Topbar title={title} onSettings={onSettings} onLogout={onLogout} />
      <View style={{ flex: 1 }}>
        <Watermark />
        <ScrollView contentContainerStyle={{ padding: space[4], gap: space[4], maxWidth: contentMax, width: '100%', alignSelf: 'center' }}>
          {children}
        </ScrollView>
      </View>
    </SafeAreaView>
  );
}
