import { vi } from 'vitest';

/** Controllable window.matchMedia: `dark` is the current prefers-color-scheme value. */
export function mockMatchMedia(initialDark = false) {
  let dark = initialDark;
  const listeners = new Set<() => void>();
  vi.stubGlobal('matchMedia', (query: string) => ({
    media: query,
    get matches() {
      return query.includes('dark') ? dark : false;
    },
    addEventListener: (_: string, fn: () => void) => listeners.add(fn),
    removeEventListener: (_: string, fn: () => void) => listeners.delete(fn),
    addListener: () => undefined,
    removeListener: () => undefined,
    dispatchEvent: () => false,
    onchange: null,
  }));
  return {
    setDark(value: boolean) {
      dark = value;
      listeners.forEach((fn) => fn());
    },
  };
}

/** A JWT-shaped string with the given claims (unsigned; the UI only reads display claims). */
export function fakeToken(claims: Record<string, unknown>): string {
  const b64 = (o: object) => btoa(JSON.stringify(o)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return `${b64({ alg: 'none' })}.${b64(claims)}.sig`;
}

/** Stubs fetch with a GraphQL responder: receives the parsed body, returns the `data` or throws a status. */
export function mockGraphql(handler: (body: { query: string; variables?: Record<string, unknown> }) => unknown) {
  const fetchMock = vi.fn(async (_url: string, init?: RequestInit) => {
    const body = JSON.parse(String(init?.body ?? '{}'));
    const data = handler(body);
    if (data instanceof Response) return data;
    return new Response(JSON.stringify({ data }), { status: 200, headers: { 'Content-Type': 'application/json' } });
  });
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}
