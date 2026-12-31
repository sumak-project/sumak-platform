import { useState } from 'react';
import { HomePage } from './features/home/HomePage';
import { BudgetPage } from './features/budget/BudgetPage';
import { NewsPage } from './features/news/NewsPage';
import { VotingPage } from './features/voting/VotingPage';
import { WorksPage } from './features/works/WorksPage';
import { PushControl } from './features/push/PushControl';
import { SectionPlaceholder } from './features/sections/SectionPlaceholder';
import { visibleSections } from './features/sections/sections';
import { UsersPage } from './features/users/UsersPage';
import { useT } from './i18n/I18nContext';
import type { AdminIdentity } from './session';
import type { FirebaseWebConfig } from './runtimeConfig';
import { Sidebar } from './ui/organisms/Sidebar';
import { Topbar } from './ui/organisms/Topbar';
import { AppLayout } from './ui/templates/AppLayout';

interface ShellProps {
  username: string;
  identity: AdminIdentity;
  accessToken: string;
  firebase: FirebaseWebConfig | null;
  onLogout: () => void;
}

/** Signed-in composition: which sections exist and which page renders. Visuals live in ui/. */
export function Shell({ username, identity, accessToken, firebase, onLogout }: ShellProps) {
  const t = useT();
  const sections = visibleSections(identity);
  const [current, setCurrent] = useState('home');
  const [navOpen, setNavOpen] = useState(false);
  const active = sections.find((s) => s.id === current) ?? sections[0];

  return (
    <AppLayout
      pageKey={active.id}
      sidebar={
        <Sidebar
          items={sections.map(({ id, label, icon }) => ({ id, icon, label: t(label) }))}
          activeId={active.id}
          onSelect={setCurrent}
          open={navOpen}
          onClose={() => setNavOpen(false)}
        />
      }
      topbar={<Topbar title={t(active.label)} username={username} onToggleNav={() => setNavOpen(!navOpen)} onLogout={onLogout} />}
    >
      {active.id === 'home' && (
        <HomePage username={username} identity={identity} accessToken={accessToken} pushSlot={<PushControl firebase={firebase} accessToken={accessToken} />} />
      )}
      {active.id === 'users' && <UsersPage accessToken={accessToken} />}
      {active.id === 'works' && <WorksPage accessToken={accessToken} />}
      {active.id === 'budget' && <BudgetPage accessToken={accessToken} />}
      {active.id === 'voting' && <VotingPage accessToken={accessToken} />}
      {active.id === 'news' && <NewsPage accessToken={accessToken} />}
      {!active.built && <SectionPlaceholder icon={active.icon} title={t(active.label)} />}
    </AppLayout>
  );
}
