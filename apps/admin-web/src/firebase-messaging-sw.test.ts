import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { describe, expect, it, vi } from 'vitest';

const source = readFileSync('public/firebase-messaging-sw.js', 'utf8');

describe('web push service worker', () => {
  it.each([
    ['no client', null, false, 0, 1],
    ['hidden', 'hidden', false, 0, 1],
    ['visible unfocused', 'visible', false, 1, 1],
    ['visible focused', 'visible', true, 1, 0],
  ])('%s', async (_name, visibility, focused, toastCount, systemCount) => {
    let push: ((event: unknown) => void) | undefined;
    const postMessage = vi.fn();
    const showNotification = vi.fn().mockResolvedValue(undefined);
    const waitUntil = vi.fn();
    const worker = {
      addEventListener: (type: string, handler: (event: unknown) => void) => {
        if (type === 'push') push = handler;
      },
      clients: {
        matchAll: vi.fn().mockResolvedValue(
          visibility === null ? [] : [{ visibilityState: visibility, focused, postMessage }],
        ),
      },
      registration: { showNotification },
    };
    runInNewContext(source, { self: worker });
    push?.({
      data: { json: () => ({ notification: { title: 'Update', body: 'Ready' } }) },
      waitUntil,
    });
    await waitUntil.mock.calls[0][0];

    expect(postMessage).toHaveBeenCalledTimes(toastCount);
    if (toastCount) expect(postMessage).toHaveBeenCalledWith({ type: 'sumak-push', title: 'Update', body: 'Ready' });
    expect(showNotification).toHaveBeenCalledTimes(systemCount);
    for (const [, options] of showNotification.mock.calls) expect(options).not.toHaveProperty('tag');
  });
});
