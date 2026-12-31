import React, { useCallback, useEffect, useMemo, useReducer, useRef, useState } from 'react';
import { BackHandler, Share } from 'react-native';
import { log } from '../api/log';
import { StickyAction } from '../components/molecules/StickyAction';
import { BottomNav } from '../components/organisms/BottomNav';
import { SettingsSheet } from '../components/organisms/SettingsSheet';
import { HomeScreen } from '../features/home/HomeScreen';
import { NewsScreen } from '../features/news/NewsScreen';
import { NewsDetailScreen } from '../features/news/NewsDetailScreen';
import { localize } from '../features/news/newsRepository';
import { useNews } from '../features/news/useNews';
import { Notice } from '../components/molecules/Notice';
import { ProfileScreen } from '../features/profile/ProfileScreen';
import { IncidentDetailScreen } from '../features/incidents/IncidentDetailScreen';
import { IncidentListScreen } from '../features/incidents/IncidentListScreen';
import { ReportIncidentScreen } from '../features/incidents/ReportIncidentScreen';
import { identityOf, isPreviewSession } from '../features/profile/identity';
import { AssembliesScreen } from '../features/assemblies/AssembliesScreen';
import { createInMemoryAssembliesRepository } from '../features/assemblies/assembliesRepository';
import { CarryoverScreen } from '../features/tracking/CarryoverScreen';
import { CategoryProjectsScreen } from '../features/tracking/CategoryProjectsScreen';
import { ProjectDetailScreen } from '../features/tracking/ProjectDetailScreen';
import { TrackingScreen } from '../features/tracking/TrackingScreen';
import { TrackingStatus } from '../features/tracking/TrackingStatus';
import { createGraphqlTrackingRepository } from '../features/tracking/trackingRepository';
import { useTrackingData } from '../features/tracking/useTrackingData';
import { useConnection } from '../features/incidents/useIncidentApi';
import { InformedScreen } from '../features/surveys/InformedScreen';
import { SurveyQuestionScreen } from '../features/surveys/SurveyQuestionScreen';
import { SurveysScreen } from '../features/surveys/SurveysScreen';
import { canAdvance, initialSurveyState, isLastQuestion, surveyReducer } from '../features/surveys/surveyLogic';
import { createInMemorySurveysRepository } from '../features/surveys/surveysRepository';
import { createInMemoryProfileRepository } from '../features/profile/profileRepository';
import { ConfirmVoteScreen } from '../features/voting/ConfirmVoteScreen';
import { ProgramDetailScreen } from '../features/voting/ProgramDetailScreen';
import { ThanksScreen } from '../features/voting/ThanksScreen';
import { VoteScreen } from '../features/voting/VoteScreen';
import { VotesListScreen } from '../features/voting/VotesListScreen';
import { canSubmit, initialVoteState, voteReducer } from '../features/voting/votingLogic';
import { VoteUnavailable } from '../features/voting/components/VoteUnavailable';
import { useVoting } from '../features/voting/useVoting';
import { UnderConstructionScreen } from './UnderConstructionScreen';
import { useI18n } from '../i18n/I18nContext';
import { AppLayout } from '../templates/AppLayout';
import { backFrom, isMainRoute, routeForTab, showsNav, titleKey, type Route } from './routes';

interface MainScreenProps {
  accessToken: string;
  onLogout: () => void;
}

