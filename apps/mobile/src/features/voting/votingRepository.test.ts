import { describe, expect, it } from 'vitest';
import { es } from '../../i18n/es';
import { createInMemoryVotingRepository } from './votingRepository';

describe('in-memory voting repository (mock, SCRUM-430)', () => {
  it('lists the six programs in the reference order', () => {
    const ids = createInMemoryVotingRepository().listPrograms().map((p) => p.id);
    expect(ids).toEqual(['roads', 'health', 'education', 'environment', 'security', 'production']);
  });

  it('has translated text for every program, project and the active vote', () => {
    const repo = createInMemoryVotingRepository();
    for (const program of repo.listPrograms()) {
      expect(es[program.title]).toBeTruthy();
      expect(es[program.description]).toBeTruthy();
      expect(program.projects.length).toBeGreaterThan(0);
      for (const project of program.projects) expect(es[project.name]).toBeTruthy();
    }
    expect(es[repo.getActiveVote().title]).toBeTruthy();
    for (const entry of repo.listHistory()) expect(es[entry.title]).toBeTruthy();
  });

  it('finds a program by id and returns undefined otherwise', () => {
    const repo = createInMemoryVotingRepository();
    expect(repo.getProgram('health')?.id).toBe('health');
    expect(repo.getProgram('nope')).toBeUndefined();
  });

  it('records a vote in memory and then refuses a second one', () => {
    const repo = createInMemoryVotingRepository();
    expect(repo.hasVoted()).toBe(false);
    repo.submitVote(['roads', 'health']);
    expect(repo.hasVoted()).toBe(true);
    expect(() => repo.submitVote(['roads'])).toThrow();
  });

  it('rejects empty, unknown and repeated picks', () => {
    const repo = createInMemoryVotingRepository();
    expect(() => repo.submitVote([])).toThrow();
    expect(() => repo.submitVote(['nope'])).toThrow();
    expect(() => repo.submitVote(['roads', 'roads'])).toThrow();
    expect(repo.hasVoted()).toBe(false);
  });

  it('keeps separate instances independent', () => {
    const a = createInMemoryVotingRepository();
    a.submitVote(['roads']);
    expect(createInMemoryVotingRepository().hasVoted()).toBe(false);
  });
});
