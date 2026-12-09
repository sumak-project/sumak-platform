import React, { useState } from 'react';
import { Pressable, TextInput, View, type TextInputProps } from 'react-native';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface InputFieldProps extends TextInputProps {
  label: string;
  icon?: IconName;
  isPassword?: boolean;
}

export function InputField({ label, icon, isPassword, ...props }: InputFieldProps) {
  const { colors, fs } = useTheme();
  const { t } = useI18n();
  const [hidden, setHidden] = useState(Boolean(isPassword));
  return (
    <View style={{ gap: space[1] }}>
      <Typography variant="label" tone="muted">{label}</Typography>
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          minHeight: controlHeight,
          backgroundColor: colors.surfaceSunken,
          borderColor: colors.border,
          borderWidth: 1,
          borderRadius: radius.md,
          paddingHorizontal: space[3],
          gap: space[2],
        }}
      >
        {icon && <Icon name={icon} color={colors.textMuted} />}
        <TextInput
          accessibilityLabel={label}
          secureTextEntry={hidden}
          placeholderTextColor={colors.textMuted}
          style={{ flex: 1, color: colors.text, fontSize: fs('md'), paddingVertical: space[2] }}
          {...props}
        />
        {isPassword && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t(hidden ? 'login_show_password' : 'login_hide_password')}
            onPress={() => setHidden(!hidden)}
            hitSlop={space[2]}
          >
            <Icon name={hidden ? 'eyeOff' : 'eye'} color={hidden ? colors.textMuted : colors.primary} />
          </Pressable>
        )}
      </View>
    </View>
  );
}
