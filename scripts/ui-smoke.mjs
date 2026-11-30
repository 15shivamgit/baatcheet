#!/usr/bin/env node
// Browser smoke test of the web UI (T2.11) — the v0.2.0 items of docs/specs/07-testing-strategy.md §10, automated.
//
// Starts the packaged server, drives a real headless Chrome/Edge through the DevTools protocol with two users in two
// tabs (sessionStorage is per tab), kills and restarts the server to check reconnecting, and fails on any console
// error or Content-Security-Policy violation. No npm packages: Node 22+ (built-in WebSocket and fetch).
//
// Usage (jar built with `mvnw package`, PostgreSQL running, e.g. `docker compose up -d --wait postgres`):
//   DB_URL=jdbc:postgresql://127.0.0.1:<port>/baatcheet BROWSER="C:/.../msedge.exe" node scripts/ui-smoke.mjs
// Optional: JAVA (default: java on PATH), SERVER_JAR (default: baatcheet-web/target/baatcheet-web.jar),
//           DB_USER / DB_PASSWORD (default: baatcheet / baatcheet-dev), SCREENSHOTS=<dir> to save PNGs of the
//           main screens. The server uses port 8080.

import { spawn } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { mkdirSync, mkdtempSync, openSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const BASE = 'http://localhost:8080';
const DEBUG_PORT = 9333;
const env = process.env;
if (!env.DB_URL || !env.BROWSER) {
  console.error('Set DB_URL and BROWSER (see the header of this file).');
  process.exit(2);
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const problems = [];
let step = 0;
function log(text) {
  console.log(`[${String(++step).padStart(2, '0')}] ${text}`);
}

// ------------------------------------------------------------------ server

const jwtSecret = randomBytes(48).toString('base64');
const serverLog = join(tmpdir(), `baatcheet-smoke-server-${process.pid}.log`);
let server;
let serverStarts = 0;

async function startServer() {
  server = spawn(env.JAVA ?? 'java', ['-jar', env.SERVER_JAR ?? 'baatcheet-web/target/baatcheet-web.jar'], {
    env: {
      ...env,
      SPRING_DATASOURCE_URL: env.DB_URL,
      SPRING_DATASOURCE_USERNAME: env.DB_USER ?? 'baatcheet',
      SPRING_DATASOURCE_PASSWORD: env.DB_PASSWORD ?? 'baatcheet-dev',
      BAATCHEET_JWT_SECRET: jwtSecret, // same secret across restarts: tokens stay valid
    },
    // Server output goes to a log file (shown when the server does not come up).
    stdio: ['ignore', openSync(serverLog, serverStarts++ === 0 ? 'w' : 'a'), 'inherit'],
  });
  const deadline = Date.now() + 120_000; // a loaded laptop can need ~30 s+ (seen 2026-11-30)
  while (Date.now() < deadline) {
    try {
      const health = await fetch(`${BASE}/actuator/health`);
      if (health.ok) return;
    } catch {
      // not up yet
    }
    await sleep(500);
  }
  const tail = readFileSync(serverLog, 'utf8').split('\n').slice(-25).join('\n');
  throw new Error(`server did not become healthy within 120 s (exit code: ${server.exitCode}). Log tail:\n${tail}`);
}

async function stopServer() {
  if (!server || server.exitCode !== null) return;
  const exited = new Promise((resolve) => server.once('exit', resolve));
  server.kill('SIGKILL'); // a crash, not a graceful shutdown
  await exited;
}

// ------------------------------------------------------------------ browser (Chrome DevTools Protocol)

const profile = mkdtempSync(join(tmpdir(), 'baatcheet-smoke-'));
const browser = spawn(env.BROWSER, [
  '--headless=new',
  `--remote-debugging-port=${DEBUG_PORT}`,
  `--user-data-dir=${profile}`,
  '--no-first-run',
  '--no-default-browser-check',
  'about:blank',
], { stdio: 'ignore' });

class Page {
  #ws;
  #id = 0;
  #calls = new Map();

  static async open(name) {
    const target = await (await fetch(`http://127.0.0.1:${DEBUG_PORT}/json/new?about:blank`, { method: 'PUT' })).json();
    const page = new Page(name);
    await page.#connect(target.webSocketDebuggerUrl);
    return page;
  }

  constructor(name) {
    this.name = name;
  }

  async #connect(url) {
    this.#ws = new WebSocket(url);
    await new Promise((resolve, reject) => {
      this.#ws.onopen = resolve;
      this.#ws.onerror = reject;
    });
    this.#ws.onmessage = (event) => {
      const msg = JSON.parse(event.data);
      if (msg.id && this.#calls.has(msg.id)) {
        const { resolve, reject } = this.#calls.get(msg.id);
        this.#calls.delete(msg.id);
        if (msg.error) reject(new Error(`${this.name}: ${msg.error.message}`));
        else resolve(msg.result);
      } else if (msg.method) {
        this.#event(msg.method, msg.params);
      }
    };
    await this.send('Runtime.enable');
    await this.send('Log.enable');
    await this.send('Page.enable');
  }

  #event(method, params) {
    if (method === 'Runtime.exceptionThrown') {
      problems.push(`${this.name}: uncaught ${params.exceptionDetails.exception?.description ?? params.exceptionDetails.text}`);
    } else if (method === 'Runtime.consoleAPICalled' && params.type === 'error') {
      problems.push(`${this.name}: console.error ${params.args.map((a) => a.value ?? a.description).join(' ')}`);
    } else if (method === 'Log.entryAdded' && params.entry.level === 'error') {
      // Expected network errors: reconnect attempts while the server is down, the 401 of a wrong password.
      if (!this.expectNetworkErrors || !/WebSocket|ERR_CONNECTION_REFUSED|Failed to load/.test(params.entry.text)) {
        problems.push(`${this.name}: ${params.entry.source} ${params.entry.text}`);
      }
    }
  }

  send(method, params = {}) {
    const id = ++this.#id;
    this.#ws.send(JSON.stringify({ id, method, params }));
    return new Promise((resolve, reject) => this.#calls.set(id, { resolve, reject }));
  }

  async eval(expression) {
    const result = await this.send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    if (result.exceptionDetails) {
      throw new Error(`${this.name}: ${result.exceptionDetails.exception?.description ?? result.exceptionDetails.text}`);
    }
    return result.result.value;
  }

  async waitFor(what, expression, timeoutMs = 10_000) {
    const deadline = Date.now() + timeoutMs;
    while (Date.now() < deadline) {
      try {
        const value = await this.eval(expression);
        if (value) return value;
      } catch {
        // page navigating
      }
      await sleep(100);
    }
    throw new Error(`${this.name}: timed out waiting for ${what}`);
  }

  async goto(url) {
    await this.send('Page.navigate', { url });
    await this.waitFor(`load of ${url}`, `document.readyState === 'complete' && location.href.startsWith(${JSON.stringify(url)})`);
  }

  /** Sets a form field the way typing would (fires input events). */
  async fill(selector, value) {
    await this.eval(`(() => { const e = document.querySelector(${JSON.stringify(selector)});
      e.value = ${JSON.stringify(value)}; e.dispatchEvent(new Event('input', { bubbles: true })); })()`);
  }

  async click(selector) {
    await this.waitFor(`clickable ${selector}`, `!!document.querySelector(${JSON.stringify(selector)})`);
    await this.eval(`document.querySelector(${JSON.stringify(selector)}).click()`);
  }

  async submit(selector) {
    await this.eval(`document.querySelector(${JSON.stringify(selector)}).requestSubmit()`);
  }

  text(selector) {
    return this.eval(`document.querySelector(${JSON.stringify(selector)})?.textContent ?? ''`);
  }

  messageTexts() {
    return this.eval(`[...document.querySelectorAll('#message-list .message:not(.pending) .body')].map(e => e.textContent)`);
  }

  async waitForMessage(text, timeoutMs) {
    await this.waitFor(`message "${text}"`,
      `[...document.querySelectorAll('#message-list .message:not(.pending) .body')].some(e => e.textContent === ${JSON.stringify(text)})`,
      timeoutMs);
  }

  /** Saves a PNG of the page if SCREENSHOTS is set (the page is brought to the front first). */
  async screenshot(name) {
    if (!env.SCREENSHOTS) return;
    await this.send('Page.bringToFront');
    await sleep(400);
    const { data } = await this.send('Page.captureScreenshot', { format: 'png' });
    mkdirSync(env.SCREENSHOTS, { recursive: true });
    writeFileSync(join(env.SCREENSHOTS, `${name}.png`), Buffer.from(data, 'base64'));
  }

  async send_(text) {
    await this.fill('#composer-input', text);
    await this.submit('#composer');
  }
}

