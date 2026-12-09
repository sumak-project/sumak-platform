import React from 'react';
import { View, Image, StyleSheet, Text } from 'react-native';
import { Typography } from '../atoms/Typography';
import { useLanguage } from '../../i18n/LanguageContext';
import { colors } from '../../theme/colors';

export const FooterLogos = () => {
  const { t } = useLanguage();

  return (
    <View style={styles.container}>
      <Typography variant="caption" color={colors.textSecondary} align="center" style={styles.text}>
        {t('footer_initiative')}
      </Typography>
      <View style={styles.logosContainer}>
        <Image
          source={require('../../../assets/logo_uce.jpeg')}
          style={styles.logoUce}
          resizeMode="contain"
        />
        <Image
          source={require('../../../assets/logoPedroMoncayo.jpeg')}
          style={styles.logoPm}
          resizeMode="contain"
        />
      </View>
    </View>
  );
};

const styles = StyleSheet.create({
  container: {
    alignItems: 'center',
    paddingVertical: 20,
  },
  text: {
    fontSize: 10,
    letterSpacing: 1,
    marginBottom: 10,
    fontWeight: '600',
  },
  logosContainer: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 20,
  },
  logoUce: {
    width: 50,
    height: 50,
  },
  logoPm: {
    width: 60,
    height: 40,
  },
});
