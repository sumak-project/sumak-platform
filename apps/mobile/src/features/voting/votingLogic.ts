/** Pure vote-flow logic: selection order and limit, and the selecting -> confirming -> submitted machine. */

export const MAX_PICKS = 3;

/** Adds the program as the next priority, or removes it (later picks move up); a fourth pick is ignored. */
export function togglePick(picks: readonly string[], id: string): string[] {
  if (picks.includes(id)) return picks.filter((pick) => pick !== id);
  return picks.length >= MAX_PICKS ? [...picks] : [...picks, id];
}

/** 1-based priority (p1, p2, p3) or null when the program is not picked. */
export function priorityOf(picks: readonly string[], id: string): number | null {
  const index = picks.indexOf(id);
  return index < 0 ? null : index + 1;
}

export const canSubmit = (picks: readonly string[]): boolean => picks.length >= 1 && picks.length <= MAX_PICKS;

export type VotePhase = 'selecting' | 'confirming' | 'submitted';

export interface VoteState {
  readonly phase: VotePhase;
  readonly picks: readonly string[];
}

export type VoteEvent =
  | { type: 'toggle'; id: string }
  | { type: 'review' }
  | { type: 'back' }
  | { type: 'confirm' }
  | { type: 'reset' };

export const initialVoteState: VoteState = { phase: 'selecting', picks: [] };

/** Invalid transitions return the same state object, so callers can detect a no-op by identity. */
export function voteReducer(state: VoteState, event: VoteEvent): VoteState {
  switch (event.type) {
    case 'toggle':
      return state.phase === 'selecting' ? { ...state, picks: togglePick(state.picks, event.id) } : state;
    case 'review':
      return state.phase === 'selecting' && canSubmit(state.picks) ? { ...state, phase: 'confirming' } : state;
    case 'back':
      return state.phase === 'confirming' ? { ...state, phase: 'selecting' } : state;
    case 'confirm':
      return state.phase === 'confirming' ? { ...state, phase: 'submitted' } : state;
    case 'reset':
      return initialVoteState;
  }
}

/** US dollars with thousands separators ($120,000), as the reference design shows them. */
export const formatCost = (usd: number): string => `$${Math.round(usd).toString().replace(/\B(?=(\d{3})+(?!\d))/g, ',')}`;

/** Audio length as m:ss (1:45). */
export const formatClock = (seconds: number): string => {
  const whole = Math.max(0, Math.floor(seconds));
  return `${Math.floor(whole / 60)}:${String(whole % 60).padStart(2, '0')}`;
};

export interface ProjectDuration {
  readonly value: number;
  readonly unit: 'months' | 'weeks';
}

/** Dictionary key for a duration chip; exactly one month uses the singular. */
export function durationKey(duration: ProjectDuration): 'duration_month_one' | 'duration_months' | 'duration_weeks' {
  if (duration.unit === 'weeks') return 'duration_weeks';
  return duration.value === 1 ? 'duration_month_one' : 'duration_months';
}
