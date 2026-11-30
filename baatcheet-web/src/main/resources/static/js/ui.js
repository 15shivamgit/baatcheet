// The chat screen (app.html): sidebar, conversation view, composer (FR-213, NFR-10).
//
// Client rules from 04-protocol §3.4:
//  1. after a reconnect, fetch what was missed with ?after=<last id> (gap fill);
//  2. keep messages in ascending id order and drop duplicates by id;
//  3. show a sent message as pending until its ack; mark it failed after 10 s, retry keeps the clientMsgId;
//  5. user content is only ever rendered with textContent — this file never uses innerHTML.
import { api, onUnauthorized, session } from './api.js';
import { Realtime } from './realtime.js';
import { TYPING_EXPIRES_MS, TYPING_REFRESH_MS, typingText } from './typing.js';

const PAGE_SIZE = 50;
const GAP_FILL_PAGE = 100;
const GAP_FILL_MAX_PAGES = 10;
const ACK_TIMEOUT_MS = 10000;
const NOT_RETRYABLE = new Set(['E_MESSAGE_INVALID', 'E_BAD_ARGS', 'E_ROOM_NOT_FOUND', 'E_NOT_IN_ROOM']);

const me = session.user();
const token = session.token();
if (!me || !token) location.replace('index.html');

// ---------------------------------------------------------------- DOM helpers

const $ = (id) => document.getElementById(id);

/** Creates an element; text always goes through textContent. */
function el(tag, { className, text, attrs } = {}, ...children) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  for (const [name, value] of Object.entries(attrs ?? {})) node.setAttribute(name, value);
  node.append(...children.filter(Boolean));
  return node;
}

const dom = {
  me: $('me'),
  roomList: $('room-list'),
  dmList: $('dm-list'),
  discoverList: $('discover-list'),
  title: $('chat-title'),
  subtitle: $('chat-subtitle'),
  messages: $('messages'),
  list: $('message-list'),
  historyStatus: $('history-status'),
  composer: $('composer'),
  input: $('composer-input'),
  banner: $('connection-banner'),
  toast: $('toast'),
  leave: $('leave-room'),
  membersToggle: $('members-toggle'),
  membersPanel: $('members-panel'),
  memberList: $('member-list'),
  addMemberForm: $('add-member-form'),
  newRoomToggle: $('new-room-toggle'),
  newRoomForm: $('new-room-form'),
  newDmForm: $('new-dm-form'),
  menuToggle: $('menu-toggle'),
  emptyState: $('empty-state'),
  typing: $('typing-indicator'),
};

// ---------------------------------------------------------------- state

const state = {
  /** slug → RoomDto plus kind: 'room' | 'dm' */
  conversations: new Map(),
  /** slug → { messages: Map<id, message>, cursor, hasOlder, loaded, loading } */
  histories: new Map(),
  /** clientMsgId → { slug, content, type, status, error, retryable, timer } */
  pending: new Map(),
  unread: new Map(),
  /** slug -> Map(username -> expiry timer): who is typing where (T3.01) */
  typing: new Map(),
  /** slug -> highest message id we told the server we have read (T3.03) */
  readSent: new Map(),
  /** username -> { online, lastSeenAt } from DTOs and live presence events (T3.02) */
  presence: new Map(),
  /** our own typing state: the conversation we last said "typing" in, and when */
  typingSent: { slug: null, at: 0 },
  active: null,
  connectedOnce: false,
};

function history(slug) {
  let h = state.histories.get(slug);
  if (!h) {
    h = { messages: new Map(), cursor: null, hasOlder: false, loaded: false, loading: false };
    state.histories.set(slug, h);
  }
  return h;
}

function lastId(h) {
  let max = 0;
  for (const id of h.messages.keys()) max = Math.max(max, id);
  return max;
}

