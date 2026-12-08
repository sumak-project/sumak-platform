/* Web push service worker. It needs no Firebase configuration or SDK: FCM delivers a standard Web
 * Push message whose JSON body carries `notification` ({title, body}) and optional `data`.
 * With a visible SUMAK tab the message is handed to the page (in-app toast); otherwise the browser
 * notification is shown. Nothing is logged: the payload may carry personal text. */
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()));

function readPayload(event) {
  try {
    const payload = event.data ? event.data.json() : {};
    const notification = payload.notification || {};
    const data = payload.data || {};
    return {
      title: String(notification.title || data.title || 'SUMAK').slice(0, 120),
      body: String(notification.body || data.body || '').slice(0, 400),
    };
  } catch {
    return { title: 'SUMAK', body: '' };
  }
}

self.addEventListener('push', (event) => {
  const message = readPayload(event);
  event.waitUntil(
    self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then((windows) => {
      const visible = windows.filter((client) => client.visibilityState === 'visible');
      if (visible.length) {
        visible.forEach((client) => client.postMessage({ type: 'sumak-push', ...message }));
        return undefined;
      }
      return self.registration.showNotification(message.title, {
        body: message.body,
        icon: '/brand/logo_SUMAK.jpeg',
        tag: 'sumak',
      });
    }),
  );
});

self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  event.waitUntil(
    self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then((windows) => {
      const existing = windows[0];
      return existing ? existing.focus() : self.clients.openWindow('/');
    }),
  );
});
