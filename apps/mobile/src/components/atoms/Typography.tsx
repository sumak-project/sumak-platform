import React from 'react';
import { Text, TextProps, StyleSheet } from 'react-native';
import { colors } from '../../theme/colors';

interface TypographyProps extends TextProps {
  variant?: 'h1' | 'h2' | 'subtitle' | 'body' | 'caption';
  align?: 'left' | 'center' | 'right';
  color?: string;
  weight?: 'normal' | 'bold' | '600' | '500';
}

export const Typography: React.FC<TypographyProps> = ({
  variant = 'body',
  align = 'left',
  color = colors.textMain,
  weight,
  style,
  children,
  ...props
}) => {
  return (
    <Text
      style={[
        styles[variant],
        { textAlign: align, color },
        weight && { fontWeight: weight },
        style,
      ]}
      {...props}
    >
      {children}
    </Text>
  );
};

const styles = StyleSheet.create({
  h1: {
    fontSize: 28,
    fontWeight: 'bold',
  },
  h2: {
    fontSize: 22,
    fontWeight: 'bold',
  },
  subtitle: {
    fontSize: 18,
    fontWeight: '500',
  },
  body: {
    fontSize: 14,
  },
  caption: {
    fontSize: 12,
  },
});
