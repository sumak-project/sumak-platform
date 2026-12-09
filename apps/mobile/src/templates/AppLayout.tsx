import React from 'react';
import { ScrollView, View } from 'react-native';
import { Watermark } from '../components/atoms/Logo';
import { BottomNav } from '../components/organisms/BottomNav';
import { Topbar } from '../components/organisms/Topbar';
import { useTheme } from '../preferences/PreferencesContext';
import type { Section } from '../sections/sections';
import { contentMax, space } from '../theme/tokens';

interface AppLayoutProps {
  title: string;
  sections: Section[];
  active: string;
  onSelect: (id: string) => void;
  onSettings: () => void;
  onLogout: () => void;
  children: React.ReactNode;
}

/** Signed-in frame: top bar, scrolling content over the logo watermark, bottom navigation. */
export function AppLayout({ title, sections, active, onSelect, onSettings, onLogout, children }: AppLayoutProps) {
  const { colors } = useTheme();
  return (
    <View style={{ flex: 1, backgroundColor: colors.bg }}>
      <Topbar title={title} onSettings={onSettings} onLogout={onLogout} />
      <View style={{ flex: 1 }}>
        <Watermark />
        <ScrollView contentContainerStyle={{ padding: space[4], gap: space[4], maxWidth: contentMax, width: '100%', alignSelf: 'center' }}>
          {children}
        </ScrollView>
      </View>
      <BottomNav sections={sections} active={active} onSelect={onSelect} />
    </View>
  );
}
