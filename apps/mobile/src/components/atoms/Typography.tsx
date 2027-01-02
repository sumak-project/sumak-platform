import React from 'react';
import { Text, type TextProps } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { weight as weights, type FontSize } from '../../theme/tokens';

export type TextTone = 'text' | 'muted' | 'primary' | 'danger' | 'success' | 'onPrimary';
type Variant = 'splash' | 'hero' | 'display' | 'title' | 'heading' | 'subtitle' | 'body' | 'caption' | 'label';

const VARIANTS: Record<Variant, { size: FontSize; weight: keyof typeof weights; upper?: boolean }> = {
  splash: { size: '4xl', weight: 'bold' },
  hero: { size: '3xl', weight: 'bold' },
  display: { size: '2xl', weight: 'semibold' },
  title: { size: 'xl', weight: 'semibold' },
  heading: { size: 'lg', weight: 'semibold' },
  subtitle: { size: 'md', weight: 'regular' },
  body: { size: 'md', weight: 'regular' },
  caption: { size: 'sm', weight: 'regular' },
  label: { size: 'xs', weight: 'semibold', upper: true },
};

interface TypographyProps extends TextProps {
  variant?: Variant;
  tone?: TextTone;
  align?: 'left' | 'center' | 'right';
  /** Identifiers (account id, action code) use the monospace face. */
  code?: boolean;
}

export function Typography({ variant = 'body', tone = 'text', align, code, style, ...props }: TypographyProps) {
  const { colors, fs } = useTheme();
  const spec = VARIANTS[variant];
  const color = {
    text: colors.text,
    muted: colors.textMuted,
    primary: colors.primary,
    danger: colors.dangerText,
    success: colors.successText,
    onPrimary: colors.onPrimary,
  }[tone];
  return (
    <Text
      style={[
        {
          color,
          fontSize: fs(spec.size),
          fontWeight: weights[spec.weight],
          textAlign: align,
          textTransform: spec.upper ? 'uppercase' : undefined,
          letterSpacing: spec.upper ? 0.6 : undefined,
          fontFamily: code ? 'monospace' : undefined,
        },
        style,
      ]}
      {...props}
    />
  );
}
