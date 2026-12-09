import React from 'react';
import { View } from 'react-native';
import { space } from '../../theme/tokens';
import { Typography } from '../atoms/Typography';

export interface DescriptionItem {
  label: string;
  values: { text: string; code?: boolean }[];
}

export function DescriptionList({ items }: { items: DescriptionItem[] }) {
  return (
    <View style={{ gap: space[4] }}>
      {items.map((item) => (
        <View key={item.label} style={{ gap: space[1] }}>
          <Typography variant="label" tone="muted">{item.label}</Typography>
          {item.values.map((value) => (
            <Typography key={value.text} code={value.code} selectable>{value.text}</Typography>
          ))}
        </View>
      ))}
    </View>
  );
}
