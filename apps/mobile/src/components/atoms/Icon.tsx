import { Ionicons } from '@expo/vector-icons';
import React from 'react';
import { fontSize } from '../../theme/tokens';

/** Single icon set (Ionicons). Add an icon by adding a name here. */
const GLYPHS = {
  settings: 'settings-outline',
  logout: 'log-out-outline',
  sun: 'sunny-outline',
  moon: 'moon-outline',
  system: 'phone-portrait-outline',
  bell: 'notifications-outline',
  send: 'paper-plane-outline',
  check: 'checkmark',
  person: 'person-outline',
  lock: 'lock-closed-outline',
  eye: 'eye-outline',
  eyeOff: 'eye-off-outline',
  close: 'close',
  back: 'arrow-back',
  add: 'add-circle-outline',
  list: 'list-outline',
  location: 'location-outline',
  chevronDown: 'chevron-down',
  circleOutline: 'ellipse-outline',
  news: 'newspaper-outline',
  home: 'home-outline',
  ballot: 'file-tray-outline',
  chart: 'bar-chart-outline',
  wrench: 'construct-outline',
  megaphone: 'megaphone-outline',
  flame: 'flame-outline',
  chevronRight: 'chevron-forward',
  car: 'car-outline',
  pulse: 'pulse-outline',
  book: 'book-outline',
  leaf: 'leaf-outline',
  shield: 'shield-checkmark-outline',
  basket: 'basket-outline',
  clock: 'time-outline',
  cash: 'cash-outline',
  play: 'play',
  volume: 'volume-high-outline',
  info: 'information-circle-outline',
  calendar: 'calendar-outline',
  chat: 'chatbubble-outline',
  idCard: 'card-outline',
  edit: 'pencil',
  globe: 'globe-outline',
  warning: 'warning-outline',
  checkAll: 'checkmark-done',
  drop: 'water-outline',
  image: 'image-outline',
  share: 'share-social-outline',
  map: 'map-outline',
  people: 'people-outline',
  camera: 'camera-outline',
  locate: 'locate-outline',
  pin: 'location-sharp',
  menu: 'menu',
  fingerprint: 'finger-print',
} as const;

export type IconName = keyof typeof GLYPHS;

export function Icon({ name, color, size = fontSize.xl }: { name: IconName; color: string; size?: number }) {
  return <Ionicons name={GLYPHS[name]} size={size} color={color} accessibilityElementsHidden />;
}
