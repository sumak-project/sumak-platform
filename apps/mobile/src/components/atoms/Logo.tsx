import React from 'react';
import { Image, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { entrySize, radius, space } from '../../theme/tokens';

const LOGO = require('../../../assets/logoSumak.jpeg');

/** The logo file has a white background: on dark themes it sits on a light rounded tile. */
export function Logo({ size = 96, frame }: { size?: number; frame?: 'circle' | 'card' }) {
  const { colors } = useTheme();
  if (frame) {
    // Reference design: the logo inside a white circle (login) or rounded card (splash).
    const card = frame === 'card';
    const box = size + space[5];
    return (
      <View
        style={{
          width: box,
          height: box,
          borderRadius: card ? entrySize.splashLogoRadius : radius.pill,
          backgroundColor: card ? colors.onSplash : colors.surface,
          alignItems: 'center',
          justifyContent: 'center',
          overflow: 'hidden',
          shadowColor: colors.shadow,
          shadowOpacity: 0.12,
          shadowRadius: space[3],
          elevation: 3,
        }}
      >
        <Image source={LOGO} style={{ width: size, height: size }} resizeMode="contain" accessibilityIgnoresInvertColors />
      </View>
    );
  }
  return (
    <View style={{ backgroundColor: colors.logoTile, borderRadius: radius.lg, padding: colors.logoTile === 'transparent' ? 0 : space[2] }}>
      <Image source={LOGO} style={{ width: size, height: size }} resizeMode="contain" accessibilityIgnoresInvertColors />
    </View>
  );
}

/** Large faint logo behind the content (decorative). */
export function Watermark() {
  const { colors } = useTheme();
  return (
    <View pointerEvents="none" style={{ position: 'absolute', right: -40, bottom: 90, opacity: colors.watermark }}>
      <Image source={LOGO} style={{ width: 280, height: 280 }} resizeMode="contain" accessibilityIgnoresInvertColors />
    </View>
  );
}