// ------------------------------------------------------------------ the scenario

const suffix = randomBytes(3).toString('hex');
const alice = `alice_${suffix}`;
const bob = `bob_${suffix}`;
const room = `smoke-${suffix}`;
const PASSWORD = 'correct horse battery';

async function register(page, username) {
  await page.goto(`${BASE}/`);
  await page.click('#tab-register');
  await page.fill('#register-username', username);
  await page.fill('#register-password', PASSWORD);
  await page.submit('#register-form');
  await page.waitFor('the chat page', `location.pathname.endsWith('/app.html') && document.getElementById('me')?.textContent === ${JSON.stringify(username)}`);
  await page.waitFor('the empty state or a room', `!!document.getElementById('chat-title')`);
}

async function main() {
  await startServer();
  log('server started');
  for (let i = 0; i < 50 && !(await fetch(`http://127.0.0.1:${DEBUG_PORT}/json/version`).then((r) => r.ok, () => false)); i++) {
    await sleep(100);
  }

  const a = await Page.open('alice');
  const b = await Page.open('bob');

  // FR-213: register + sign in (each in its own tab: separate sessionStorage).
  await register(a, alice);
  await register(b, bob);
  log('two users registered and signed in');

  // Wrong password shows a clear error on the sign-in page.
  const c = await Page.open('stranger');
  c.expectNetworkErrors = true; // the browser logs the 401 of the failed login
  await c.send('Emulation.setDeviceMetricsOverride', { width: 1200, height: 760, deviceScaleFactor: 1, mobile: false });
  await c.goto(`${BASE}/index.html`);
  await c.fill('#login-username', alice);
  await c.fill('#login-password', 'wrong password!');
  await c.submit('#login-form');
  await c.waitFor('a login error', `!document.getElementById('auth-message').hidden`);
  log(`wrong password -> "${await c.text('#auth-message')}"`);
  await c.screenshot('1-sign-in');

  // Create a room, discover and join it.
  await a.click('#new-room-toggle');
  await a.fill('#room-slug', room);
  await a.fill('#room-name', 'Smoke test');
  await a.submit('#new-room-form');
  await a.waitFor('the new room', `document.getElementById('chat-title').textContent === '#${room}'`);
  await b.click('#discover-refresh');
  await b.click(`[aria-label="Join #${room}"]`);
  await b.waitFor('the joined room', `document.getElementById('chat-title').textContent === '#${room}'`);
  await a.waitFor('the member.joined notice', `[...document.querySelectorAll('.notice-line')].some(e => e.textContent === '${bob} joined')`);
  log('room created, discovered and joined; member.joined shown live');

  // Real-time messages both ways; markup is shown as text (XSS, 04-protocol §3.4 rule 5).
  const markup = 'hello <b>bob</b> <img src=x onerror="window.pwned=1">';
  await a.send_(markup);
  await a.waitForMessage(markup);
  await b.waitForMessage(markup);
  const injected = await b.eval(`document.querySelectorAll('#message-list img, #message-list b').length + (window.pwned ? 100 : 0)`);
  if (injected !== 0) throw new Error('markup in a message was interpreted as HTML');
  await b.send_('/me waves');
  await a.waitForMessage(`* ${bob} waves`);
  const pending = await a.eval(`document.querySelectorAll('#message-list .pending').length`);
  if (pending !== 0) throw new Error('a message stayed pending after its ack');
  log('messages delivered both ways, /me works, markup rendered as text, no pending left');

  // Typing indicators (T3.01): shown to the other member only, cleared by the message, expire after 5 s.
  const indicator = `document.getElementById('typing-indicator').textContent`;
  await sleep(2100); // past the client's 2 s refresh window from the messages above
  await a.fill('#composer-input', 'typing something');
  await b.waitFor('the typing indicator', `${indicator} === ${JSON.stringify(`${alice} is typing…`)}`);
  if (await a.eval(indicator)) throw new Error('alice sees her own typing indicator');
  await a.submit('#composer');
  await b.waitForMessage('typing something');
  await b.waitFor('the indicator to clear on the message', `${indicator} === ''`);
  await sleep(2100);
  await a.fill('#composer-input', 'half a thought');
  await b.waitFor('the typing indicator again', `${indicator} !== ''`);
  const shownAt = Date.now();
  await b.waitFor('the indicator to expire', `${indicator} === ''`, 9000);
  const expiredAfter = Date.now() - shownAt;
  await a.fill('#composer-input', '');
  if (expiredAfter < 4000 || expiredAfter > 7000) throw new Error(`indicator expired after ${expiredAfter} ms, expected ~5 s`);
  const texts = await b.eval(`import('/js/typing.js').then(m =>
    [['x'], ['x', 'y'], ['x', 'y', 'z'], ['w', 'x', 'y', 'z']].map(m.typingText))`);
  const expected = ['x is typing…', 'x and y are typing…', 'x, y and z are typing…', 'w, x and 2 others are typing…'];
  if (JSON.stringify(texts) !== JSON.stringify(expected)) throw new Error(`typing texts: ${JSON.stringify(texts)}`);
  log(`typing: bob sees "${alice} is typing…", cleared by the message, expires after ${(expiredAfter / 1000).toFixed(1)} s; texts for 1–4 people OK`);

  // DMs: unread badge for a conversation that is not open, then reading it.
  await a.fill('#dm-username', bob);
  await a.submit('#new-dm-form');
  await a.waitFor('the DM', `document.getElementById('chat-title').textContent === ${JSON.stringify(bob)}`);
  await a.send_('a private hello');
  await a.waitForMessage('a private hello');
  await b.waitFor('the DM in bob\'s list with an unread badge', `document.querySelector('#dm-list .badge')?.textContent === '1'`);
  await b.click('#dm-list button.conv');
  await b.waitForMessage('a private hello');
  log('DM opened, unread badge shown, message read');

  // Presence (T3.02): green dots, "online" in the DM header; a second tab of alice closing keeps her online.
  await b.waitFor("alice online in bob's DM list", `!!document.querySelector('#dm-list .presence.online')`);
  await a.waitFor("bob online in alice's DM header", `document.getElementById('chat-subtitle').textContent.endsWith('online')`);
  await c.goto(`${BASE}/index.html`);
  await c.fill('#login-username', alice);
  await c.fill('#login-password', PASSWORD);
  await c.submit('#login-form');
  await c.waitFor("alice's second tab", `location.pathname.endsWith('/app.html') && !!document.getElementById('me')?.textContent`);
  await sleep(1000);
  await c.goto('about:blank'); // closes that tab's WebSocket
  await sleep(1500);
  if (!(await b.eval(`!!document.querySelector('#dm-list .presence.online')`))) {
    throw new Error('closing one of two tabs made alice look offline');
  }
  log('presence: green dot and "online" header; closing one of alice\'s two tabs keeps her online');

  // Read markers (T3.03): the unread count lives on the server - it survives a reload, and reading clears it.
  const reloaded = async (page) => {
    await page.send('Page.reload');
    await page.waitFor('reload', `document.readyState === 'complete' && !!document.getElementById('me')?.textContent`);
  };
  const dmBadge = `document.querySelector('#dm-list .badge')?.textContent ?? ''`;
  await b.click(`#room-list button[data-slug="${room}"]`); // bob looks at the room, not the DM
  await a.send_('read me later');
  await b.waitFor('the DM badge', `${dmBadge} === '1'`);
  await reloaded(b);
  await b.waitFor('the server-side DM badge after a reload', `${dmBadge} === '1'`);
  await b.send('Page.bringToFront'); // a hidden tab never marks anything read - the user has not seen it
  await b.click('#dm-list button.conv');
  await b.waitForMessage('read me later');
  await sleep(1800); // the read marker goes out about a second after the message is seen
  await reloaded(b);
  await b.waitFor('the conversation list', `!!document.querySelector('#dm-list button.conv')`);
  await sleep(500);
  if (await b.eval(dmBadge)) throw new Error('the DM is still unread after reading it and reloading');
  log('read markers: unread badge survives a reload; reading the DM clears it for good');
  await b.send('Emulation.setDeviceMetricsOverride', { width: 1200, height: 760, deviceScaleFactor: 1, mobile: false });
  await b.click(`#room-list button[data-slug="${room}"]`);
  await b.waitForMessage(`* ${bob} waves`);
  await b.screenshot('2-room');

  // Reload: the session survives (sessionStorage) and history is loaded again.
  await a.send('Page.reload');
  await a.waitFor('reload', `document.readyState === 'complete' && !!document.getElementById('me')?.textContent`);
  await a.click(`#room-list button[data-slug="${room}"]`);
  await a.waitForMessage(markup);
  log('reload keeps the session and the history');

  // Infinite scroll: 55 more messages, newest page holds 50, scrolling up loads the rest.
  // Paced at 4/s: the server allows 5 messages per second per user (05-api §3).
  for (let i = 0; i < 55; i++) {
    await a.send_(`bulk ${i}`);
    await sleep(250);
  }
  await a.waitForMessage('bulk 54', 20_000);
  await a.waitFor('all acks', `document.querySelectorAll('#message-list .pending').length === 0`, 20_000);
  await b.send('Page.reload');
  await b.waitFor('reload', `document.readyState === 'complete' && !!document.getElementById('me')?.textContent`);
  await b.click(`#room-list button[data-slug="${room}"]`);
  await b.waitForMessage('bulk 54');
  const firstPage = await b.eval(`document.querySelectorAll('#message-list .message').length`);
  await b.eval(`document.getElementById('messages').scrollTop = 0; document.getElementById('messages').dispatchEvent(new Event('scroll'))`);
  await b.waitFor('older messages', `document.querySelectorAll('#message-list .message').length > ${firstPage}`);
  await b.waitFor('the beginning', `document.getElementById('history-status').textContent.includes('beginning')`);
  const order = await b.eval(`(() => { const ids = [...document.querySelectorAll('#message-list [data-id]')].map(e => Number(e.dataset.id));
    return ids.every((id, i) => i === 0 || id > ids[i - 1]); })()`);
  if (firstPage !== 50 || !order) throw new Error(`newest page had ${firstPage} items, ascending order: ${order}`);
  log('newest page has 50 messages; scrolling up loads older ones, in id order');

  // Rate limit (T2.13): 15 messages at once -> the burst of 10 passes, the rest fail with Retry; retrying later works.
  await sleep(2500); // let the bucket refill
  // All 15 inside the page in one go: sent one CDP call at a time, a loaded machine spreads them over
  // seconds and the bucket refills meanwhile (seen 2026-11-30).
  await a.eval(`(() => {
    const input = document.getElementById('composer-input');
    const form = document.getElementById('composer');
    for (let i = 0; i < 15; i++) {
      input.value = 'burst ' + i;
      input.dispatchEvent(new Event('input', { bubbles: true }));
      form.requestSubmit();
    }
  })()`);
  try {
    await a.waitFor('rate-limited messages', `[...document.querySelectorAll('#message-list .pending.failed .status')]
      .some(e => e.textContent.includes('Slow down'))`);
  } catch (e) {
    const seen = await a.eval(`JSON.stringify({
      pending: [...document.querySelectorAll('#message-list .pending')].map(m => m.textContent.trim().replace(/\s+/g, ' ')),
      last: [...document.querySelectorAll('#message-list .message:not(.pending) .body')].slice(-16).map(m => m.textContent),
      banner: document.getElementById('connection-banner').hidden ? null : document.getElementById('connection-banner').textContent,
      toasts: [...document.querySelectorAll('.toast')].map(m => m.textContent),
    })`).catch(() => 'n/a');
    throw new Error(`${e.message}; page: ${seen}`);
  }
  const failedCount = await a.eval(`document.querySelectorAll('#message-list .pending.failed').length`);
  await sleep(2500);
  while (await a.eval(`!!document.querySelector('#message-list .pending.failed button')`)) {
    await a.click('#message-list .pending.failed button');
    await sleep(300);
  }
  await a.waitFor('all burst messages', `document.querySelectorAll('#message-list .pending').length === 0`, 15_000);
  await b.waitForMessage('burst 14', 15_000);
  log(`15 messages at once: ${failedCount} refused with "Slow down" and Retry; after retrying all were delivered`);

  // 07-testing §10: kill the server -> "reconnecting…" -> restart -> recovers and works again.
  a.expectNetworkErrors = b.expectNetworkErrors = true;
  await stopServer();
  await a.waitFor('the reconnect banner', `!document.getElementById('connection-banner').hidden && document.getElementById('connection-banner').textContent.includes('Reconnecting')`, 30_000);
  log(`server killed -> banner "${await a.text('#connection-banner')}"`);
  // The banner must not push the composer off the screen.
  const composerVisible = await a.eval(`document.getElementById('composer').getBoundingClientRect().bottom <= innerHeight + 1`);
  if (!composerVisible) throw new Error('the reconnect banner pushes the composer off the screen');
  await a.screenshot('3-reconnecting');
  await b.send_('sent while offline');
  await b.waitFor('a failed pending message', `!!document.querySelector('#message-list .pending.failed')`);
  log('a message sent while offline is marked "not delivered" with Retry');
  await startServer();
  await a.waitFor('reconnected', `document.getElementById('connection-banner').hidden || document.getElementById('connection-banner').textContent === 'Reconnected'`, 45_000);
  await b.waitFor('reconnected', `document.getElementById('connection-banner').hidden || document.getElementById('connection-banner').textContent === 'Reconnected'`, 45_000);
  a.expectNetworkErrors = b.expectNetworkErrors = false;
  await b.click('#message-list .pending.failed button');
  try {
    await a.waitForMessage('sent while offline', 15_000);
  } catch (error) {
    const state = (p) => p.eval(`({ banner: document.getElementById('connection-banner').textContent,
      title: document.getElementById('chat-title').textContent,
      pending: [...document.querySelectorAll('#message-list .pending')].map(e => e.className + ': ' + e.textContent),
      last: [...document.querySelectorAll('#message-list .message .body')].slice(-3).map(e => e.textContent) })`);
    console.error('alice:', JSON.stringify(await state(a)), '\nbob:', JSON.stringify(await state(b)));
    throw error;
  }
  await a.send_('back online');
  await b.waitForMessage('back online');
  log('server restarted -> both reconnected; retry delivered the offline message; chat works again');

  // NFR-10: 360 px wide — no horizontal scrolling; the sidebar is a drawer.
  // Background tabs do not run CSS transitions in headless mode: measure in the foreground tab.
  await a.send('Page.bringToFront');
  await a.send('Emulation.setDeviceMetricsOverride', { width: 360, height: 740, deviceScaleFactor: 2, mobile: true });
  await a.waitFor('the closed drawer', `getComputedStyle(document.getElementById('sidebar')).visibility === 'hidden'`, 3000)
    .catch(() => {});
  const narrow = await a.eval(`({ overflow: document.documentElement.scrollWidth > 360,
    drawerHidden: getComputedStyle(document.getElementById('sidebar')).visibility === 'hidden',
    menu: getComputedStyle(document.getElementById('menu-toggle')).display !== 'none' })`);
  await a.screenshot('4-mobile-chat');
  await a.click('#menu-toggle');
  await a.waitFor('the open drawer', `getComputedStyle(document.getElementById('sidebar')).visibility === 'visible'`);
  await a.screenshot('5-mobile-drawer');
  if (narrow.overflow || !narrow.drawerHidden || !narrow.menu) throw new Error(`360 px layout: ${JSON.stringify(narrow)}`);
  log('360 px: no horizontal scroll, sidebar is a closed drawer that opens from the menu button');

  if (problems.length) throw new Error(`browser problems:\n  ${problems.join('\n  ')}`);
  log('no console errors and no CSP violations');
}

let failed = false;
try {
  await main();
  console.log('UI smoke test passed');
} catch (error) {
  failed = true;
  console.error(`UI smoke test FAILED: ${error.message}`);
  if (problems.length) console.error(`browser problems:\n  ${problems.join('\n  ')}`);
} finally {
  await stopServer();
  browser.kill();
  await sleep(500);
  try {
    rmSync(profile, { recursive: true, force: true });
  } catch {
    // the browser may still hold files on Windows
  }
}
process.exit(failed ? 1 : 0);
