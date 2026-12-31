import React from 'react';
import { View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { avatarSize, radius, space } from '../../theme/tokens';
import { Icon } from './Icon';
import { Typography } from './Typography';

interface AvatarProps {
  initials: string;
  /** Shows the small round edit badge (the action is not available yet, so it is decorative). */
  editable?: boolean;
}

/** Brand circle with the citizen's initials. */
export function Avatar({ initials, editable }: AvatarProps) {
  const { colors } = useTheme();
  return (
    <View style={{ width: avatarSize, height: avatarSize }}>
      <View
        style={{
          width: avatarSize,
          height: avatarSize,
          borderRadius: radius.pill,
          backgroundColor: colors.brand,
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        <Typography variant="display" style={{ color: colors.onBrand, fontWeight: '700' }}>{initials}</Typography>
      </View>
      {editable && (
        <View
          style={{
            position: 'absolute',
            right: 0,
            bottom: 0,
            padding: space[2],
            borderRadius: radius.pill,
            backgroundColor: colors.brandStrong,
            borderColor: colors.surface,
            borderWidth: 2,
          }}
        >
          <Icon name="edit" color={colors.onBrand} size={14} />
        </View>
      )}
    </View>
  );
}
