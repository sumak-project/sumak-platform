import React, { useCallback, useEffect, useReducer, useRef, useState } from 'react';
import { BackHandler, Share } from 'react-native';
import { log } from '../api/log';
import { StickyAction } from '../components/molecules/StickyAction';
import { BottomNav } from '../components/organisms/BottomNav';
import { SettingsSheet } from '../components/organisms/SettingsSheet';
import { HomeScreen } from '../features/home/HomeScreen';
import { NewsScreen } from '../features/news/NewsScreen';
import { NewsDetailScreen } from '../features/news/NewsDetailScreen';
import { createInMemoryNewsRepository } from '../features/news/newsRepository';
import { ProfileScreen } from '../features/profile/ProfileScreen';
import { IncidentDetailScreen } from '../features/incidents/IncidentDetailScreen';
import { IncidentListScreen } from '../features/incidents/IncidentListScreen';
import { ReportIncidentScreen } from '../features/incidents/ReportIncidentScreen';
import { identityOf, isPreviewSession } from '../features/profile/identity';
import { createInMemoryProfileRepository } from '../features/profile/profileRepository';
import { ConfirmVoteScreen } from '../features/voting/ConfirmVoteScreen';
import { ProgramDetailScreen } from '../features/voting/ProgramDetailScreen';
import { ThanksScreen } from '../features/voting/ThanksScreen';
import { VoteScreen } from '../features/voting/VoteScreen';
import { VotesListScreen } from '../features/voting/VotesListScreen';
import { canSubmit, initialVoteState, voteReducer } from '../features/voting/votingLogic';
import { createInMemoryVotingRepository } from '../features/voting/votingRepository';
import { useI18n } from '../i18n/I18nContext';
import { AppLayout } from '../templates/AppLayout';
import { backFrom, isMainRoute, routeForTab, titleKey, type Route } from './routes';

interface MainScreenProps {
  accessToken: string;
  onLogout: () => void;
}

