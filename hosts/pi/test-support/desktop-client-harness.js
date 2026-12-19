/**
 * Node transport for the shared desktop client state machine.
 *
 * The browser transport lives in web/app.js (same-origin fetch + WebSocket).
 * Tests use this transport so the exact same DesktopClient protocol logic runs
 * against a real loopback host.
 */

export function createNodeTransport({ baseUrl, wsUrl, pin }) {
  return {
    async open({ onMessage, onClose, onError }) {
      const response = await fetch(`${baseUrl}/agentlan/v1/login`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ pin }),
      });
      if (!response.ok) {
        let message = `Login failed (${response.status}).`;
        try {
          const body = await response.json();
          if (body && typeof body.message === 'string') message = body.message;
        } catch {
          // keep generic message
        }
        const error = new Error(message);
        error.status = response.status;
        throw error;
      }
      const setCookies = typeof response.headers.getSetCookie === 'function' ? response.headers.getSetCookie() : [];
      let cookie = null;
      for (const header of setCookies) {
        const match = /^agentlan_session=([^;]+)/.exec(header);
        if (match) cookie = `agentlan_session=${match[1]}`;
      }
      const ws = new WebSocket(wsUrl, cookie ? { headers: { Cookie: cookie } } : undefined);
      await new Promise((resolve, reject) => {
        const onOpen = () => {
          ws.removeEventListener('error', onErrorEvent);
          resolve();
        };
        const onErrorEvent = () => {
          ws.removeEventListener('open', onOpen);
          reject(new Error('WebSocket connection failed.'));
        };
        ws.addEventListener('open', onOpen, { once: true });
        ws.addEventListener('error', onErrorEvent, { once: true });
      });
      ws.addEventListener('message', (event) => {
        let message;
        try {
          message = JSON.parse(String(event.data));
        } catch {
          return;
        }
        onMessage(message);
      });
      ws.addEventListener('close', (event) => onClose?.({ code: event.code, reason: event.reason }));
      ws.addEventListener('error', () => onError?.(new Error('WebSocket error.')));
      return {
        raw: ws,
        send(text) {
          ws.send(text);
        },
        close() {
          try {
            ws.close();
          } catch {
            // ignore
          }
        },
      };
    },
  };
}
