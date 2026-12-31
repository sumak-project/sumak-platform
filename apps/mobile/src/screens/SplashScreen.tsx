import React, { useEffect, useRef } from 'react';
import { Animated, Easing, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { log } from '../api/log';
import { Logo } from '../components/atoms/Logo';
import { Typography } from '../components/atoms/Typography';
import { FooterLogos } from '../components/molecules/FooterLogos';
import { useI18n } from '../i18n/I18nContext';
import { translate } from '../i18n/translate';
import { useTheme } from '../preferences/PreferencesContext';
import { entrySize, radius, space } from '../theme/tokens';
import { SPLASH_MS } from './entry';

/** Reference splash: navy screen, logo card, title, tagline (Kichwa line under the Spanish one) and a progress bar. */
export function SplashScreen({ onDone }: { onDone: () => void }) {
  const { colors } = useTheme();
  const { t, language } = useI18n();
  const progress = useRef(new Animated.Value(0)).current;

  useEffect(() => {
    log('DEBUG', { operation: 'splash_show', message: 'Splash shown' });
    Animated.timing(progress, { toValue: 1, duration: SPLASH_MS, easing: Easing.linear, useNativeDriver: false }).start();
    const timer = setTimeout(onDone, SPLASH_MS);
    return () => clearTimeout(timer);
  }, [onDone, progress]);

  return (
    <SafeAreaView style={{ flex: 1, backgroundColor: colors.splash }}>
      <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center', gap: space[5], paddingHorizontal: space[5] }}>
        <Logo size={entrySize.splashLogo} frame="card" />
        <Typography variant="splash" align="center" style={{ color: colors.onSplash }} accessibilityRole="header">{t('entry_splash_title')}</Typography>
        <View style={{ alignItems: 'center', gap: space[2] }}>
          <Typography variant="display" align="center" style={{ color: colors.onSplash, fontWeight: '400' }}>{t('entry_splash_tagline')}</Typography>
          {language === 'es' && (
            <Typography variant="subtitle" align="center" style={{ color: colors.onSplashSoft }}>{translate('ki', 'entry_splash_tagline')}</Typography>
          )}
        </View>
        <View style={{ width: entrySize.splashBar, height: entrySize.splashBarHeight, borderRadius: radius.pill, backgroundColor: colors.splashTrack, overflow: 'hidden' }}>
          <Animated.View
            style={{
              height: entrySize.splashBarHeight,
              backgroundColor: colors.onSplash,
              width: progress.interpolate({ inputRange: [0, 1], outputRange: [0, entrySize.splashBar] }),
            }}
          />
        </View>
      </View>
      <FooterLogos onSplash label={t('entry_splash_project')} caption={t('entry_splash_partners')} />
    </SafeAreaView>
  );
}
