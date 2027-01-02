import React from 'react';
import { View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

export interface PhaseStep {
  label: string;
  icon: IconName;
  state: 'done' | 'current' | 'pending';
}

/** Horizontal phase stepper: filled circles for done and current (ringed, bold), outline for pending. */
export function PhaseStepper({ steps }: { steps: ReadonlyArray<PhaseStep> }) {
  const { colors } = useTheme();
  return (
    <View style={{ flexDirection: 'row', alignItems: 'flex-start' }}>
      {steps.map((step, i) => {
        const active = step.state !== 'pending';
        return (
          <React.Fragment key={step.label}>
            {i > 0 && <View style={{ flex: 1, height: space[1] / 2, marginTop: controlHeight / 2, backgroundColor: steps[i - 1]?.state === 'done' ? colors.brand : colors.border }} />}
            <View accessible accessibilityLabel={step.label} accessibilityState={{ selected: step.state === 'current' }} style={{ alignItems: 'center', gap: space[2] }}>
              <View style={{ padding: space[1], borderRadius: radius.pill, borderWidth: 2, borderColor: step.state === 'current' ? colors.brand : 'transparent' }}>
                <View
                  style={{
                    width: controlHeight,
                    height: controlHeight,
                    borderRadius: radius.pill,
                    alignItems: 'center',
                    justifyContent: 'center',
                    backgroundColor: active ? colors.brand : colors.surface,
                    borderWidth: 1,
                    borderColor: active ? colors.brand : colors.borderStrong,
                  }}
                >
                  <Icon name={step.icon} color={active ? colors.onBrand : colors.textMuted} />
                </View>
              </View>
              <Typography variant="caption" tone={active ? 'primary' : 'muted'} style={{ fontWeight: step.state === 'current' ? '700' : '400' }}>{step.label}</Typography>
            </View>
          </React.Fragment>
        );
      })}
    </View>
  );
}