/** crypto.randomUUID needs a secure context; plain http on a LAN address is not one. */
function newClientMsgId() {
  if (crypto.randomUUID) return crypto.randomUUID();
  const b = crypto.getRandomValues(new Uint8Array(16));
  b[6] = (b[6] & 0x0f) | 0x40;
  b[8] = (b[8] & 0x3f) | 0x80;
  const hex = [...b].map((x) => x.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

// ---------------------------------------------------------------- feedback

let toastTimer;
function toast(text) {
  dom.toast.textContent = text;
  dom.toast.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => (dom.toast.hidden = true), 6000);
}

async function attempt(action) {
  try {
    return await action();
  } catch (error) {
    toast(error.message);
    return undefined;
  }
}

let countdown;
function banner(text, kind) {
  clearInterval(countdown);
  dom.banner.textContent = text;
  dom.banner.className = `banner ${kind}`;
  dom.banner.hidden = !text;
}

// ---------------------------------------------------------------- sidebar

function displayName(c) {
  return c.kind === 'dm' ? c.name : `#${c.slug}`;
}

// ---------------------------------------------------------------- presence (T3.02, FR-302)

const dayFormat = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short' });

/** "online", "last seen today at 10:15", "last seen yesterday at …", "last seen 28 Nov at …". */
function presenceText(p) {
  if (!p) return '';
  if (p.online) return 'online';
  if (!p.lastSeenAt) return 'offline';
  const seen = new Date(p.lastSeenAt);
  const today = new Date();
  const yesterday = new Date(today.getFullYear(), today.getMonth(), today.getDate() - 1);
  const time = timeFormat.format(seen);
  if (seen.toDateString() === today.toDateString()) return `last seen today at ${time}`;
  if (seen.toDateString() === yesterday.toDateString()) return `last seen yesterday at ${time}`;
  return `last seen ${dayFormat.format(seen)} at ${time}`;
}

function rememberPresence(username, online, lastSeenAt) {
  state.presence.set(username, { online, lastSeenAt });
}

/** A green or grey dot; the text is for screen readers. */
function presenceDot(username) {
  const p = state.presence.get(username);
  return el('span', {
    className: `presence ${p?.online ? 'online' : 'offline'}`,
    attrs: { role: 'img', 'aria-label': p?.online ? 'online' : 'offline' },
  });
}

/** username -> highest presence version seen (T3.05): events from different instances can arrive late. */
const presenceVersions = new Map();

function onPresence(e) {
  const { username, version } = e.data;
  if (version !== undefined) {
    if (version <= (presenceVersions.get(username) ?? 0)) return; // older than what we know
    presenceVersions.set(username, version);
  }
  rememberPresence(username, e.type === 'presence.online', e.data.lastSeenAt ?? state.presence.get(username)?.lastSeenAt ?? null);
  renderSidebar();
  const active = state.conversations.get(state.active);
  if (active?.peer?.username === username) renderHeader();
  if (!dom.membersPanel.hidden && dom.memberList.querySelector(`[data-username="${username}"]`)) void renderMembers();
}

function conversationButton(c) {
  const unread = state.unread.get(c.slug) ?? 0;
  const button = el('button', {
    className: 'conv',
    attrs: { type: 'button', 'data-slug': c.slug },
  });
  if (c.kind === 'dm' && c.peer) button.append(presenceDot(c.peer.username));
  button.append(el('span', { className: 'conv-name', text: displayName(c) }));
  if (c.kind === 'room' && c.type === 'PRIVATE') {
    button.append(el('span', { className: 'tag', text: 'private' }));
  }
  if (unread > 0) {
    button.append(
      el('span', {
        className: 'badge',
        text: unread > 99 ? '99+' : String(unread),
        attrs: { 'aria-label': `${unread} unread` },
      }),
    );
  }
  if (c.slug === state.active) button.setAttribute('aria-current', 'page');
  button.addEventListener('click', () => openConversation(c.slug));
  return el('li', {}, button);
}

function renderSidebar() {
  const all = [...state.conversations.values()];
  const rooms = all.filter((c) => c.kind === 'room').sort((a, b) => a.slug.localeCompare(b.slug));
  const dms = all.filter((c) => c.kind === 'dm');
  dom.roomList.replaceChildren(...rooms.map(conversationButton));
  dom.dmList.replaceChildren(...dms.map(conversationButton));
  if (rooms.length === 0) dom.roomList.append(el('li', { className: 'muted', text: 'No rooms yet' }));
  if (dms.length === 0) dom.dmList.append(el('li', { className: 'muted', text: 'No conversations yet' }));
}

async function refreshConversations() {
  const [rooms, dms] = await Promise.all([api.rooms('joined'), api.dms()]);
  const next = new Map();
  for (const r of rooms) next.set(r.slug, { ...r, kind: 'room' });
  for (const d of dms) {
    next.set(d.slug, { ...d, kind: 'dm' });
    if (d.peer) rememberPresence(d.peer.username, d.peer.online, d.peer.lastSeenAt);
  }
  for (const slug of state.conversations.keys()) {
    if (!next.has(slug)) forget(slug);
  }
  for (const [slug, c] of next) {
    // Room messages come on the room topic; DM messages on /user/queue/dm. Both have a typing topic.
    realtime.watchRoom(slug, { messages: c.kind === 'room' });
    state.conversations.set(slug, c);
    // The server keeps the unread count (T3.03): right after a reload and on every device.
    if (slug !== state.active) {
      if (c.unreadCount > 0) state.unread.set(slug, c.unreadCount);
      else state.unread.delete(slug);
    }
  }
  renderSidebar();
  if (state.active && state.conversations.has(state.active)) renderHeader();
}

async function refreshDiscover() {
  const rooms = await attempt(() => api.rooms('public'));
  if (!rooms) return;
  const open = rooms.filter((r) => !r.joined);
  dom.discoverList.replaceChildren(
    ...open.map((r) => {
      const join = el('button', {
        className: 'secondary small',
        text: 'Join',
        attrs: { type: 'button', 'aria-label': `Join #${r.slug}` },
      });
      join.addEventListener('click', async () => {
        if ((await attempt(() => api.join(r.slug))) === undefined) return;
        await refreshConversations();
        await refreshDiscover();
        await openConversation(r.slug);
      });
      const label = el('span', { className: 'conv-name', text: `#${r.slug}` });
      const count = el('span', { className: 'muted small', text: `${r.memberCount}` });
      return el('li', { className: 'discover-item', attrs: { title: r.description ?? r.name } }, label, count, join);
    }),
  );
  if (open.length === 0) {
    dom.discoverList.append(el('li', { className: 'muted', text: 'You have joined every public room' }));
  }
}

/** A conversation we are no longer part of (left, removed, or gone after a refresh). */
function forget(slug) {
  realtime.unwatchRoom(slug);
  state.conversations.delete(slug);
  state.histories.delete(slug);
  state.unread.delete(slug);
  clearTyping(slug);
  if (state.active === slug) showEmpty();
}

// ---------------------------------------------------------------- typing (T3.01, FR-301)

function renderTyping() {
  const names = [...(state.typing.get(state.active)?.keys() ?? [])];
  dom.typing.textContent = typingText(names);
}

function stopTypingIndicator(slug, username) {
  const people = state.typing.get(slug);
  if (!people?.has(username)) return;
  clearTimeout(people.get(username));
  people.delete(username);
  if (slug === state.active) renderTyping();
}

function clearTyping(slug) {
  for (const timer of state.typing.get(slug)?.values() ?? []) clearTimeout(timer);
  state.typing.delete(slug);
}

/** A typing event from the server; our own come back too (topic broadcast) and are ignored. */
function onTyping(e) {
  const { username, typing } = e.data;
  if (username === me.username || !state.conversations.has(e.room)) return;
  if (!typing) {
    stopTypingIndicator(e.room, username);
    return;
  }
  let people = state.typing.get(e.room);
  if (!people) state.typing.set(e.room, (people = new Map()));
  clearTimeout(people.get(username));
  people.set(username, setTimeout(() => stopTypingIndicator(e.room, username), TYPING_EXPIRES_MS));
  if (e.room === state.active) renderTyping();
}

/** Tell the others we stopped typing (sent message, emptied the box, switched conversation). */
function sendTypingStopped() {
  const { slug } = state.typingSent;
  if (slug) realtime.sendTyping(slug, false);
  state.typingSent = { slug: null, at: 0 };
}

/** Called on every keystroke: "typing" at most once per 2 s while there is text. */
function composerChanged() {
  const hasText = dom.input.value.trim().length > 0;
  if (!hasText) {
    sendTypingStopped();
    return;
  }
  const now = Date.now();
  const { slug, at } = state.typingSent;
  if (slug === state.active && now - at < TYPING_REFRESH_MS) return;
  if (slug && slug !== state.active) sendTypingStopped();
  if (realtime.sendTyping(state.active, true)) state.typingSent = { slug: state.active, at: now };
}

// ---------------------------------------------------------------- conversation view

function renderHeader() {
  const c = state.conversations.get(state.active);
  if (!c) return;
  dom.title.textContent = displayName(c);
  if (c.kind === 'dm') {
    const peer = c.peer && state.presence.get(c.peer.username);
    dom.subtitle.textContent = peer ? `Direct message · ${presenceText(peer)}` : 'Direct message';
  } else {
    const members = `${c.memberCount} member${c.memberCount === 1 ? '' : 's'}`;
    dom.subtitle.textContent = c.description ? `${members} · ${c.description}` : members;
  }
  dom.leave.hidden = c.kind === 'dm';
  dom.membersToggle.hidden = false;
}

function showEmpty() {
  state.active = null;
  dom.title.textContent = 'Select a conversation';
  dom.subtitle.textContent = '';
  dom.list.replaceChildren();
  dom.historyStatus.textContent = '';
  dom.composer.hidden = true;
  dom.typing.textContent = '';
  dom.leave.hidden = true;
  dom.membersToggle.hidden = true;
  closeMembers();
  dom.emptyState.hidden = false;
  renderSidebar();
}

async function openConversation(slug) {
  if (!state.conversations.has(slug)) return;
  if (state.typingSent.slug && state.typingSent.slug !== slug) sendTypingStopped();
  state.active = slug;
  state.unread.delete(slug);
  document.body.classList.remove('sidebar-open');
  dom.menuToggle.setAttribute('aria-expanded', 'false');
  dom.emptyState.hidden = true;
  closeMembers();
  renderHeader();
  renderSidebar();
  dom.composer.hidden = false;
  renderTyping();

  const h = history(slug);
  renderConversation();
  if (!h.loaded) await loadNewest(slug);
  if (state.active === slug) {
    scrollToBottom();
    scheduleMarkRead();
    if (window.matchMedia('(min-width: 721px)').matches) dom.input.focus();
  }
}

function renderConversation() {
  const h = history(state.active);
  dom.messages.setAttribute('aria-busy', 'true');
  const items = [...h.messages.values()].sort((a, b) => a.id - b.id).map(messageElement);
  const pending = [...state.pending.entries()]
    .filter(([, p]) => p.slug === state.active)
    .map(([id, p]) => pendingElement(id, p));
  dom.list.replaceChildren(...items, ...pending);
  updateHistoryStatus();
  dom.messages.setAttribute('aria-busy', 'false');
}

function updateHistoryStatus() {
  const h = history(state.active);
  if (h.loading) dom.historyStatus.textContent = 'Loading messages…';
  else if (!h.loaded) dom.historyStatus.textContent = '';
  else if (h.hasOlder) dom.historyStatus.textContent = 'Scroll up for older messages';
  else if (h.messages.size === 0) dom.historyStatus.textContent = 'No messages yet. Say hello!';
  else dom.historyStatus.textContent = 'This is the beginning of the conversation';
}

const timeFormat = new Intl.DateTimeFormat(undefined, { hour: '2-digit', minute: '2-digit' });
const dateTimeFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

function messageElement(m) {
  const own = m.sender === me.username;
  const kind = m.type.toLowerCase();
  const li = el('li', {
    className: `message ${kind}${own ? ' own' : ''}`,
    attrs: { 'data-id': String(m.id), 'data-sort': String(m.id) },
  });
  const created = new Date(m.createdAt);
  const time = el('time', {
    text: timeFormat.format(created),
    attrs: { datetime: m.createdAt, title: dateTimeFormat.format(created) },
  });
  if (m.type === 'SYSTEM') {
    li.append(el('p', { className: 'body', text: m.content }), time);
  } else if (m.type === 'ACTION') {
    li.append(el('p', { className: 'body', text: `* ${m.sender ?? 'someone'} ${m.content}` }), time);
  } else {
    li.append(
      el('div', { className: 'meta' }, el('span', { className: 'sender', text: m.sender ?? '(deleted user)' }), time),
      el('p', { className: 'body', text: m.deleted ? '(message deleted)' : m.content }),
    );
  }
  return li;
}

function pendingElement(clientMsgId, p) {
  const li = el('li', {
    className: `message own pending ${p.status}${p.type === 'ACTION' ? ' action' : ''}`,
    attrs: { 'data-client-id': clientMsgId, 'data-sort': String(Number.MAX_SAFE_INTEGER) },
  });
  const body = p.type === 'ACTION' ? `* ${me.username} ${p.content}` : p.content;
  const status = el('p', {
    className: 'status',
    text: p.status === 'failed' ? `Not delivered: ${p.error}` : 'Sending…',
  });
  li.append(el('p', { className: 'body', text: body }), status);
  if (p.status === 'failed') {
    const actions = el('div', { className: 'pending-actions' });
    if (p.retryable) {
      const retry = el('button', { className: 'link', text: 'Retry', attrs: { type: 'button' } });
      retry.addEventListener('click', () => transmit(clientMsgId));
      actions.append(retry);
    }
    const discard = el('button', { className: 'link', text: 'Discard', attrs: { type: 'button' } });
    discard.addEventListener('click', () => {
      state.pending.delete(clientMsgId);
      li.remove();
    });
    actions.append(discard);
    li.append(actions);
  }
  return li;
}

/** Inserts an element at its place: messages by id, notices after the last message, pending last. */
function place(li) {
  const sort = Number(li.dataset.sort);
  let next = null;
  for (let c = dom.list.lastElementChild; c && Number(c.dataset.sort) > sort; c = c.previousElementSibling) {
    next = c;
  }
  dom.list.insertBefore(li, next);
}

function nearBottom() {
  const box = dom.messages;
  return box.scrollHeight - box.scrollTop - box.clientHeight < 120;
}

function scrollToBottom() {
  dom.messages.scrollTop = dom.messages.scrollHeight;
}

// ---------------------------------------------------------------- history

function store(slug, messages, { authoritative = true } = {}) {
  const h = history(slug);
  for (const m of messages) {
    if (!authoritative && h.messages.has(m.id)) continue;
    h.messages.set(m.id, m);
  }
}

async function loadNewest(slug) {
  const h = history(slug);
  h.loading = true;
  if (state.active === slug) updateHistoryStatus();
  try {
    const page = await api.history(slug, { limit: PAGE_SIZE });
    h.messages.clear();
    store(slug, page.items);
    h.cursor = page.nextCursor;
    h.hasOlder = page.nextCursor !== null;
    h.loaded = true;
  } catch (error) {
    toast(error.message);
  } finally {
    h.loading = false;
  }
  if (state.active === slug) renderConversation();
}

async function loadOlder() {
  const slug = state.active;
  const h = slug && history(slug);
  if (!h || !h.loaded || !h.hasOlder || h.loading) return;
  h.loading = true;
  updateHistoryStatus();
  try {
    const page = await api.history(slug, { before: h.cursor, limit: PAGE_SIZE });
    store(slug, page.items);
    h.cursor = page.nextCursor;
    h.hasOlder = page.nextCursor !== null;
    if (state.active === slug) {
      // Keep the visible messages where they are while older ones appear above them.
      const fromBottom = dom.messages.scrollHeight - dom.messages.scrollTop;
      dom.messages.setAttribute('aria-busy', 'true');
      for (const m of page.items) {
        if (!dom.list.querySelector(`[data-id="${m.id}"]`)) place(messageElement(m));
      }
      dom.messages.scrollTop = dom.messages.scrollHeight - fromBottom;
      dom.messages.setAttribute('aria-busy', 'false');
    }
  } catch (error) {
    toast(error.message);
  } finally {
    h.loading = false;
    if (state.active === slug) updateHistoryStatus();
  }
}

/** §3.4 rule 1: after a reconnect, fetch everything newer than what we have. */
async function fillGaps() {
  for (const [slug, h] of state.histories) {
    if (!h.loaded) continue;
    let after = lastId(h);
    let complete = false;
    try {
      for (let i = 0; i < GAP_FILL_MAX_PAGES; i++) {
        const page = await api.history(slug, { after, limit: GAP_FILL_PAGE });
        // Unread counts were just re-read from the server (onConnected refreshes first): don't add.
        for (const m of page.items) messageArrived(slug, m, { countUnread: false });
        if (page.nextCursor === null) {
          complete = true;
          break;
        }
        after = page.nextCursor;
      }
    } catch {
      continue; // e.g. no longer a member; the conversation list refresh handles that
    }
    if (!complete) {
      h.loaded = false; // too much missed: reload the newest page when shown
      if (state.active === slug) await loadNewest(slug);
    }
  }
}

// ---------------------------------------------------------------- incoming events

function fromEvent(e) {
  return {
    id: e.data.id,
    room: e.room,
    sender: e.data.sender,
    type: e.data.type,
    content: e.data.content,
    createdAt: e.data.createdAt,
    deleted: false,
  };
}

function messageArrived(slug, m, { authoritative = true, countUnread = true } = {}) {
  const h = history(slug);
  const known = h.messages.has(m.id);
  if (h.loaded) store(slug, [m], { authoritative });
  if (slug === state.active && h.loaded) {
    const existing = dom.list.querySelector(`[data-id="${m.id}"]`);
    if (existing && authoritative) {
      existing.replaceWith(messageElement(h.messages.get(m.id)));
    } else if (!existing) {
      const follow = nearBottom() || m.sender === me.username;
      place(messageElement(h.messages.get(m.id)));
      if (follow) scrollToBottom();
      if (follow) scheduleMarkRead();
    }
    updateHistoryStatus();
  } else if (!known && countUnread && m.sender !== me.username) {
    state.unread.set(slug, (state.unread.get(slug) ?? 0) + 1);
    renderSidebar();
  }
}

// ---------------------------------------------------------------- read markers (T3.03, FR-303)

let markReadTimer;

/**
 * Tell the server, at most once a second, that the open conversation is read up to its newest
 * message — only while the tab is visible and the user is at the bottom (has seen it).
 */
function scheduleMarkRead() {
  clearTimeout(markReadTimer);
  markReadTimer = setTimeout(() => {
    const slug = state.active;
    if (!slug || document.visibilityState !== 'visible' || !nearBottom()) return;
    const h = history(slug);
    const newest = lastId(h);
    if (!h.loaded || newest <= (state.readSent.get(slug) ?? 0)) return;
    if (realtime.sendReadMarker(slug, newest)) state.readSent.set(slug, newest);
  }, 1000);
}

/** read.updated: another tab (or device) read this conversation — drop its badge here too. */
function onNotification(e) {
  if (e.type !== 'read.updated') return;
  const { room, lastReadMessageId } = e.data;
  state.readSent.set(room, Math.max(state.readSent.get(room) ?? 0, lastReadMessageId));
  const h = state.histories.get(room);
  const left = h?.loaded
    ? [...h.messages.values()].filter((m) => m.id > lastReadMessageId && m.sender !== me.username).length
    : 0;
  if (left > 0) state.unread.set(room, left);
  else state.unread.delete(room);
  renderSidebar();
}

function notice(text) {
  const li = el('li', {
    className: 'notice-line',
    text,
    attrs: { 'data-sort': String(lastId(history(state.active)) + 0.5) },
  });
  place(li);
  if (nearBottom()) scrollToBottom();
}

async function onEvent(e) {
  if (e.type === 'message.created') {
    // A new DM: the refreshed list already counts this message as unread (server-side count).
    const isNew = !state.conversations.has(e.room);
    if (isNew) await attempt(refreshConversations);
    stopTypingIndicator(e.room, e.data.sender); // their message is here: no longer "typing"
    messageArrived(e.room, fromEvent(e), { countUnread: !isNew });
    return;
  }
  const c = state.conversations.get(e.room);
  if (!c) return;
  if (e.type === 'member.joined') {
    c.memberCount += 1;
    if (e.room === state.active) {
      renderHeader();
      notice(`${e.data.displayName} joined`);
    }
  } else if (e.type === 'member.left') {
    if (e.data.username === me.username) {
      const removed = e.data.reason === 'removed';
      forget(e.room);
      renderSidebar();
      if (removed) toast(`You were removed from #${e.room}`);
      return;
    }
    c.memberCount = Math.max(0, c.memberCount - 1);
    if (e.room === state.active) {
      renderHeader();
      notice(`${e.data.username} ${e.data.reason === 'removed' ? 'was removed' : 'left'}`);
    }
  }
}

// ---------------------------------------------------------------- sending

function replacePending(clientMsgId) {
  const p = state.pending.get(clientMsgId);
  const old = dom.list.querySelector(`[data-client-id="${clientMsgId}"]`);
  if (p && p.slug === state.active) {
    const fresh = pendingElement(clientMsgId, p);
    if (old) old.replaceWith(fresh);
    else place(fresh);
  } else {
    old?.remove();
  }
}

function markFailed(clientMsgId, error, retryable) {
  const p = state.pending.get(clientMsgId);
  if (!p) return;
  clearTimeout(p.timer);
  Object.assign(p, { status: 'failed', error, retryable });
  replacePending(clientMsgId);
}

function transmit(clientMsgId) {
  const p = state.pending.get(clientMsgId);
  if (!p) return;
  Object.assign(p, { status: 'sending', error: null });
  replacePending(clientMsgId);
  const sent = realtime.sendToRoom(p.slug, { clientMsgId, content: p.content, type: p.type });
  if (!sent) {
    markFailed(clientMsgId, 'not connected', true);
    return;
  }
  clearTimeout(p.timer);
  p.timer = setTimeout(() => markFailed(clientMsgId, 'no answer from the server', true), ACK_TIMEOUT_MS);
}

function send(text) {
  const trimmed = text.trim();
  if (!trimmed || !state.active) return;
  const action = /^\/me\s+/i.exec(trimmed);
  const p = {
    slug: state.active,
    type: action ? 'ACTION' : 'TEXT',
    content: action ? trimmed.slice(action[0].length) : trimmed,
    status: 'sending',
    error: null,
    retryable: true,
    timer: null,
  };
  const clientMsgId = newClientMsgId();
  state.pending.set(clientMsgId, p);
  transmit(clientMsgId);
  scrollToBottom();
}

function onAck(ack) {
  const p = state.pending.get(ack.clientMsgId);
  if (!p) return;
  clearTimeout(p.timer);
  state.pending.delete(ack.clientMsgId);
  replacePending(ack.clientMsgId);
  // The broadcast may already be here (then it wins); otherwise show the message right away.
  messageArrived(
    ack.room,
    {
      id: ack.messageId,
      room: ack.room,
      sender: me.username,
      type: p.type,
      content: p.content,
      createdAt: ack.createdAt,
      deleted: false,
    },
    { authoritative: false, countUnread: false },
  );
}

function onError(error) {
  if (error.clientMsgId && state.pending.has(error.clientMsgId)) {
    markFailed(error.clientMsgId, error.message, !NOT_RETRYABLE.has(error.code));
  } else {
    toast(error.message);
  }
}

// ---------------------------------------------------------------- members panel

function closeMembers() {
  dom.membersPanel.hidden = true;
  dom.membersToggle.setAttribute('aria-expanded', 'false');
}

async function renderMembers() {
  const slug = state.active;
  const c = state.conversations.get(slug);
  const members = await attempt(() => api.members(slug));
  if (!members || state.active !== slug) return;
  const owner = c.kind === 'room' && c.role === 'OWNER';
  dom.memberList.replaceChildren(
    ...members.map((m) => {
      rememberPresence(m.username, m.online, m.lastSeenAt);
      const li = el(
        'li',
        { attrs: { 'data-username': m.username } },
        presenceDot(m.username),
        el('span', { text: m.displayName }),
        el('span', { className: 'muted small', text: `${m.username} · ${presenceText(state.presence.get(m.username))}` }),
      );
      if (m.role === 'OWNER') li.append(el('span', { className: 'tag', text: 'owner' }));
      if (owner && m.username !== me.username) {
        const remove = el('button', {
          className: 'link small',
          text: 'Remove',
          attrs: { type: 'button', 'aria-label': `Remove ${m.username}` },
        });
        remove.addEventListener('click', async () => {
          if ((await attempt(() => api.removeMember(slug, m.username))) === undefined) return;
          await renderMembers();
        });
        li.append(remove);
      }
      return li;
    }),
  );
  dom.addMemberForm.hidden = !owner;
}

// ---------------------------------------------------------------- wiring

const realtime = new Realtime(token, {
  async onConnected() {
    const reconnect = state.connectedOnce;
    state.connectedOnce = true;
    if (reconnect) {
      banner('Reconnected', 'ok');
      setTimeout(() => {
        if (realtime.connected) banner('', 'ok');
      }, 2500);
      await attempt(refreshConversations);
      await fillGaps();
    } else {
      banner('', 'ok');
      // Subscriptions are confirmed now; anything sent while the first page of history loaded
      // and the subscriptions were not yet registered is fetched here (T3.05).
      await fillGaps();
    }
  },
  onDisconnected() {
    banner('Connection lost. Reconnecting…', 'warn');
  },
  onReconnecting(delayMs) {
    let left = Math.ceil(delayMs / 1000);
    banner(`Connection lost. Reconnecting in ${left} s…`, 'warn');
    countdown = setInterval(() => {
      left -= 1;
      dom.banner.textContent =
        left > 0 ? `Connection lost. Reconnecting in ${left} s…` : 'Reconnecting…';
      if (left <= 0) clearInterval(countdown);
    }, 1000);
  },
  onEvent: (e) => void onEvent(e),
  onTyping,
  onPresence,
  onNotification,
  onAck,
  onError,
  onUnauthorized: () => signOut('expired'),
});

function signOut(reason) {
  realtime.stop();
  session.clear();
  location.replace(reason ? `index.html?${reason}=1` : 'index.html');
}

onUnauthorized(() => signOut('expired'));

dom.me.textContent = me.displayName ?? me.username;
$('logout').addEventListener('click', () => signOut());

dom.composer.addEventListener('submit', (event) => {
  event.preventDefault();
  send(dom.input.value);
  sendTypingStopped();
  dom.input.value = '';
  dom.input.style.height = '';
});
dom.input.addEventListener('keydown', (event) => {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    dom.composer.requestSubmit();
  }
});
dom.input.addEventListener('input', () => {
  composerChanged();
  dom.input.style.height = 'auto';
  dom.input.style.height = `${Math.min(dom.input.scrollHeight, 160)}px`;
});

