import React, { useState } from 'react';
import { View, TextInput, StyleSheet, TouchableOpacity, TextInputProps } from 'react-native';
import { Ionicons } from '@expo/vector-icons';
import { Typography } from '../atoms/Typography';
import { colors } from '../../theme/colors';
import { spacing } from '../../theme/spacing';

interface InputFieldProps extends TextInputProps {
  label: string;
  iconName?: keyof typeof Ionicons.glyphMap;
  isPassword?: boolean;
}

export const InputField: React.FC<InputFieldProps> = ({
  label,
  iconName,
  isPassword,
  style,
  ...props
}) => {
  const [isSecure, setIsSecure] = useState(isPassword);

  return (
    <View style={[styles.container, style]}>
      <Typography variant="caption" color={colors.textSecondary} style={styles.label}>
        {label}
      </Typography>
      <View style={styles.inputContainer}>
        {iconName && (
          <Ionicons name={iconName} size={20} color={colors.textSecondary} style={styles.icon} />
        )}
        <TextInput
          style={styles.input}
          secureTextEntry={isSecure}
          placeholderTextColor={colors.textSecondary}
          {...props}
        />
        {isPassword && (
          <TouchableOpacity 
            onPress={() => setIsSecure(!isSecure)} 
            style={styles.eyeIcon}
            hitSlop={{ top: 10, bottom: 10, left: 10, right: 10 }}
          >
            <Ionicons
              name={isSecure ? 'eye-off-outline' : 'eye-outline'}
              size={24}
              color={isSecure ? colors.textSecondary : colors.primary}
            />
          </TouchableOpacity>
        )}
      </View>
    </View>
  );
};

const styles = StyleSheet.create({
  container: {
    marginBottom: spacing.m,
  },
  label: {
    marginBottom: spacing.xs,
    marginLeft: spacing.xs,
  },
  inputContainer: {
    flexDirection: 'row',
    alignItems: 'center',
    backgroundColor: '#F5F6F8',
    borderRadius: 8,
    borderWidth: 1,
    borderColor: '#E1E5EA',
    paddingHorizontal: spacing.s,
    height: 48,
  },
  icon: {
    marginRight: spacing.s,
  },
  input: {
    flex: 1,
    fontSize: 14,
    color: colors.textMain,
  },
  eyeIcon: {
    padding: spacing.xs,
  },
});
