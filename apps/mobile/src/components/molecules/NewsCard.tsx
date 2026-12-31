import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { heroHeight, radius, space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface NewsCardProps {
  tag: string;
  tagIcon: IconName;
  time: string;
  title: string;
  excerpt: string;
  readMore: string;
  /** The featured (first) card is slightly tinted like the reference. */
  featured?: boolean;
  onPress: () => void;
}

/** News list card: picture placeholder with the tag chip, time, title, excerpt and "read more". */
export function NewsCard({ tag, tagIcon, time, title, excerpt, readMore, featured, onPress }: NewsCardProps) {
  const { colors } = useTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${tag}. ${title}. ${time}`}
      onPress={onPress}
      style={({ pressed }) => ({
        backgroundColor: featured ? colors.tintBlue : colors.surface,
        borderRadius: radius.xl,
        overflow: 'hidden',
        shadowColor: colors.shadow,
        shadowOpacity: 0.08,
        shadowRadius: 8,
        shadowOffset: { width: 0, height: 2 },
        elevation: 2,
        opacity: pressed ? 0.9 : 1,
      })}
    >
      <NewsPicture tag={tag} tagIcon={tagIcon} />
      <View style={{ padding: space[4], gap: space[2] }}>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[1] }}>
          <Icon name="calendar" color={colors.textMuted} size={16} />
          <Typography variant="caption" tone="muted">{time}</Typography>
        </View>
        <Typography variant="heading" style={{ fontWeight: '700' }}>{title}</Typography>
        <Typography tone="muted">{excerpt}</Typography>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[1] }}>
          <Typography tone="primary" style={{ fontWeight: '700' }}>{readMore}</Typography>
          <Icon name="chevronRight" color={colors.primary} size={16} />
        </View>
      </View>
    </Pressable>
  );
}

/** No real photos before the news service exists: a tinted block with the topic icon and the tag chip on it. */
export function NewsPicture({ tag, tagIcon, height = heroHeight }: { tag: string; tagIcon: IconName; height?: number }) {
  const { colors } = useTheme();
  return (
    <View style={{ height, backgroundColor: colors.tintGrey, alignItems: 'center', justifyContent: 'center' }}>
      <Icon name="image" color={colors.textMuted} size={height / 3} />
      <View
        style={{
          position: 'absolute',
          left: space[3],
          bottom: space[3],
          flexDirection: 'row',
          alignItems: 'center',
          gap: space[1],
          backgroundColor: colors.brand,
          borderRadius: radius.pill,
          paddingHorizontal: space[3],
          paddingVertical: space[1],
        }}
      >
        <Icon name={tagIcon} color={colors.onBrand} size={14} />
        <Typography variant="label" style={{ color: colors.onBrand }}>{tag}</Typography>
      </View>
    </View>
  );
}
