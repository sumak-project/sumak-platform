import type { ThemeColors } from '../../../theme/tokens';
import type { ProgramTint } from '../votingRepository';

/** Icon-square background of a program, from the theme tints. */
export const tintColor = (colors: ThemeColors, tint: ProgramTint): string =>
  ({ blue: colors.tintBlue, pink: colors.tintPink, teal: colors.tintTeal, green: colors.positiveSoft, orange: colors.tintOrange, purple: colors.tintPurple })[tint];
