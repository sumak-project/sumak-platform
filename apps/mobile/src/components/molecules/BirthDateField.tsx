import React, { useState } from 'react';
import { Pressable, View } from 'react-native';
import { birthYearOptions, daysInMonth } from '../../api/registration';
import { useI18n, type TranslationKey } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Button } from '../atoms/Button';
import { Icon } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';
import { Sheet } from './Sheet';

type Part = 'day' | 'month' | 'year';

export interface BirthDateValue {
  day: number | null;
  month: number | null;
  year: number | null;
}

/**
 * Birth date as three pick lists (day, month name, year): nothing to type and impossible dates such as
 * 30 February cannot be chosen. Pure JavaScript, no native picker dependency.
 */
export function BirthDateField({ value, onChange, error, disabled }: {
  value: BirthDateValue;
  onChange: (next: BirthDateValue) => void;
  error?: string;
  disabled?: boolean;
}) {
  const { colors } = useTheme();
  const { t } = useI18n();
  const [open, setOpen] = useState<Part | null>(null);

  const monthName = (month: number) => t(`month_${month}` as TranslationKey);
  const options: Record<Part, { value: number; label: string }[]> = {
    day: Array.from({ length: daysInMonth(value.year, value.month) }, (_, i) => ({ value: i + 1, label: String(i + 1) })),
    month: Array.from({ length: 12 }, (_, i) => ({ value: i + 1, label: monthName(i + 1) })),
    year: birthYearOptions().map(year => ({ value: year, label: String(year) })),
  };
  const titles: Record<Part, string> = { day: t('birth_day'), month: t('birth_month'), year: t('birth_year') };
  const shown: Record<Part, string | null> = {
    day: value.day ? String(value.day) : null,
    month: value.month ? monthName(value.month) : null,
    year: value.year ? String(value.year) : null,
  };

  function choose(part: Part, picked: number) {
    const next = { ...value, [part]: picked };
    // A day that no longer exists in the new month/year is cleared so the person notices and picks again.
    if (next.day && next.day > daysInMonth(next.year, next.month)) next.day = null;
    onChange(next);
    setOpen(null);
  }

  return (
    <View style={{ gap: space[1] }}>
      <Typography variant="label" tone="muted">{t('birth_date_label')}</Typography>
      <View style={{ flexDirection: 'row', gap: space[2] }}>
        {(['day', 'month', 'year'] as Part[]).map(part => (
          <Pressable
            key={part}
            accessibilityRole="button"
            accessibilityLabel={shown[part]
              ? t('picker_selected', { label: titles[part], value: shown[part]! })
              : `${titles[part]}. ${t('picker_choose')}`}
            accessibilityState={{ disabled: Boolean(disabled) }}
            disabled={disabled}
            onPress={() => setOpen(part)}
            style={{
              flex: part === 'month' ? 2 : 1,
              minHeight: controlHeight,
              flexDirection: 'row',
              alignItems: 'center',
              justifyContent: 'space-between',
              gap: space[1],
              paddingHorizontal: space[3],
              backgroundColor: colors.surfaceSunken,
              borderWidth: 1,
              borderRadius: radius.md,
              borderColor: error ? colors.dangerText : colors.border,
            }}
          >
            <Typography tone={shown[part] ? 'text' : 'muted'} numberOfLines={1} style={{ flexShrink: 1 }}>
              {shown[part] ?? titles[part]}
            </Typography>
            <Icon name="chevronDown" color={colors.textMuted} />
          </Pressable>
        ))}
      </View>
      {error
        ? <Typography variant="caption" tone="danger" accessibilityLiveRegion="polite">{error}</Typography>
        : <Typography variant="caption" tone="muted">{t('birth_date_help')}</Typography>}
      {open && (
        <Sheet onDismiss={() => setOpen(null)}>
          <Typography variant="heading" accessibilityRole="header">{titles[open]}</Typography>
          <View style={{ gap: space[2] }}>
            {options[open].map(option => {
              const selected = value[open] === option.value;
              return (
                <Pressable
                  key={option.value}
                  accessibilityRole="radio"
                  accessibilityState={{ selected }}
                  onPress={() => choose(open, option.value)}
                  style={{
                    flexDirection: 'row',
                    alignItems: 'center',
                    minHeight: controlHeight,
                    paddingHorizontal: space[3],
                    gap: space[2],
                    borderWidth: 1,
                    borderRadius: radius.md,
                    borderColor: selected ? colors.primary : colors.border,
                    backgroundColor: selected ? colors.surfaceSunken : colors.surface,
                  }}
                >
                  <Typography style={{ flex: 1 }} tone={selected ? 'primary' : 'text'}>{option.label}</Typography>
                  {selected && <Icon name="check" color={colors.primary} />}
                </Pressable>
              );
            })}
          </View>
          <Button title={t('picker_close')} variant="secondary" onPress={() => setOpen(null)} />
        </Sheet>
      )}
    </View>
  );
}
