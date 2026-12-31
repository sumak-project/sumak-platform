/*
 * DESIGN TOKENS: the only file with raw colors, sizes and radii (mirrors apps/admin-web/src/design).
 * Components read them through useTheme(); a hex code or a numeric font size outside src/theme/ is a
 * defect (enforced by src/theme/tokens.guard.test.ts). See apps/mobile/UI-GUIDE.md.
 *
 *   1. palette    raw brand colors taken from the SUMAK logo
 *   2. themes     what a color MEANS (surface, text, danger...) per theme
 *   3. scales     type, space, radius, control height, text-size preference
 */

export const palette = {
  navy950: '#071a2b',
  navy900: '#0b2a44',
  navy800: '#0f3a5c',
  navy700: '#14507d',
  navy600: '#1b6aa0',
  navy300: '#8fb8d6',
  navy100: '#dbe8f2',
  navy50: '#eef4f9',
  teal300: '#6fd0c8',
  copper600: '#b4733a',
  copper400: '#d9a06b',
  gray50: '#f6f7f9',
  gray100: '#eceef2',
  gray200: '#dde1e8',
  gray300: '#c3c9d4',
  gray500: '#6b7385',
  gray900: '#171b26',
  green700: '#1b6b3a',
  green100: '#dff3e6',
  green300: '#7fd19a',
  amber700: '#8a5a00',
  amber100: '#fff1cf',
  amber300: '#f0c05a',
  red700: '#b3261e',
  red100: '#fde3e1',
  red300: '#f2958f',
  white: '#ffffff',
  // Reference design (SCRUM-429)
  brand: '#004A87',
  brandDeep: '#003366',
  pageBg: '#F5F7FA',
  leaf: '#5B8226',
  leafSoft: '#E8F3E6',
  alert: '#D32F2F',
  navCircle: '#E8EBEF',
  navCircleIcon: '#555555',
  tintBlue: '#E6EFFA',
  tintLilac: '#EFE6F7',
  tintPink: '#FBE6EC',
  tintGrey: '#E4E8EE',
  tintTeal: '#E0F4F6',
  tintOrange: '#FFF1E0',
  tintPurple: '#E3C4EC',
  teal: '#0E8A94',
  disabled: '#8A9BB0',
  plum: '#A03060',
  crimson: '#C2185B',
  indigo: '#4F46E5',
  indigoSoft: '#C7C2F0',
  // Entry sequence (SCRUM-435)
  splashTrack: 'rgba(255, 255, 255, 0.35)',
  splashSoft: 'rgba(255, 255, 255, 0.85)',
} as const;

export interface ThemeColors {
  bg: string;
  surface: string;
  surfaceSunken: string;
  overlay: string;
  border: string;
  borderStrong: string;
  text: string;
  textMuted: string;
  primary: string;
  onPrimary: string;
  accent: string;
  link: string;
  navBg: string;
  navActiveBg: string;
  navActiveText: string;
  focus: string;
  successBg: string;
  successText: string;
  warningBg: string;
  warningText: string;
  dangerBg: string;
  dangerText: string;
  /** Opacity of the logo watermark. */
  watermark: number;
  /** Shadow color; dark themes need a stronger one. */
  shadow: string;
  /** The logo files have a white background: this tile keeps them readable on dark surfaces. */
  logoTile: string;
  /** Reference-design brand colors: navy accents, deep-navy buttons, green call to action, alert red. */
  brand: string;
  brandStrong: string;
  onBrand: string;
  positive: string;
  onPositive: string;
  positiveSoft: string;
  alert: string;
  /** Bottom navigation: inactive circle and its icon. */
  navCircle: string;
  navCircleIcon: string;
  /** Soft tints behind menu icons. */
  tintBlue: string;
  tintLilac: string;
  tintPink: string;
  tintGrey: string;
  tintTeal: string;
  tintOrange: string;
  tintPurple: string;
  /** Third priority color and disabled-button fill. */
  teal: string;
  disabled: string;
  /** Second activity tile (reports) and its dark variant. */
  plum: string;
  /** Urgent survey chip and button (reference design). */
  crimson: string;
  /** Presupuesto de Arrastre accents (reference design). */
  indigo: string;
  indigoSoft: string;
  /** Splash screen: always the brand navy with white text, in every theme. */
  splash: string;
  onSplash: string;
  onSplashSoft: string;
  splashTrack: string;
}

