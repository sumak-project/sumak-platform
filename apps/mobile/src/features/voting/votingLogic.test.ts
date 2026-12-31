import { describe, expect, it } from 'vitest';
import { canSubmit, durationKey, formatClock, formatCost, initialVoteState, MAX_PICKS, priorityOf, togglePick, voteReducer } from './votingLogic';

describe('togglePick (SCRUM-430)', () => {
  it('adds picks in selection order', () => {
    expect(togglePick(togglePick([], 'a'), 'b')).toEqual(['a', 'b']);
  });

  it('ignores a fourth pick', () => {
    const full = ['a', 'b', 'c'];
    expect(MAX_PICKS).toBe(3);
    expect(togglePick(full, 'd')).toEqual(full);
  });

  it('removes a picked program and shifts the later priorities up', () => {
    expect(togglePick(['a', 'b', 'c'], 'a')).toEqual(['b', 'c']);
  });

  it('does not mutate its input', () => {
    const picks = ['a'] as const;
    togglePick(picks, 'b');
    expect(picks).toEqual(['a']);
  });
});

describe('priorityOf and canSubmit', () => {
  it('returns the 1-based priority or null', () => {
    expect(priorityOf(['x', 'y'], 'y')).toBe(2);
    expect(priorityOf(['x', 'y'], 'z')).toBeNull();
  });

  it('needs at least one and at most three picks', () => {
    expect(canSubmit([])).toBe(false);
    expect(canSubmit(['a'])).toBe(true);
    expect(canSubmit(['a', 'b', 'c'])).toBe(true);
    expect(canSubmit(['a', 'b', 'c', 'd'])).toBe(false);
  });
});

describe('voteReducer', () => {
  it('starts selecting with no picks', () => {
    expect(initialVoteState).toEqual({ phase: 'selecting', picks: [] });
  });

  it('refuses to review an empty selection', () => {
    expect(voteReducer(initialVoteState, { type: 'review' })).toBe(initialVoteState);
  });

  it('goes selecting -> confirming -> submitted and keeps the order', () => {
    let state = voteReducer(initialVoteState, { type: 'toggle', id: 'b' });
    state = voteReducer(state, { type: 'toggle', id: 'a' });
    state = voteReducer(state, { type: 'review' });
    expect(state).toEqual({ phase: 'confirming', picks: ['b', 'a'] });
    state = voteReducer(state, { type: 'confirm' });
    expect(state).toEqual({ phase: 'submitted', picks: ['b', 'a'] });
  });

  it('goes back from confirming to selecting without losing picks', () => {
    const confirming = { phase: 'confirming', picks: ['a'] } as const;
    expect(voteReducer(confirming, { type: 'back' })).toEqual({ phase: 'selecting', picks: ['a'] });
  });

  it('ignores toggles and confirm outside their phase', () => {
    const confirming = { phase: 'confirming', picks: ['a'] } as const;
    expect(voteReducer(confirming, { type: 'toggle', id: 'b' })).toBe(confirming);
    expect(voteReducer(initialVoteState, { type: 'confirm' })).toBe(initialVoteState);
  });

  it('cannot leave the submitted phase except by reset', () => {
    const done = { phase: 'submitted', picks: ['a'] } as const;
    expect(voteReducer(done, { type: 'toggle', id: 'b' })).toBe(done);
    expect(voteReducer(done, { type: 'back' })).toBe(done);
    expect(voteReducer(done, { type: 'reset' })).toEqual(initialVoteState);
  });
});

describe('formatCost', () => {
  it('formats US dollars with thousands separators', () => {
    expect(formatCost(120000)).toBe('$120,000');
    expect(formatCost(40000)).toBe('$40,000');
    expect(formatCost(350000)).toBe('$350,000');
  });
});

describe('formatClock and durationKey', () => {
  it('formats audio length as m:ss', () => {
    expect(formatClock(0)).toBe('0:00');
    expect(formatClock(105)).toBe('1:45');
    expect(formatClock(130)).toBe('2:10');
    expect(formatClock(-4)).toBe('0:00');
  });

  it('picks the duration wording', () => {
    expect(durationKey({ value: 1, unit: 'months' })).toBe('duration_month_one');
    expect(durationKey({ value: 1.5, unit: 'months' })).toBe('duration_months');
    expect(durationKey({ value: 3, unit: 'weeks' })).toBe('duration_weeks');
  });
});
