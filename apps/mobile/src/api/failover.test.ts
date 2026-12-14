import { describe, expect, it, vi } from 'vitest';
import { parseUrls, withFailover } from './failover';
import { SignInFailure } from './session';

describe('parseUrls', () => {
  it('trims, drops empties and duplicates and keeps the order', () => {
    expect(parseUrls(' https://a.example/ ,,https://b.example, https://a.example')).toEqual(['https://a.example', 'https://b.example']);
    expect(parseUrls(undefined)).toEqual([]);
  });
});

describe('withFailover', () => {
  const urls = ['https://dns.example', 'https://fallback.example'];

  it('uses the DNS name when it answers and never touches the fallback', async () => {
    const run = vi.fn().mockResolvedValue('ok');
    expect(await withFailover(urls, run)).toEqual({ baseUrl: urls[0], result: 'ok' });
    expect(run).toHaveBeenCalledTimes(1);
  });

  it('moves to the fallback only on a network failure', async () => {
    const run = vi.fn().mockRejectedValueOnce(new SignInFailure('error_network')).mockResolvedValueOnce('ok');
    expect(await withFailover(urls, run)).toEqual({ baseUrl: urls[1], result: 'ok' });
    expect(run.mock.calls.map((c) => c[0])).toEqual(urls);
  });

  it('stops at once on credentials, forbidden or unexpected answers', async () => {
    for (const code of ['error_credentials', 'error_forbidden', 'error_unexpected'] as const) {
      const run = vi.fn().mockRejectedValue(new SignInFailure(code));
      await expect(withFailover(urls, run)).rejects.toMatchObject({ code });
      expect(run).toHaveBeenCalledTimes(1);
    }
  });

  it('reports the network failure when every address is unreachable', async () => {
    const run = vi.fn().mockRejectedValue(new SignInFailure('error_network'));
    await expect(withFailover(urls, run)).rejects.toMatchObject({ code: 'error_network' });
    expect(run).toHaveBeenCalledTimes(2);
  });
});
