import { describe, expect, it } from 'vitest';
import { es } from '../../i18n/es';
import { ki } from '../../i18n/ki';
import { NAV_TABS } from './navTabs';

describe('BottomNav tabs (SCRUM-429)', () => {
  it('orders the tabs Noticias, Inicio, Perfil', () => {
    expect(NAV_TABS.map((tab) => tab.tab)).toEqual(['news', 'home', 'profile']);
  });

  it('has Spanish and Kichwa labels', () => {
    for (const { label } of NAV_TABS) {
      expect(es[label]).toBeTruthy();
      expect(ki[label as keyof typeof ki]).toBeTruthy();
    }
  });
});