export const themes: Record<'light' | 'dark', ThemeColors> = {
  light: {
    bg: palette.pageBg,
    surface: palette.white,
    surfaceSunken: palette.gray100,
    overlay: 'rgba(7, 26, 43, 0.52)',
    border: palette.gray200,
    borderStrong: palette.gray300,
    text: palette.gray900,
    textMuted: palette.gray500,
    primary: palette.brand,
    onPrimary: palette.white,
    accent: palette.copper600,
    link: palette.navy600,
    navBg: palette.white,
    navActiveBg: palette.navy50,
    navActiveText: palette.navy800,
    focus: palette.navy600,
    successBg: palette.green100,
    successText: palette.green700,
    warningBg: palette.amber100,
    warningText: palette.amber700,
    dangerBg: palette.red100,
    dangerText: palette.red700,
    watermark: 0.055,
    shadow: '#0f1e32',
    logoTile: 'transparent',
    brand: palette.brand,
    brandStrong: palette.brandDeep,
    onBrand: palette.white,
    positive: palette.leaf,
    onPositive: palette.white,
    positiveSoft: palette.leafSoft,
    alert: palette.alert,
    navCircle: palette.navCircle,
    navCircleIcon: palette.navCircleIcon,
    tintBlue: palette.tintBlue,
    tintLilac: palette.tintLilac,
    tintPink: palette.tintPink,
    tintGrey: palette.tintGrey,
    tintTeal: palette.tintTeal,
    tintOrange: palette.tintOrange,
    tintPurple: palette.tintPurple,
    teal: palette.teal,
    disabled: palette.disabled,
    plum: palette.plum,
    crimson: palette.crimson,
    indigo: palette.indigo,
    indigoSoft: palette.indigoSoft,
    splash: palette.brand,
    onSplash: palette.white,
    onSplashSoft: palette.splashSoft,
    splashTrack: palette.splashTrack,
  },
  dark: {
    bg: '#0c1118',
    surface: '#141b25',
    surfaceSunken: '#0f151e',
    overlay: 'rgba(0, 0, 0, 0.62)',
    border: '#243044',
    borderStrong: '#33425a',
    text: '#e8ecf3',
    textMuted: '#98a3b6',
    primary: palette.navy300,
    onPrimary: palette.navy950,
    accent: palette.copper400,
    link: palette.navy300,
    navBg: '#101722',
    navActiveBg: '#1b2b3f',
    navActiveText: '#cfe3f3',
    focus: palette.teal300,
    successBg: '#12301f',
    successText: palette.green300,
    warningBg: '#38290a',
    warningText: palette.amber300,
    dangerBg: '#3a1613',
    dangerText: palette.red300,
    watermark: 0.07,
    shadow: '#000000',
    logoTile: palette.white,
    brand: palette.navy300,
    brandStrong: palette.navy600,
    onBrand: palette.navy950,
    positive: palette.green300,
    onPositive: palette.navy950,
    positiveSoft: '#12301f',
    alert: palette.red300,
    navCircle: '#243044',
    navCircleIcon: '#98a3b6',
    tintBlue: '#1b2b3f',
    tintLilac: '#2a2140',
    tintPink: '#3a1d2a',
    tintGrey: '#243044',
    tintTeal: '#14313a',
    tintOrange: '#3a2a14',
    tintPurple: '#34213d',
    teal: palette.teal300,
    disabled: '#4a5568',
    plum: '#d98aa8',
    crimson: '#f06292',
    indigo: '#a5a0f5',
    indigoSoft: '#3a3668',
    splash: palette.brand,
    onSplash: palette.white,
    onSplashSoft: palette.splashSoft,
    splashTrack: palette.splashTrack,
  },
};

/** Font sizes in dp before the user's text-size preference. */
export const fontSize = { '2xs': 11, xs: 12, sm: 13, md: 15, lg: 17, xl: 22, '2xl': 28, '3xl': 34, '4xl': 44 } as const;
export type FontSize = keyof typeof fontSize;

export const weight = { regular: '400', medium: '500', semibold: '600', bold: '700' } as const;
export const space = { 1: 4, 2: 8, 3: 12, 4: 16, 5: 24, 6: 32, 7: 48, 8: 64 } as const;
export const radius = { sm: 6, md: 10, lg: 14, xl: 24, xxl: 32, pill: 999 } as const;
/** Minimum touch target (Android guideline is 48dp). */
export const controlHeight = 48;
export const navHeight = 64;
/** Bottom navigation circle diameter and the lift of the active item. */
export const navCircleSize = 56;
export const navLift = 8;
/** Entry sequence (splash, biometric and password login) and app bar sizes. */
export const entrySize = {
  splashLogo: 176,
  splashLogoRadius: 36,
  splashBar: 120,
  splashBarHeight: 4,
  loginLogo: 120,
  sensor: 112,
  appBarLogo: 44,
} as const;
export const contentMax = 560;
/** Profile avatar diameter and the height of the news picture placeholder. */
export const avatarSize = 96;
export const heroHeight = 180;
/** Report form: map placeholder height and the round camera button of the photo box. */
export const mapHeight = 140;
export const uploadCircle = 64;

export type ThemeName = 'system' | 'light' | 'dark';
export type TextSize = 'sm' | 'md' | 'lg' | 'xl';
export const THEMES: ThemeName[] = ['system', 'light', 'dark'];
export const TEXT_SIZES: TextSize[] = ['sm', 'md', 'lg', 'xl'];
export const textScale: Record<TextSize, number> = { sm: 0.92, md: 1, lg: 1.14, xl: 1.3 };