dom.messages.addEventListener('scroll', () => {
  if (dom.messages.scrollTop < 80) void loadOlder();
  if (nearBottom()) scheduleMarkRead();
});

dom.leave.addEventListener('click', async () => {
  const slug = state.active;
  if ((await attempt(() => api.leave(slug))) === undefined) return;
  forget(slug);
  renderSidebar();
  void refreshDiscover();
});

dom.membersToggle.addEventListener('click', () => {
  const open = dom.membersPanel.hidden;
  dom.membersPanel.hidden = !open;
  dom.membersToggle.setAttribute('aria-expanded', String(open));
  if (open) void renderMembers();
});

dom.addMemberForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const input = dom.addMemberForm.elements.namedItem('member-username');
  const username = input.value.trim();
  if (!username) return;
  if ((await attempt(() => api.addMember(state.active, username))) === undefined) return;
  input.value = '';
  await renderMembers();
});

dom.newRoomToggle.addEventListener('click', () => {
  const open = dom.newRoomForm.hidden;
  dom.newRoomForm.hidden = !open;
  dom.newRoomToggle.setAttribute('aria-expanded', String(open));
  if (open) dom.newRoomForm.elements.namedItem('room-slug').focus();
});

dom.newRoomForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const field = (name) => dom.newRoomForm.elements.namedItem(name).value.trim();
  const room = await attempt(() =>
    api.createRoom({
      slug: field('room-slug').toLowerCase(),
      name: field('room-name'),
      type: field('room-type'),
    }),
  );
  if (!room) return;
  dom.newRoomForm.reset();
  dom.newRoomForm.hidden = true;
  dom.newRoomToggle.setAttribute('aria-expanded', 'false');
  await refreshConversations();
  await openConversation(room.slug);
});

