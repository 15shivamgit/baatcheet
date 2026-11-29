// Sign-in and registration page (index.html).
import { api, session } from './api.js';

const message = document.getElementById('auth-message');
const tabs = {
  login: { tab: document.getElementById('tab-login'), form: document.getElementById('login-form') },
  register: {
    tab: document.getElementById('tab-register'),
    form: document.getElementById('register-form'),
  },
};

if (session.token()) location.replace('app.html');

function show(text, kind = 'error') {
  message.textContent = text;
  message.className = `notice ${kind}`;
  message.hidden = !text;
}

function select(name) {
  for (const [key, { tab, form }] of Object.entries(tabs)) {
    const active = key === name;
    tab.setAttribute('aria-selected', String(active));
    tab.tabIndex = active ? 0 : -1;
    form.hidden = !active;
  }
  show('');
  tabs[name].form.querySelector('input').focus();
}

tabs.login.tab.addEventListener('click', () => select('login'));
tabs.register.tab.addEventListener('click', () => select('register'));
// Arrow keys move between tabs (WAI-ARIA tabs pattern).
for (const { tab } of Object.values(tabs)) {
  tab.addEventListener('keydown', (event) => {
    if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
      const next = tab === tabs.login.tab ? 'register' : 'login';
      select(next);
      tabs[next].tab.focus();
    }
  });
}

if (new URLSearchParams(location.search).get('expired')) {
  show('Your session has ended. Please sign in again.', 'info');
}

function describe(error) {
  if (error.errors?.length) {
    return error.errors.map((e) => `${e.field}: ${e.message}`).join('; ');
  }
  return error.message;
}

async function signIn(username, password) {
  const login = await api.login(username, password);
  session.save(login);
  location.replace('app.html');
}

async function submitting(form, action) {
  const button = form.querySelector('button[type=submit]');
  button.disabled = true;
  show('');
  try {
    await action(new FormData(form));
  } catch (error) {
    show(describe(error));
  } finally {
    button.disabled = false;
  }
}

tabs.login.form.addEventListener('submit', (event) => {
  event.preventDefault();
  void submitting(tabs.login.form, (data) =>
    signIn(data.get('username').trim(), data.get('password')),
  );
});

tabs.register.form.addEventListener('submit', (event) => {
  event.preventDefault();
  void submitting(tabs.register.form, async (data) => {
    const username = data.get('username').trim();
    const password = data.get('password');
    await api.register(username, password, data.get('displayName').trim());
    await signIn(username, password);
  });
});
