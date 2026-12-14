import React from 'react';
import { Modal, Pressable, ScrollView, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useTheme } from '../../preferences/PreferencesContext';
import { radius, space, contentMax } from '../../theme/tokens';

/** Bottom sheet: the mobile counterpart of the web Dialog. Tapping the backdrop dismisses it. */
export function Sheet({ children, onDismiss }: { children: React.ReactNode; onDismiss?: () => void }) {
  const { colors } = useTheme();
  return (
    <Modal transparent animationType="slide" onRequestClose={onDismiss} statusBarTranslucent>
      <Pressable style={{ flex: 1, backgroundColor: colors.overlay }} onPress={onDismiss} accessibilityElementsHidden />
      <SafeAreaView
        edges={['bottom']}
        style={{
          backgroundColor: colors.surface,
          borderTopLeftRadius: radius.lg,
          borderTopRightRadius: radius.lg,
          maxHeight: '85%',
        }}
      >
        <ScrollView contentContainerStyle={{ padding: space[5], gap: space[4], maxWidth: contentMax, alignSelf: 'center', width: '100%' }}>
          {children}
        </ScrollView>
      </SafeAreaView>
    </Modal>
  );
}
export const SheetSpacer = () => <View style={{ height: space[2] }} />;
