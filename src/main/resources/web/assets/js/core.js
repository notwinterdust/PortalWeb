(() => {
  'use strict';

  const state = {
    me: null,
    view: 'dashboard',
    sse: null,
    idleTimer: null,
    consoleSeq: 0,
    feedLines: [],
    feedFilter: 'all',
    logsTab: 'chat',
    modsTab: 'mods',
  };

  const $ = (id) => document.getElementById(id);
  const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  }[c]));

  const THEME_KEY = 'portalweb.theme';

  const PAGE_TITLES = {
    dashboard: 'Dashboard',
    live: 'Live & Console',
    players: 'Players',
    punishments: 'Punishments',
    reports: 'Reports',
    logs: 'Evidence & Logs',
    mods: 'Mods & Configs',
    server: 'Server & Backups',
    admin: 'Audit & Settings',
  };

  const BTN_ICONS = {
    Confirm: 'check',
    Cancel: 'x',
    Close: 'x',
    'Close Modal': 'x',
    Kick: 'ban',
    Mute: 'volume-x',
    'Mute 15m': 'volume-x',
    Freeze: 'snowflake',
    Unfreeze: 'sun',
    TP: 'zap',
    Profile: 'user',
    Revoke: 'rotate-ccw',
    Inspect: 'eye',
    Claim: 'circle-dot',
    'Close Report': 'circle-check',
    Disable: 'ban',
    Enable: 'check',
    Upload: 'upload',
    'Save Changes': 'save',
    Restore: 'rotate-ccw',
    'Link MC': 'link',
    Approve: 'check',
    Deny: 'x',
    Remove: 'trash-2',
  };

  const icon = (name, cls = 'icon') =>
    `<svg class="${cls}" aria-hidden="true"><use href="/assets/icons.svg#i-${name}"></use></svg>`;

  function initials(name) {
    const text = String(name || '').trim();
    if (!text) return '?';
    const parts = text.split(/[\s_.\-]+/).filter(Boolean);
    if (parts.length > 1) return (parts[0][0] + parts[1][0]).toUpperCase();
    return text.slice(0, 2).toUpperCase();
  }

  function setAvatar(el, url, name) {
    if (!el) return;
    const fallback = () => {
      el.style.backgroundImage = '';
      el.classList.add('avatar-fallback');
      el.textContent = initials(name);
    };
    if (!url) {
      fallback();
      return;
    }
    const probe = new Image();
    probe.referrerPolicy = 'no-referrer';
    probe.onload = () => {
      el.classList.remove('avatar-fallback');
      el.textContent = '';
      el.style.backgroundImage = `url("${String(url).replace(/"/g, '\\"')}")`;
      el.setAttribute('aria-label', `${name || 'Profile'} avatar`);
    };
    probe.onerror = fallback;
    probe.src = url;
  }

  function applyTheme(theme) {
    const next = theme === 'light' ? 'light' : 'dark';
    document.documentElement.setAttribute('data-theme', next);
    const meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.setAttribute('content', next === 'light' ? '#f8fafc' : '#0c0e14');
    try { localStorage.setItem(THEME_KEY, next); } catch { /* ignore */ }
  }

  function currentTheme() {
    return document.documentElement.getAttribute('data-theme') === 'light' ? 'light' : 'dark';
  }

  function refreshUserChrome() {
    const me = state.me || {};
    const name = me.displayName || me.mcName || me.discordName || 'Moderator';
    $('site-name').textContent = me.siteName || 'PortalWeb';
    $('me-name').textContent = name;
    $('me-role').textContent = me.owner ? 'Owner' : 'Moderator';
    setAvatar($('me-avatar'), me.avatarUrl, name);
    document.title = `${me.siteName || 'PortalWeb'} · ${PAGE_TITLES[state.view] || 'Dashboard'}`;
  }

  function navigate(view) {
    state.view = view;
    document.querySelectorAll('.nav-item').forEach((btn) => {
      btn.classList.toggle('active', btn.dataset.view === view);
    });
    $('sidebar').classList.remove('open');
    if (window.Portal && window.Portal.renderView) window.Portal.renderView();
  }

  function fmtTime(ms) {
    if (!ms) return '-';
    return new Date(Number(ms)).toLocaleString();
  }

  function fmtDate(ms) {
    if (!ms) return '-';
    return new Date(Number(ms)).toLocaleDateString();
  }

  function fmtDuration(sec) {
    sec = Number(sec || 0);
    const d = Math.floor(sec / 86400);
    const h = Math.floor((sec % 86400) / 3600);
    const m = Math.floor((sec % 3600) / 60);
    if (d > 0) return `${d}d ${h}h`;
    if (h > 0) return `${h}h ${m}m`;
    return `${m}m`;
  }

  function fmtBytes(b) {
    b = Number(b || 0);
    if (b < 1024) return `${b} B`;
    if (b < 1048576) return `${(b / 1024).toFixed(1)} KiB`;
    if (b < 1073741824) return `${(b / 1048576).toFixed(1)} MiB`;
    return `${(b / 1073741824).toFixed(2)} GiB`;
  }

  function fmtMb(mb) {
    const n = Number(mb || 0);
    return n >= 1024 ? `${(n / 1024).toFixed(1)} GB` : `${Math.round(n)} MB`;
  }

  function copyText(text) {
    if (navigator.clipboard && window.isSecureContext) {
      return navigator.clipboard.writeText(text).then(() => true).catch(() => false);
    }
    const area = document.createElement('textarea');
    area.value = text;
    area.style.position = 'fixed';
    area.style.opacity = '0';
    document.body.appendChild(area);
    area.select();
    let ok = false;
    try { ok = document.execCommand('copy'); } catch { ok = false; }
    area.remove();
    return Promise.resolve(ok);
  }

  function toast(msg, type = 'info') {
    const el = document.createElement('div');
    el.className = `toast ${type}`;
    el.textContent = msg;
    $('toasts').appendChild(el);
    setTimeout(() => el.remove(), 4500);
  }

  function openModal(title, bodyEl, footerButtons = []) {
    $('modal-title').textContent = title;
    const body = $('modal-body');
    body.innerHTML = '';
    if (typeof bodyEl === 'string') body.innerHTML = bodyEl;
    else body.appendChild(bodyEl);

    const footer = $('modal-footer');
    footer.innerHTML = '';
    footerButtons.forEach((btn) => footer.appendChild(btn));
    $('modal-backdrop').classList.remove('hidden');
  }

  function closeModal() {
    $('modal-backdrop').classList.add('hidden');
  }

  function makeBtn(label, cls, onClick, iconName) {
    const b = document.createElement('button');
    b.className = `btn ${cls || ''}`;
    const glyph = iconName || BTN_ICONS[label];
    if (glyph) b.innerHTML = `${icon(glyph)}<span>${esc(label)}</span>`;
    else b.textContent = label;
    b.addEventListener('click', onClick);
    return b;
  }

  async function api(path, opts = {}) {
    const headers = Object.assign({}, opts.headers || {});
    if (state.me && state.me.csrf && opts.method && opts.method !== 'GET') {
      headers['X-CSRF-Token'] = state.me.csrf;
    }
    if (opts.json !== undefined) {
      headers['Content-Type'] = 'application/json';
      opts.body = JSON.stringify(opts.json);
    }
    const res = await fetch(path, { ...opts, headers, credentials: 'same-origin' });
    if (res.status === 401) {
      showLogin();
      throw new Error('Login required');
    }
    const text = await res.text();
    let data = {};
    try { data = text ? JSON.parse(text) : {}; } catch { data = { error: text }; }
    if (res.status === 202 && data.approvalRequired) {
      toast(`Second admin approval required (ID: ${data.approvalId})`, 'warn');
      throw new Error(data.error || 'Second admin approval required');
    }
    if (!res.ok) {
      throw new Error(data.error || `Request failed (${res.status})`);
    }
    return data;
  }

  async function autoConfirmAndRun(action, callback) {
    try {
      const tok = await api('/api/confirm', { method: 'POST', json: { action } });
      await callback({ confirmToken: tok.token });
    } catch (e) {
      toast(e.message, 'err');
    }
  }

  async function confirmAndRun(action, summary, callback) {
    const needSecond = !!(state.me && state.me.requireSecondApproval);
    const wrap = document.createElement('div');
    wrap.className = 'stack';
    wrap.innerHTML = `<p>${esc(summary)}</p>${needSecond ? `
      <label class="field">Second-Admin Approval ID (optional)
        <input id="approval-input" placeholder="Leave blank to request a new approval">
      </label>` : ''}`;
    const cancel = makeBtn('Cancel', 'btn-ghost', closeModal);
    const go = makeBtn('Confirm', 'btn-danger', async () => {
      const approvalEl = wrap.querySelector('#approval-input');
      const approvalId = approvalEl ? (approvalEl.value.trim() || undefined) : undefined;
      try {
        const tok = await api('/api/confirm', { method: 'POST', json: { action } });
        closeModal();
        await callback({ confirmToken: tok.token, approvalId });
      } catch (e) {
        toast(e.message, 'err');
      }
    });
    openModal('Confirm Action', wrap, [cancel, go]);
  }

  function resetIdleTimer() {
    if (state.idleTimer) clearTimeout(state.idleTimer);
    if (!state.me) return;
    const ms = Math.max(5, Number(state.me.idleMinutes || 60)) * 60_000;
    state.idleTimer = setTimeout(async () => {
      try { await api('/api/logout', { method: 'POST', json: {} }); } catch {}
      showLogin();
      toast('Logged out due to inactivity', 'warn');
    }, ms);
  }

  function showLogin() {
    if (state.sse) { state.sse.close(); state.sse = null; }
    state.me = null;
    $('app').classList.add('hidden');
    $('login-screen').classList.remove('hidden');
  }

  function updateTopbar(srv) {
    if (!srv) return;
    const online = !!srv.online && !srv.restarting;
    const liveDot = document.querySelector('.nav-live');
    if (liveDot) liveDot.classList.toggle('on', online);
    const flag = $('restart-req-flag');
    if (flag) flag.classList.toggle('hidden', !srv.restartRequired);
  }

  function pushFeedLine(entry) {
    state.feedLines.push(entry);
    if (state.feedLines.length > 600) state.feedLines.shift();
    const box = $('terminal-box');
    if (box && (state.feedFilter === 'all' || state.feedFilter === entry.kind)) {
      appendFeedLine(box, entry);
    }
  }

  function appendFeedLine(box, entry) {
    const div = document.createElement('div');
    const time = new Date(entry.time || Date.now()).toLocaleTimeString();
    if (entry.kind === 'chat') {
      div.className = 'log-line log-CHAT';
      div.textContent = `[${time}] [CHAT] <${entry.name}> ${entry.message}`;
    } else {
      div.className = `log-line log-${esc(entry.level || 'INFO')}`;
      div.textContent = `[${time}] [${entry.level || 'INFO'}] ${entry.message}`;
    }
    box.appendChild(div);
    box.scrollTop = box.scrollHeight;
  }

  function startSse() {
    if (state.sse) state.sse.close();
    const es = new EventSource('/api/events');
    state.sse = es;
    es.onmessage = (e) => {
      if (!e.data) return;
      let msg;
      try { msg = JSON.parse(e.data); } catch { return; }
      const type = msg.type;
      const data = msg.data;
      if (type === 'hello' && data) {
        updateTopbar(data.server);
      } else if (type === 'status') {
        updateTopbar(data);
      } else if (type === 'console' && data) {
        state.consoleSeq = Math.max(state.consoleSeq, Number(data.seq || 0));
        pushFeedLine({ kind: 'console', time: data.time, level: data.level, message: data.message });
      } else if (type === 'chat' && data) {
        pushFeedLine({ kind: 'chat', time: data.time, name: data.name || data.player || 'Server', message: data.message });
      } else if (type === 'players' && Array.isArray(data) && state.view === 'live') {
        if (window.Portal && window.Portal.renderLivePlayersTable) window.Portal.renderLivePlayersTable(data);
      } else if (type === 'notification' && data) {
        toast(data.message || 'Update', data.level === 'warn' ? 'warn' : 'info');
      } else if (type === 'report' || type === 'approval') {
        if (state.view === 'reports' || state.view === 'dashboard' || state.view === 'admin') {
          if (window.Portal && window.Portal.renderView) window.Portal.renderView();
        }
      }
    };
  }

  window.Portal = {
    state, $, esc, THEME_KEY, PAGE_TITLES, icon, initials, setAvatar,
    applyTheme, currentTheme, refreshUserChrome, navigate,
    fmtTime, fmtDate, fmtDuration, fmtBytes, fmtMb, copyText,
    toast, openModal, closeModal, makeBtn, api, autoConfirmAndRun, confirmAndRun,
    resetIdleTimer, showLogin, updateTopbar, pushFeedLine, appendFeedLine, startSse,
    views: {}
  };
})();
