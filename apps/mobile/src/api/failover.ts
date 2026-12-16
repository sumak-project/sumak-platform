import { SignInFailure } from './session';
import { trimTrailing } from './trimTrailing';

/** Comma-separated list from the build (app.config.js): trimmed, no empties, no duplicates. */
export function parseUrls(raw: string | undefined): string[] {
  const urls = (raw ?? '').split(',').map((u) => trimTrailing(u.trim(), '/')).filter(Boolean);
  return urls.filter((url, index) => urls.indexOf(url) === index);
}

/** Only an unreachable server justifies trying the next address; an answer (even a refusal) does not. */
export const isNetworkFailure = (failure: unknown) => failure instanceof SignInFailure && failure.code === 'error_network';

/**
 * Runs `run` against each base URL in order and returns the first success with the URL that served it.
 * Credentials errors, 403 and other answers stop immediately: the next address is tried on network failure only.
 * The DNS name is always tried first, so clients return to it by themselves once it points to the right place.
 */
export async function withFailover<T>(urls: string[], run: (baseUrl: string) => Promise<T>): Promise<{ baseUrl: string; result: T }> {
  let last: unknown = new SignInFailure('error_network');
  for (const baseUrl of urls) {
    try {
      return { baseUrl, result: await run(baseUrl) };
    } catch (failure) {
      last = failure;
      if (!isNetworkFailure(failure)) throw failure;
    }
  }
  throw last;
}