dom.newDmForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const input = dom.newDmForm.elements.namedItem('dm-username');
  const dm = await attempt(() => api.openDm(input.value.trim()));
  if (!dm) return;
  input.value = '';
  await refreshConversations();
  await openConversation(dm.slug);
});

$('discover-refresh').addEventListener('click', () => void refreshDiscover());

dom.menuToggle.addEventListener('click', () => {
  const open = !document.body.classList.contains('sidebar-open');
  document.body.classList.toggle('sidebar-open', open);
  dom.menuToggle.setAttribute('aria-expanded', String(open));
});
document.addEventListener('keydown', (event) => {
  if (event.key === 'Escape' && document.body.classList.contains('sidebar-open')) {
    document.body.classList.remove('sidebar-open');
    dom.menuToggle.setAttribute('aria-expanded', 'false');
    dom.menuToggle.focus();
  }
});

// Being added to a private room is not pushed yet (Phase 3 notifications): refresh when the tab returns.
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible') {
    void attempt(refreshConversations);
    scheduleMarkRead(); // messages that arrived while the tab was hidden are now seen
  }
});

async function start() {
  showEmpty();
  await attempt(refreshConversations);
  void refreshDiscover();
  realtime.start();
  const first = state.conversations.keys().next();
  if (!first.done) await openConversation(first.value);
}

void start();
