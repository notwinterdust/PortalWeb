(() => {
  'use strict';
  const {
    state, $, esc, PAGE_TITLES, applyTheme, currentTheme,
    refreshUserChrome, navigate, toast, closeModal, api,
    confirmAndRun, resetIdleTimer, showLogin, startSse, views
  } = window.Portal;

  async function init() {
    $('modal-close').addEventListener('click', closeModal);
    $('modal-backdrop').addEventListener('click', (e) => {
      if (e.target === $('modal-backdrop')) closeModal();
    });
    $('open-nav').addEventListener('click', () => $('sidebar').classList.add('open'));
    $('close-nav').addEventListener('click', () => $('sidebar').classList.remove('open'));
    $('logout-btn').addEventListener('click', async () => {
      try { await api('/api/logout', { method: 'POST', json: {} }); } catch {}
      showLogin();
    });
    $('quick-restart-btn').addEventListener('click', () => {
      confirmAndRun('server.restart', 'Restart the Minecraft server now? A backup will be created first.', async (auth) => {
        await api('/api/server/restart', { method: 'POST', json: { reason: 'Quick restart from portal', backup: true, ...auth } });
        toast('Server restart initiated', 'ok');
      });
    });

    $('theme-toggle').addEventListener('click', () => {
      applyTheme(currentTheme() === 'light' ? 'dark' : 'light');
    });

    document.querySelectorAll('.nav-item').forEach((btn) => {
      btn.addEventListener('click', () => navigate(btn.dataset.view));
    });

    document.querySelectorAll('.brand[data-view]').forEach((brand) => {
      brand.addEventListener('click', (e) => {
        e.preventDefault();
        navigate(brand.dataset.view);
      });
    });

    ['click', 'keydown', 'mousemove'].forEach((ev) => window.addEventListener(ev, resetIdleTimer, { passive: true }));

    try {
      const me = await api('/api/me');
      state.me = me;
      refreshUserChrome();
      $('login-screen').classList.add('hidden');
      $('app').classList.remove('hidden');
      resetIdleTimer();
      startSse();
      renderView();
    } catch {
      showLogin();
    }
  }

  async function renderView() {
    const root = $('content');
    const title = PAGE_TITLES[state.view] || 'Dashboard';
    $('page-title').textContent = title;
    document.title = `${(state.me && state.me.siteName) || 'PortalWeb'} · ${title}`;
    root.innerHTML = '<div class="card muted">Loading...</div>';
    try {
      if (state.view === 'dashboard') await views.dashboard(root);
      else if (state.view === 'live') await views.live(root);
      else if (state.view === 'players') await views.players(root);
      else if (state.view === 'punishments') await views.punishments(root);
      else if (state.view === 'reports') await views.reports(root);
      else if (state.view === 'logs') await views.logs(root);
      else if (state.view === 'mods') await views.mods(root);
      else if (state.view === 'server') await views.server(root);
      else if (state.view === 'admin') await views.admin(root);
    } catch (e) {
      root.innerHTML = `<div class="card"><span class="pill pill-danger">Error</span> ${esc(e.message)}</div>`;
    }
  }

  window.Portal.renderView = renderView;
  init();
})();