export function MainScreen({ accessToken, onLogout }: MainScreenProps) {
  const { t } = useI18n();
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [route, setRoute] = useState<Route>({ name: 'home' });
  const telegramOffered = useRef(false);
  const atHome = route.name === 'home';
  const main = isMainRoute(route);
  // Mock voting adapter and the in-progress vote live for the whole session; nothing leaves the device.
  const [repository] = useState(createInMemoryVotingRepository);
  const [newsRepository] = useState(createInMemoryNewsRepository);
  const [profileRepository] = useState(createInMemoryProfileRepository);
  const [vote, dispatchVote] = useReducer(voteReducer, initialVoteState);
  const [voteFailed, setVoteFailed] = useState(false);
  const voted = repository.hasVoted();
  const goBack = useCallback(() => {
    if (route.name === 'confirm') dispatchVote({ type: 'back' });
    setRoute(backFrom);
  }, [route.name]);
  const openVote = (from: 'home' | 'votes') => {
    if (repository.hasVoted()) return;
    log('INFO', { operation: 'vote_open', message: 'Vote flow opened' });
    setRoute({ name: 'vote', from });
  };
  const reviewVote = () => {
    if (!canSubmit(vote.picks)) return;
    dispatchVote({ type: 'review' });
    setVoteFailed(false);
    setRoute({ name: 'confirm' });
  };
  const confirmVote = () => {
    try {
      repository.submitVote(vote.picks);
    } catch {
      setVoteFailed(true);
      log('ERROR', { operation: 'vote_confirm', error_code: 'submit_failed', message: 'Vote could not be recorded' });
      return;
    }
    dispatchVote({ type: 'confirm' });
    setRoute({ name: 'thanks' });
  };
  const shareArticle = (articleId: string) => {
    const article = newsRepository.get(articleId);
    if (!article) return;
    log('INFO', { operation: 'news_share', message: 'News share opened' });
    Share.share({ message: t(article.title) }).catch(() => {
      log('WARN', { operation: 'news_share', error_code: 'share_failed', message: 'News share could not be opened' });
    });
  };
  const footer = (() => {
    switch (route.name) {
      case 'vote':
        return <StickyAction label={t('vote_submit')} onPress={reviewVote} disabled={!canSubmit(vote.picks)} />;
      case 'program':
        return <StickyAction label={t('vote_back_to_vote')} onPress={goBack} />;
      case 'confirm':
        return <StickyAction label={t('vote_confirm_cta')} onPress={confirmVote} />;
      case 'thanks':
        return <StickyAction label={t('vote_thanks_cta')} onPress={() => setRoute({ name: 'home' })} />;
      case 'newsDetail':
        return <StickyAction label={t('news_share')} onPress={() => shareArticle(route.articleId)} />;
      default:
        return undefined;
    }
  })();
  const openIncident = (incidentId: string) =>
    setRoute((from) => ({ name: 'detail', incidentId, from: from.name === 'list' ? 'list' : 'home' }));

  // Android hardware back returns to the previous screen instead of leaving the app.
  useEffect(() => {
    if (main) return;
    const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
      goBack();
      return true;
    });
    return () => subscription.remove();
  }, [main, goBack]);

  return (
    <AppLayout
      key={route.name}
      title={t(titleKey(route))}
      onBack={main || route.name === 'thanks' ? undefined : goBack}
      bare={route.name === 'thanks'}
      footer={footer}
      bottomNav={isMainRoute(route) ? <BottomNav active={route.name} onSelect={(tab) => setRoute(routeForTab(tab))} /> : undefined}
      onSettings={() => setSettingsOpen(true)}
      onLogout={onLogout}
    >
      {atHome && (
        <HomeScreen
          accessToken={accessToken}
          telegramOffered={telegramOffered}
          onReport={() => setRoute({ name: 'report' })}
          onMyIncidents={() => setRoute({ name: 'list' })}
          voted={voted}
          onVote={() => openVote('home')}
          onVotes={() => setRoute({ name: 'votes' })}
        />
      )}
      {route.name === 'news' && (
        <NewsScreen repository={newsRepository} onOpen={(articleId) => setRoute({ name: 'newsDetail', articleId })} />
      )}
      {route.name === 'newsDetail' && (() => {
        const article = newsRepository.get(route.articleId);
        return article ? <NewsDetailScreen article={article} /> : null;
      })()}
      {route.name === 'profile' && (
        <ProfileScreen
          profile={profileRepository.getProfile(accessToken)}
          preview={isPreviewSession(accessToken)}
          onSettings={() => setSettingsOpen(true)} onLogout={onLogout} />
      )}
      {route.name === 'report' && <ReportIncidentScreen accessToken={accessToken} onOpenIncident={openIncident} />}
      {route.name === 'list' && <IncidentListScreen accessToken={accessToken} onOpenIncident={openIncident} />}
      {route.name === 'detail' && <IncidentDetailScreen accessToken={accessToken} incidentId={route.incidentId} />}
      {route.name === 'votes' && <VotesListScreen repository={repository} voted={voted} onVote={() => openVote('votes')} />}
      {route.name === 'vote' && (
        <VoteScreen
          repository={repository}
          picks={vote.picks}
          onToggle={(id) => dispatchVote({ type: 'toggle', id })}
          onDetails={(programId) => setRoute({ name: 'program', programId })}
        />
      )}
      {route.name === 'program' && (() => {
        const program = repository.getProgram(route.programId);
        return program ? <ProgramDetailScreen program={program} /> : null;
      })()}
      {route.name === 'confirm' && (
        <ConfirmVoteScreen repository={repository} picks={vote.picks} name={identityOf(accessToken).name ?? t('profile_name_unknown')} failed={voteFailed} />
      )}
      {route.name === 'thanks' && <ThanksScreen />}
      {settingsOpen && <SettingsSheet onClose={() => setSettingsOpen(false)} />}
    </AppLayout>
  );
}
