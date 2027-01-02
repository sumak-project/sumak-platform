import React, { useState } from 'react';
import { Pressable, View } from 'react-native';
import { Icon } from '../../components/atoms/Icon';
import { ProgressBar } from '../../components/atoms/ProgressBar';
import { Typography } from '../../components/atoms/Typography';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { categoriesOf, fiscalYears, formatBudget, pick } from './trackingLogic';
import type { CategoryView, Project } from './trackingRepository';

interface TrackingScreenProps {
  projects: ReadonlyArray<Project>;
  onCategory: (categoryId: string, year: number) => void;
  onCarryover: () => void;
}

function CategoryCard({ category, onPress }: { category: CategoryView; onPress: () => void }) {
  const { t, language } = useI18n();
  const { colors } = useTheme();
  const count = t(category.projectCount === 1 ? 'tracking_projects_one' : 'tracking_projects_many', { n: category.projectCount });
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${pick(category.name, language)}. ${count}. ${t('tracking_progress')} ${category.progress}%`}
      onPress={onPress}
      style={({ pressed }) => ({
        backgroundColor: colors.surface,
        borderColor: colors.border,
        borderWidth: 1,
        borderRadius: radius.xl,
        padding: space[4],
        gap: space[3],
        opacity: pressed ? 0.9 : 1,
      })}
    >
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[2] }}>
        <View style={{ flex: 1 }}>
          <Typography variant="heading" tone="primary" style={{ fontWeight: '700' }}>{pick(category.name, language)}</Typography>
          <Typography variant="caption" tone="muted">{count}</Typography>
        </View>
        <Icon name="chevronRight" color={colors.textMuted} />
      </View>
      <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'flex-end' }}>
        <View style={{ gap: space[1] }}>
          <Typography variant="label" tone="muted">{t('tracking_budget_assigned')}</Typography>
          <Typography variant="title" style={{ fontWeight: '700' }}>{formatBudget(category.budget)}</Typography>
        </View>
        <View style={{ gap: space[1], alignItems: 'flex-end' }}>
          <Typography variant="label" tone="muted">{t('tracking_progress')}</Typography>
          <Typography variant="title" style={{ color: colors.positive, fontWeight: '700' }}>{`${category.progress}%`}</Typography>
        </View>
      </View>
      <ProgressBar value={category.progress} label={`${t('tracking_progress')} ${category.progress}%`} />
    </Pressable>
  );
}

/** Seguimiento de Proyectos: carryover tab, fiscal-year selector and one card per category. */
export function TrackingScreen({ projects, onCategory, onCarryover }: TrackingScreenProps) {
  const { t } = useI18n();
  const { colors } = useTheme();
  const years = fiscalYears(projects);
  const [year, setYear] = useState(years[0] ?? 0);
  const [open, setOpen] = useState(false);
  const categories = categoriesOf(projects, year);
  return (
    <>
      <View style={{ gap: space[2], paddingVertical: space[2] }}>
        <Typography variant="display" tone="primary" accessibilityRole="header">{t('tracking_title')}</Typography>
        <Typography tone="muted">{t('tracking_subtitle')}</Typography>
      </View>
      <Pressable
        accessibilityRole="button"
        onPress={onCarryover}
        style={({ pressed }) => ({
          minHeight: controlHeight + space[2],
          alignItems: 'center',
          justifyContent: 'center',
          borderColor: colors.indigoSoft,
          borderWidth: 2,
          borderRadius: radius.xl,
          opacity: pressed ? 0.85 : 1,
        })}
      >
        <Typography variant="heading" style={{ color: colors.indigo, fontWeight: '700' }}>{t('tracking_carryover_tab')}</Typography>
      </Pressable>
      <View style={{ backgroundColor: colors.surface, borderColor: colors.border, borderWidth: 1, borderRadius: radius.xl, overflow: 'hidden' }}>
        <Pressable
          accessibilityRole="button"
          accessibilityState={{ expanded: open }}
          onPress={() => setOpen((v) => !v)}
          style={{ flexDirection: 'row', alignItems: 'center', gap: space[3], padding: space[4], minHeight: controlHeight }}
        >
          <Icon name="calendar" color={colors.brand} />
          <Typography style={{ flex: 1, fontWeight: '700' }}>{t('tracking_year_label', { year })}</Typography>
          <Icon name="chevronDown" color={colors.textMuted} />
        </Pressable>
        {open &&
          years.map((y) => (
            <Pressable
              key={y}
              accessibilityRole="button"
              accessibilityState={{ selected: y === year }}
              onPress={() => {
                setYear(y);
                setOpen(false);
              }}
              style={{ padding: space[4], minHeight: controlHeight, borderTopColor: colors.border, borderTopWidth: 1 }}
            >
              <Typography tone={y === year ? 'primary' : 'text'} style={{ fontWeight: y === year ? '700' : '400' }}>{String(y)}</Typography>
            </Pressable>
          ))}
      </View>
      {categories.length === 0 && <Typography tone="muted">{t('tracking_year_empty')}</Typography>}
      {categories.map((category) => (
        <CategoryCard key={category.id} category={category} onPress={() => onCategory(category.id, year)} />
      ))}
    </>
  );
}
