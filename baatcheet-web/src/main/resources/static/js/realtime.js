// STOMP over WebSocket (docs/specs/04-protocol.md §3). Uses the vendored @stomp/stompjs (global StompJs).
//
// - The token goes in the CONNECT frame, never in the URL (06-security §3.3).
// - On every (re)connect: subscribe to the user queues and all watched rooms (§3.4 rule 1).
// - Reconnect with exponential backoff and jitter: about 1 s, 2 s, 4 s … at most 30 s (§3.4 rule 4).
//   stompjs retries immediately; its async beforeConnect hook does the waiting, because a client that
//   lost its socket stays "active" and would ignore a later activate().

const MIN_DELAY_MS = 1000;
const MAX_DELAY_MS = 30000;

/** Delay before reconnect attempt n (1, 2, …): 2^(n-1) s, capped at 30 s, ±20 % jitter. */
export function backoffDelay(attempt, random = Math.random) {
  const base = Math.min(MAX_DELAY_MS, MIN_DELAY_MS * 2 ** Math.max(0, attempt - 1));
  return Math.min(MAX_DELAY_MS, Math.round(base * (0.8 + 0.4 * random())));
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function parsing(handler) {
  return (frame) => {
    let body;
    try {
      body = JSON.parse(frame.body);
    } catch {
      return; // not one of our JSON events
    }
    handler(body);
  };
}

export class Realtime {
  #client;
  #handlers;
  #rooms = new Map(); // slug -> { messages: boolean }
  #roomSubscriptions = new Map();
  #attempt = 0; // 0: first connection, no waiting
  #receiptSeq = 0;

  /**
   * @param {string} token access token
   * @param {object} handlers onConnected(), onDisconnected(), onReconnecting(delayMs),
   *   onEvent(envelope), onTyping(envelope), onPresence(envelope), onNotification(envelope),
   *   onAck(ack), onError(errorEvent), onUnauthorized()
   */
  constructor(token, handlers) {
    this.#handlers = handlers;
    const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
    this.#client = new StompJs.Client({
      brokerURL: `${scheme}://${location.host}/ws`,
      connectHeaders: { Authorization: `Bearer ${token}` },
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      connectionTimeout: 10000,
      reconnectDelay: 1, // retry at once; beforeConnect waits the backoff delay
      debug: () => {},
      beforeConnect: () => this.#waitBeforeAttempt(),
      onConnect: () => this.#connected(),
      onStompError: (frame) => this.#stompError(frame),
      onWebSocketClose: () => this.#closed(),
    });
  }

  get connected() {
    return this.#client.connected;
  }

  start() {
    this.#client.activate();
  }

  stop() {
    void this.#client.deactivate();
  }

  /**
   * Receive this conversation's events from now on (and after every reconnect): its typing topic
   * always; its message topic only for rooms ({@code messages: false} for DMs, whose messages arrive
   * on /user/queue/dm).
   */
  watchRoom(slug, { messages = true } = {}) {
    this.#rooms.set(slug, { messages });
    if (this.connected) this.#subscribeRoom(slug);
  }

  unwatchRoom(slug) {
    this.#rooms.delete(slug);
    for (const subscription of this.#roomSubscriptions.get(slug) ?? []) subscription.unsubscribe();
    this.#roomSubscriptions.delete(slug);
  }

  /** T3.03: "I have read up to message N"; false if not connected. */
  sendReadMarker(slug, lastReadMessageId) {
    return this.#publish(`/app/rooms/${slug}/read`, { lastReadMessageId });
  }

  /** T3.01: "I am (not) typing" in a room or DM; false if not connected. */
  sendTyping(slug, typing) {
    return this.#publish(`/app/rooms/${slug}/typing`, { typing });
  }

  /** Sends a SendMessage; false if not connected. */
  sendToRoom(slug, message) {
    return this.#publish(`/app/rooms/${slug}/messages`, message);
  }

  #publish(destination, payload) {
    if (!this.connected) return false;
    this.#client.publish({
      destination,
      body: JSON.stringify(payload),
      headers: { 'content-type': 'application/json' },
    });
    return true;
  }

  async #waitBeforeAttempt() {
    if (this.#attempt > 0) {
      const delay = backoffDelay(this.#attempt);
      this.#handlers.onReconnecting(delay);
      await sleep(delay);
    }
    this.#attempt += 1;
  }

  /**
   * Subscribes with a receipt header; the promise resolves when the server confirms that the
   * subscription is registered (T3.05) — only then can a gap fill not miss anything.
   */
  #subscribe(destination, handler, receipts) {
    const id = `sub-${++this.#receiptSeq}`;
    receipts.push(new Promise((resolve) => this.#client.watchForReceipt(id, resolve)));
    return this.#client.subscribe(destination, parsing(handler), { receipt: id });
  }

  #connected() {
    this.#attempt = 1; // the next disconnect waits about 1 s before the first retry
    this.#roomSubscriptions.clear();
    const receipts = [];
    this.#subscribe('/user/queue/acks', this.#handlers.onAck, receipts);
    this.#subscribe('/user/queue/errors', this.#handlers.onError, receipts);
    this.#subscribe('/user/queue/dm', this.#handlers.onEvent, receipts);
    this.#subscribe('/topic/presence', this.#handlers.onPresence, receipts);
    this.#subscribe('/user/queue/notifications', this.#handlers.onNotification, receipts);
    for (const slug of this.#rooms.keys()) this.#subscribeRoom(slug, receipts);
    // Report "connected" once every subscription is registered (or after 5 s, whatever happens).
    const timeout = new Promise((resolve) => setTimeout(resolve, 5000));
    void Promise.race([Promise.all(receipts), timeout]).then(() => {
      if (this.connected) this.#handlers.onConnected();
    });
  }

  #subscribeRoom(slug, receipts = []) {
    if (this.#roomSubscriptions.has(slug)) return;
    const subscriptions = [
      this.#subscribe(`/topic/rooms/${slug}/typing`, this.#handlers.onTyping, receipts),
    ];
    if (this.#rooms.get(slug)?.messages) {
      subscriptions.push(this.#subscribe(`/topic/rooms/${slug}`, this.#handlers.onEvent, receipts));
    }
    this.#roomSubscriptions.set(slug, subscriptions);
  }

  #stompError(frame) {
    if (frame.headers.message === 'E_UNAUTHORIZED') {
      this.stop(); // the token expired: reconnecting cannot help
      this.#handlers.onUnauthorized();
    }
  }

  #closed() {
    this.#roomSubscriptions.clear();
    if (this.#client.active) this.#handlers.onDisconnected();
  }
}