export function MainScreen({ accessToken, onLogout }: MainScreenProps) {
  const { t, language } = useI18n();
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [route, setRoute] = useState<Route>({ name: 'home' });
  const telegramOffered = useRef(false);
  const atHome = route.name === 'home';
  const main = isMainRoute(route);
  // Real vote content (GraphQL) is loaded once per session; the in-progress picks live in memory only.
  const { state: voting, reload: reloadVoting } = useVoting(accessToken);
  const activeVote = voting.status === 'ready' ? voting.snapshot.active : null;
  const { state: news, reload: reloadNews } = useNews(accessToken);
  const [profileRepository] = useState(createInMemoryProfileRepository);
  const [surveysRepository] = useState(createInMemorySurveysRepository);
  const [assembliesRepository] = useState(createInMemoryAssembliesRepository);
  const connection = useConnection(accessToken);
  const trackingRepository = useMemo(() => createGraphqlTrackingRepository(connection), [connection]);
  const trackingRoute = route.name === 'tracking' || route.name === 'trackingCategory' || route.name === 'carryover' || route.name === 'project';
  const tracking = useTrackingData(trackingRepository, trackingRoute);
  const [attendedIds, setAttendedIds] = useState<string[]>([]);
  const [survey, dispatchSurvey] = useReducer(surveyReducer, initialSurveyState(0));
  const [vote, dispatchVote] = useReducer(voteReducer, initialVoteState);
  const goBack = useCallback(() => {
    if (route.name === 'confirm') dispatchVote({ type: 'back' });
    setRoute(backFrom);
  }, [route.name]);
  const openVote = (from: 'home' | 'votes') => {
    log('INFO', { operation: 'vote_open', message: 'Vote flow opened' });
    setRoute({ name: 'vote', from });
  };
  const reviewVote = () => {
    if (!canSubmit(vote.picks)) return;
    dispatchVote({ type: 'review' });
    setRoute({ name: 'confirm' });
  };
  // Casting a ballot is not built yet: the last step says so instead of faking a recorded vote.
  const confirmVote = () => {
    log('INFO', { operation: 'vote_confirm', message: 'Vote confirmation reached the under-construction step' });
    setRoute({ name: 'underConstruction' });
  };
  const startSurvey = (surveyId: string) => {
    const item = surveysRepository.get(surveyId);
    if (!item) return;
    log('INFO', { operation: 'survey_open', message: 'Survey flow opened' });
    dispatchSurvey({ type: 'start', questionCount: item.questions.length });
    setRoute({ name: 'survey', surveyId });
  };
  const advanceSurvey = () => {
    if (route.name !== 'survey' || !canAdvance(survey)) return;
    if (!isLastQuestion(survey)) {
      dispatchSurvey({ type: 'next' });
      return;
    }
    if (surveysRepository.submit(route.surveyId, survey.answers)) setRoute({ name: 'surveyThanks' });
    else log('ERROR', { operation: 'survey_submit', error_code: 'submit_failed', message: 'Survey could not be recorded' });
  };
  const registerAttendance = (meetingId: string) => {
    if (assembliesRepository.registerAttendance(meetingId)) setAttendedIds((ids) => [...ids, meetingId]);
  };
  const shareArticle = (articleId: string) => {
    const article = news.status === 'ready' ? news.articles.find((candidate) => candidate.id === articleId) : undefined;
    if (!article) return;
    log('INFO', { operation: 'news_share', message: 'News share opened' });
    Share.share({ message: localize(article.title, language) }).catch(() => {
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
      case 'underConstruction':
        return (
          <StickyAction
            label={t('vote_thanks_cta')}
            onPress={() => {
              dispatchVote({ type: 'reset' });
              setRoute({ name: 'home' });
            }}
          />
        );
      case 'survey': {
        const last = isLastQuestion(survey);
        return <StickyAction label={t(last ? 'survey_submit' : 'survey_next')} onPress={advanceSurvey} disabled={!canAdvance(survey)} />;
      }
      case 'surveyThanks':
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
      onBack={main || route.name === 'surveyThanks' || route.name === 'underConstruction' ? undefined : goBack}
      bare={route.name === 'surveyThanks'}
      footer={footer}
      bottomNav={showsNav(route) ? <BottomNav active={isMainRoute(route) ? route.name : null} onSelect={(tab) => setRoute(routeForTab(tab))} /> : undefined}
      onSettings={() => setSettingsOpen(true)}
      onLogout={onLogout}
    >
      {atHome && (
        <HomeScreen
          accessToken={accessToken}
          telegramOffered={telegramOffered}
          onReport={() => setRoute({ name: 'report' })}
          onMyIncidents={() => setRoute({ name: 'list' })}
          voting={voting}
          onRetryVoting={reloadVoting}
          onVote={() => openVote('home')}
          onVotes={() => setRoute({ name: 'votes' })}
          onInformed={() => setRoute({ name: 'informed' })}
          onTracking={() => setRoute({ name: 'tracking' })}
        />
      )}
      {route.name === 'news' && (
        <NewsScreen state={news} onRetry={reloadNews} onOpen={(articleId) => setRoute({ name: 'newsDetail', articleId })} />
      )}
      {route.name === 'newsDetail' && (() => {
        const article = news.status === 'ready' ? news.articles.find((candidate) => candidate.id === route.articleId) : undefined;
        return article ? <NewsDetailScreen article={article} /> : <Notice>{t('news_not_found')}</Notice>;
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
      {route.name === 'votes' && (voting.status === 'ready'
        ? <VotesListScreen snapshot={voting.snapshot} onVote={() => openVote('votes')} />
        : <VoteUnavailable state={voting} onRetry={reloadVoting} />)}
      {route.name === 'vote' && (activeVote ? (
        <VoteScreen
          vote={activeVote}
          picks={vote.picks}
          onToggle={(id) => dispatchVote({ type: 'toggle', id })}
          onDetails={(programId) => setRoute({ name: 'program', programId })}
        />
      ) : <VoteUnavailable state={voting} onRetry={reloadVoting} />)}
      {route.name === 'program' && (() => {
        const program = activeVote?.programs.find((candidate) => candidate.id === route.programId);
        return program ? <ProgramDetailScreen program={program} /> : null;
      })()}
      {route.name === 'confirm' && activeVote && (
        <ConfirmVoteScreen vote={activeVote} picks={vote.picks} name={identityOf(accessToken).name ?? t('profile_name_unknown')} />
      )}
      {route.name === 'underConstruction' && <UnderConstructionScreen body="under_construction_vote_body" />}
      {route.name === 'informed' && (
        <InformedScreen
          activeSurveys={surveysRepository.activeCount()}
          urgentMeetings={assembliesRepository.urgentCount()}
          featured={assembliesRepository.featured()}
          attended={attendedIds.includes(assembliesRepository.featured()?.id ?? '')}
          onSurveys={() => setRoute({ name: 'surveys' })}
          onNews={() => setRoute({ name: 'news' })}
          onMeetings={() => setRoute({ name: 'assemblies' })}
          onRegister={registerAttendance}
        />
      )}
      {route.name === 'surveys' && <SurveysScreen repository={surveysRepository} onStart={startSurvey} />}
      {route.name === 'survey' && (() => {
        const item = surveysRepository.get(route.surveyId);
        return item ? (
          <SurveyQuestionScreen
            survey={item}
            state={survey}
            onSelect={(optionId) => dispatchSurvey({ type: 'select', optionId })}
            onPrevious={() => dispatchSurvey({ type: 'prev' })}
          />
        ) : null;
      })()}
      {route.name === 'surveyThanks' && <ThanksScreen body="survey_thanks_body" />}
      {route.name === 'assemblies' && (
        <AssembliesScreen repository={assembliesRepository} attendedIds={attendedIds} onRegister={registerAttendance} />
      )}
      {trackingRoute && tracking.state.status !== 'ready' && <TrackingStatus state={tracking.state} onRetry={tracking.reload} />}
      {trackingRoute && tracking.state.status === 'ready' && (() => {
        const projects = tracking.state.projects;
        if (route.name === 'tracking') {
          return (
            <TrackingScreen
              projects={projects}
              onCategory={(categoryId, year) => setRoute({ name: 'trackingCategory', categoryId, year })}
              onCarryover={() => setRoute({ name: 'carryover' })}
            />
          );
        }
        if (route.name === 'trackingCategory') {
          const { categoryId, year } = route;
          return (
            <CategoryProjectsScreen
              projects={projects}
              categoryId={categoryId}
              year={year}
              onProject={(projectId) => setRoute({ name: 'project', projectId, categoryId, year })}
            />
          );
        }
        if (route.name === 'carryover') {
          return <CarryoverScreen projects={projects} onProject={(projectId) => setRoute({ name: 'project', projectId })} />;
        }
        const project = projects.find((p) => p.id === (route as { projectId: string }).projectId);
        return project ? <ProjectDetailScreen project={project} onReport={() => setRoute({ name: 'report' })} /> : null;
      })()}
      {settingsOpen && <SettingsSheet onClose={() => setSettingsOpen(false)} />}
    </AppLayout>
  );
}
