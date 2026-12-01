import React from 'react';
import { TouchableOpacity, Text, StyleSheet, ActivityIndicator, TouchableOpacityProps, View } from 'react-native';
import { colors } from '../../theme/colors';
import { spacing } from '../../theme/spacing';

interface ButtonProps extends TouchableOpacityProps {
  title: string;
  subtitle?: string;
  variant?: 'primary' | 'secondary' | 'text' | 'success' | 'outline';
  loading?: boolean;
  textStyle?: any;
}

export const Button: React.FC<ButtonProps> = ({
  title,
  variant = 'primary',
  loading = false,
  style,
  disabled,
  textStyle,
  ...props
}) => {
  const getBackgroundColor = () => {
    if (variant === 'text' || variant === 'outline') return 'transparent';
    if (variant === 'secondary') return colors.buttonGray;
    if (variant === 'success') return colors.success;
    return colors.secondary;
  };

  const getTextColor = () => {
    if (variant === 'text') return colors.link;
    if (variant === 'outline') return colors.primary;
    return colors.white;
  };

  return (
    <TouchableOpacity
      style={[
        styles.button,
        { backgroundColor: getBackgroundColor() },
        variant === 'outline' && { borderWidth: 1, borderColor: colors.primary },
        disabled && styles.disabled,
        style,
      ]}
      disabled={disabled || loading}
      {...props}
    >
      {loading ? (
        <ActivityIndicator color={getTextColor()} />
      ) : (
        <View style={styles.contentContainer}>
          <Text style={[styles.text, { color: getTextColor() }, variant === 'text' && styles.textLink, textStyle]}>
            {title}
          </Text>
          {props.subtitle && (
            <Text style={[styles.subtitle, { color: getTextColor() }]}>
              {props.subtitle}
            </Text>
          )}
        </View>
      )}
    </TouchableOpacity>
  );
};

const styles = StyleSheet.create({
  button: {
    height: 48,
    borderRadius: 8,
    justifyContent: 'center',
    alignItems: 'center',
    paddingHorizontal: spacing.m,
    marginVertical: spacing.s,
  },
  text: {
    fontSize: 16,
    fontWeight: 'bold',
  },
  textLink: {
    fontWeight: '500',
    textDecorationLine: 'underline',
  },
  contentContainer: {
    alignItems: 'center',
    justifyContent: 'center',
  },
  subtitle: {
    fontSize: 10,
    marginTop: 2,
    opacity: 0.8,
  },
  disabled: {
    opacity: 0.6,
  },
});
