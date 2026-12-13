(() => {
  'use strict';
  const {
    state, $, esc, icon, initials, setAvatar, navigate,
    fmtTime, fmtDuration, fmtMb, toast, makeBtn, api,
    autoConfirmAndRun, updateTopbar, appendFeedLine
  } = window.Portal;

  function welcomeCard(d) {
    const me = state.me || {};
    const name = me.displayName || me.mcName || me.discordName || 'Admin';
    const linked = me.mcName ? `Minecraft: ${me.mcName}` : 'Discord account';
    const signedIn = me.lastLoginAt ? `signed in ${fmtTime(me.lastLoginAt)}` : 'first portal session';
    return `
      <section class="welcome-card" aria-label="Welcome">
        <div class="welcome-main">
          <span id="welcome-avatar" class="avatar avatar-xl avatar-fallback" role="img" aria-label="Your Discord avatar">${esc(initials(name))}</span>
          <div class="welcome-copy">
            <p class="eyebrow">Welcome back</p>
            <h1>Hi, <strong>${esc(name)}</strong></h1>
            <p>${esc(linked)} &middot; ${esc(signedIn)}</p>
          </div>
        </div>
        <div class="welcome-side">
          <div class="welcome-actions">
            <button class="btn btn-primary btn-sm" data-jump="live">${icon('terminal')} Console</button>
            <button class="btn btn-sm" data-jump="reports">${icon('flag')} ${d.openReports ?? 0} open reports</button>
          </div>
        </div>
      </section>`;
  }

  async function renderDashboard(root) {
    const d = await api('/api/dashboard');
    updateTopbar(d.server);
    const badge = $('nav-reports-badge');
    if (d.openReports > 0) { badge.textContent = d.openReports; badge.classList.remove('hidden'); }
    else badge.classList.add('hidden');

    const srv = d.server || {};
    const me = state.me || {};
    root.innerHTML = `
      ${welcomeCard(d)}

      <div class="grid grid-4">
        <div class="card stat-card">
          <div class="stat-icon">
            ${icon('server')}
          </div>
          <div>
            <div class="muted">Server Status</div>
            <div class="kpi-val">${srv.restarting ? 'Restarting' : (srv.online ? 'Online' : 'Offline')}</div>
            <div class="kpi-sub">TPS ${srv.tps ?? '-'} &middot; Uptime ${fmtDuration(srv.uptimeSeconds)}</div>
          </div>
        </div>
        <div class="card stat-card">
          <div class="stat-icon info">
            ${icon('hard-drive')}
          </div>
          <div>
            <div class="muted">Memory &amp; CPU</div>
            <div class="kpi-val">${fmtMb(srv.memoryUsedMb)} / ${fmtMb(srv.memoryMaxMb)}</div>
            <div class="kpi-sub">CPU ${srv.cpuLoad ?? '-'}% &middot; ${srv.players ?? 0}/${srv.maxPlayers ?? 0} players</div>
          </div>
        </div>
        <div class="card stat-card">
          <div class="stat-icon ${d.openReports > 0 ? 'danger' : ''}">
            ${icon('flag')}
          </div>
          <div>
            <div class="muted">Open Reports</div>
            <div class="kpi-val">${d.openReports ?? 0}</div>
            <div class="kpi-sub">${d.claimedReports ?? 0} claimed &middot; ${d.pendingApprovals ?? 0} approvals</div>
          </div>
        </div>
        <div class="card stat-card">
          <div class="stat-icon gold">
            ${icon('gavel')}
          </div>
          <div>
            <div class="muted">Punishments (24h)</div>
            <div class="kpi-val">${d.punishments24h ?? 0}</div>
            <div class="kpi-sub">${d.activePunishments ?? 0} active &middot; ${d.backups ?? 0} backups</div>
          </div>
        </div>
      </div>

      <div class="grid grid-2" style="margin-top:14px">
        <div class="card">
          <div class="card-header"><h3 class="card-title">${icon('flag')}Recent Reports</h3></div>
          <div class="table-wrap"><table>
            <thead><tr><th>Target</th><th>Reason</th><th>Status</th></tr></thead>
            <tbody>${(d.recentReports || []).map(r => `
              <tr><td>${esc(r.targetName)}</td><td>${esc(r.reason)}</td>
              <td><span class="pill ${r.status === 'OPEN' ? 'pill-danger' : r.status === 'CLAIMED' ? 'pill-warn' : 'pill-ok'}">${esc(r.status)}</span></td></tr>
            `).join('') || '<tr><td colspan="3" class="muted">No reports</td></tr>'}</tbody>
          </table></div>
        </div>
        <div class="card">
          <div class="card-header"><h3 class="card-title">${icon('gavel')}Recent Punishments</h3></div>
          <div class="table-wrap"><table>
            <thead><tr><th>Player</th><th>Type</th><th>Reason</th></tr></thead>
            <tbody>${(d.recentPunishments || []).map(p => `
              <tr><td>${esc(p.targetName)}</td><td><span class="pill pill-info">${esc(p.type)}</span></td><td>${esc(p.reason)}</td></tr>
            `).join('') || '<tr><td colspan="3" class="muted">No punishments</td></tr>'}</tbody>
          </table></div>
        </div>
      </div>

      <div class="card" style="margin-top:14px">
        <div class="card-header"><h3 class="card-title">${icon('scroll-text')}Recent Admin Actions</h3></div>
        <div class="table-wrap"><table>
          <thead><tr><th>When</th><th>Actor</th><th>Action</th><th>Detail</th></tr></thead>
          <tbody>${(d.recentAudit || []).map(a => `
            <tr><td class="muted">${fmtTime(a.createdAt)}</td><td>${esc(a.actorName)}</td>
            <td class="mono">${esc(a.action)}</td><td>${esc(a.detail)}</td></tr>
          `).join('') || '<tr><td colspan="4" class="muted">No audit entries</td></tr>'}</tbody>
        </table></div>
      </div>`;

    setAvatar($('welcome-avatar'), me.avatarUrl, me.displayName || me.mcName || me.discordName);
    document.querySelectorAll('[data-jump]').forEach((btn) => {
      btn.addEventListener('click', () => navigate(btn.dataset.jump));
    });
  }

  function renderLivePlayersTable(players) {
    const tbody = $('live-players-body');
    const title = $('live-players-title');
    if (!tbody) return;
    if (title) title.textContent = `Online Players (${players.length})`;
    tbody.innerHTML = '';
    if (!players.length) {
      tbody.innerHTML = '<tr><td colspan="4" class="muted">No players online</td></tr>';
      return;
    }
    players.forEach((p) => {
      const tr = document.createElement('tr');
      tr.innerHTML = `<td><strong>${esc(p.name)}</strong> ${p.frozen ? '<span class="pill pill-info">Frozen</span>' : ''}</td>
        <td class="mono">${esc(p.world)}</td>
        <td class="mono">${Math.round(p.x)}, ${Math.round(p.y)}, ${Math.round(p.z)}</td>
        <td class="row"></td>`;
      const actions = tr.lastElementChild;
      actions.appendChild(makeBtn('Kick', 'btn-sm', async () => {
        const reason = prompt(`Kick ${p.name} reason:`, 'Kicked by staff');
        if (!reason) return;
        await api(`/api/live/${encodeURIComponent(p.uuid)}/kick`, { method: 'POST', json: { reason } });
        toast(`Kicked ${p.name}`, 'ok');
      }));
      actions.appendChild(makeBtn('Mute 15m', 'btn-sm', async () => {
        await api(`/api/live/${encodeURIComponent(p.uuid)}/mute`, { method: 'POST', json: { reason: 'Muted from live view', durationMinutes: 15 } });
        toast(`Muted ${p.name}`, 'ok');
      }));
      actions.appendChild(makeBtn(p.frozen ? 'Unfreeze' : 'Freeze', 'btn-sm', async () => {
        await api(`/api/live/${encodeURIComponent(p.uuid)}/freeze`, { method: 'POST', json: { frozen: !p.frozen } });
        toast(`${p.frozen ? 'Unfroze' : 'Froze'} ${p.name}`, 'ok');
      }));
      actions.appendChild(makeBtn('TP', 'btn-sm', async () => {
        const coords = prompt('Teleport to X,Y,Z:', `${Math.round(p.x)},${Math.round(p.y)},${Math.round(p.z)}`);
        if (!coords) return;
        const [x, y, z] = coords.split(',').map(Number);
        await api(`/api/live/${encodeURIComponent(p.uuid)}/teleport`, { method: 'POST', json: { x, y, z } });
        toast(`Teleported ${p.name}`, 'ok');
      }));
      tbody.appendChild(tr);
    });
  }

  function repaintTerminal() {
    const box = $('terminal-box');
    if (!box) return;
    box.innerHTML = '';
    state.feedLines.forEach((entry) => {
      if (state.feedFilter === 'all' || state.feedFilter === entry.kind) {
        appendFeedLine(box, entry);
      }
    });
  }

  async function renderLive(root) {
    const [players, chat, con] = await Promise.all([
      api('/api/live/players'),
      api('/api/live/chat?limit=50'),
      api('/api/live/console?limit=250')
    ]);
    const conEntries = (con.lines || []).map((l) => ({
      kind: 'console', time: l.time, level: l.level, message: l.message
    }));
    const chatEntries = (chat.items || []).map((m) => ({
      kind: 'chat', time: m.createdAt || m.time, name: m.playerName || m.name || 'Server', message: m.message
    }));
    state.feedLines = conEntries.concat(chatEntries).sort((a, b) => (a.time || 0) - (b.time || 0)).slice(-500);
    state.consoleSeq = Number(con.latest || 0);

    root.innerHTML = `
      <div class="card">
        <div class="card-header">
          <h3 class="card-title" id="live-players-title">Online Players (${players.length})</h3>
        </div>
        <div class="table-wrap"><table>
          <thead><tr><th>Player</th><th>World</th><th>Coords</th><th>Actions</th></tr></thead>
          <tbody id="live-players-body"></tbody>
        </table></div>
      </div>

      <div class="card" style="margin-top:14px">
        <div class="card-header">
          <h3 class="card-title">Live Console &amp; Chat</h3>
          <div class="row" id="feed-filters">
            <button class="btn btn-sm ${state.feedFilter === 'all' ? 'btn-primary' : 'btn-ghost'}" data-ff="all">All</button>
            <button class="btn btn-sm ${state.feedFilter === 'console' ? 'btn-primary' : 'btn-ghost'}" data-ff="console">Console</button>
            <button class="btn btn-sm ${state.feedFilter === 'chat' ? 'btn-primary' : 'btn-ghost'}" data-ff="chat">Chat</button>
          </div>
        </div>
        <div id="terminal-box" class="log-box tall"></div>
        <div class="terminal-bar">
          <select id="terminal-mode">
            ${state.me.owner ? '<option value="cmd">Command (/...)</option>' : ''}
            <option value="broadcast">Broadcast</option>
            <option value="staff">Staff Chat</option>
          </select>
          <input id="terminal-input" placeholder="${state.me.owner ? 'Enter server command or message...' : 'Enter broadcast or staff message...'}">
          <button id="terminal-send" class="btn btn-primary btn-sm">Send</button>
        </div>
      </div>`;

    renderLivePlayersTable(players);
    repaintTerminal();

    $('feed-filters').querySelectorAll('button').forEach((b) => {
      b.addEventListener('click', () => {
        state.feedFilter = b.dataset.ff;
        $('feed-filters').querySelectorAll('button').forEach((x) => {
          x.className = `btn btn-sm ${x.dataset.ff === state.feedFilter ? 'btn-primary' : 'btn-ghost'}`;
        });
        repaintTerminal();
      });
    });

    async function sendTerminal() {
      const mode = $('terminal-mode').value;
      const val = $('terminal-input').value.trim();
      if (!val) return;
      if (mode === 'cmd') {
        await autoConfirmAndRun('console.command', async (auth) => {
          await api('/api/live/console', { method: 'POST', json: { command: val, ...auth } });
          $('terminal-input').value = '';
        });
      } else {
        await api('/api/live/broadcast', { method: 'POST', json: { message: val, staffOnly: mode === 'staff' } });
        $('terminal-input').value = '';
      }
    }

    $('terminal-send').addEventListener('click', sendTerminal);
    $('terminal-input').addEventListener('keydown', (e) => { if (e.key === 'Enter') sendTerminal(); });
  }


  window.Portal.views.dashboard = renderDashboard;
  window.Portal.views.live = renderLive;
  window.Portal.renderLivePlayersTable = renderLivePlayersTable;
})();
