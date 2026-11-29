// REST client for the Baatcheet API (docs/specs/05-api.md).
// Errors are RFC 9457 Problem Details; they become ApiError with the shared error `code`.

const TOKEN_KEY = 'baatcheet.token';
const USER_KEY = 'baatcheet.user';

/** The signed-in user, kept in sessionStorage: gone when the tab closes (06-security §3.2). */
export const session = {
  token: () => sessionStorage.getItem(TOKEN_KEY),
  user() {
    const raw = sessionStorage.getItem(USER_KEY);
    return raw ? JSON.parse(raw) : null;
  },
  save(login) {
    sessionStorage.setItem(TOKEN_KEY, login.accessToken);
    sessionStorage.setItem(USER_KEY, JSON.stringify(login.user));
  },
  clear() {
    sessionStorage.removeItem(TOKEN_KEY);
    sessionStorage.removeItem(USER_KEY);
  },
};

export class ApiError extends Error {
  constructor(status, code, detail, errors = []) {
    super(detail);
    this.status = status;
    this.code = code;
    this.errors = errors;
  }
}

let unauthorizedHandler = () => {};

/** Called when an authenticated request answers 401 (token expired or invalid). */
export function onUnauthorized(handler) {
  unauthorizedHandler = handler;
}

const seg = encodeURIComponent;

async function request(method, path, { body, auth = true, query } = {}) {
  const headers = { Accept: 'application/json' };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (auth) headers.Authorization = `Bearer ${session.token()}`;

  let url = `/api/v1${path}`;
  if (query) {
    const params = new URLSearchParams();
    for (const [key, value] of Object.entries(query)) {
      if (value !== undefined && value !== null) params.set(key, String(value));
    }
    if (params.size > 0) url += `?${params}`;
  }

  let response;
  try {
    response = await fetch(url, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError(0, 'E_NETWORK', 'Cannot reach the server. Check your connection.');
  }
  if (response.status === 204) return null;

  const isJson = (response.headers.get('Content-Type') ?? '').includes('json');
  const data = isJson ? await response.json() : null;
  if (!response.ok) {
    if (response.status === 401 && auth) unauthorizedHandler();
    throw new ApiError(
      response.status,
      data?.code ?? 'E_INTERNAL',
      data?.detail ?? `Request failed (HTTP ${response.status})`,
      data?.errors ?? [],
    );
  }
  return data;
}

export const api = {
  register: (username, password, displayName) =>
    request('POST', '/auth/register', {
      auth: false,
      body: { username, password, displayName: displayName || null },
    }),
  login: (username, password) =>
    request('POST', '/auth/login', { auth: false, body: { username, password } }),

  rooms: (scope = 'joined') => request('GET', '/rooms', { query: { scope } }),
  createRoom: (room) => request('POST', '/rooms', { body: room }),
  join: (slug) => request('PUT', `/rooms/${seg(slug)}/members/me`),
  leave: (slug) => request('DELETE', `/rooms/${seg(slug)}/members/me`),
  members: (slug) => request('GET', `/rooms/${seg(slug)}/members`),
  addMember: (slug, username) =>
    request('PUT', `/rooms/${seg(slug)}/members/${seg(username)}`),
  removeMember: (slug, username) =>
    request('DELETE', `/rooms/${seg(slug)}/members/${seg(username)}`),

  dms: () => request('GET', '/dm'),
  openDm: (username) => request('PUT', `/dm/${seg(username)}`),

  /** One history page: { items, nextCursor } (05-api §2.3). */
  history: (slug, { before, after, limit } = {}) =>
    request('GET', `/rooms/${seg(slug)}/messages`, { query: { before, after, limit } }),
};
