(() => {
  'use strict';
  const {
    state, $, esc, icon, fmtTime, fmtDuration, toast,
    openModal, closeModal, makeBtn, api, autoConfirmAndRun
  } = window.Portal;
  const renderView = () => window.Portal.renderView();

  async function renderPlayers(root) {
    root.innerHTML = `
      <div class="card">
        <div class="card-header">
          <h3 class="card-title">Player Lookup</h3>
          <div class="row">
            <input id="player-q" placeholder="Search username or UUID..." style="width:260px">
            <button id="player-search-btn" class="btn btn-primary btn-sm">Search</button>
          </div>
        </div>
        <div class="table-wrap"><table>
          <thead><tr><th>Player</th><th>Edition</th><th>Last Seen</th><th>Playtime</th><th></th></tr></thead>
          <tbody id="players-body"></tbody>
        </table></div>
      </div>`;

    async function load(q = '') {
      const data = await api(`/api/players?q=${encodeURIComponent(q)}&limit=50`);
      const tbody = $('players-body');
      tbody.innerHTML = '';
      (data.items || []).forEach((p) => {
        const tr = document.createElement('tr');
        tr.innerHTML = `<td><strong>${esc(p.name)}</strong><div class="mono muted">${esc(p.uuid)}</div></td>
          <td><span class="pill ${p.bedrock ? 'pill-purple' : 'pill-info'}">${p.bedrock ? 'Bedrock' : 'Java'}</span></td>
          <td>${fmtTime(p.lastSeen)}</td>
          <td>${fmtDuration(p.playtimeSeconds)}</td>
          <td></td>`;
        tr.lastElementChild.appendChild(makeBtn('Profile', 'btn-sm', () => openPlayerProfile(p.uuid)));
        tbody.appendChild(tr);
      });
      if (!(data.items || []).length) tbody.innerHTML = '<tr><td colspan="5" class="muted">No players found</td></tr>';
    }

    $('player-search-btn').addEventListener('click', () => load($('player-q').value.trim()));
    $('player-q').addEventListener('keydown', (e) => { if (e.key === 'Enter') load($('player-q').value.trim()); });
    await load();
  }

  async function openPlayerProfile(uuid) {
    const p = await api(`/api/players/${encodeURIComponent(uuid)}`);
    const wrap = document.createElement('div');
    wrap.className = 'stack';
    wrap.innerHTML = `
      <div class="row">
        <span class="pill ${p.bedrock ? 'pill-purple' : 'pill-info'}">${p.bedrock ? 'Bedrock' : 'Java'}</span>
        <span class="pill ${p.online ? 'pill-ok' : 'pill-off'}">${p.online ? 'Online' : 'Offline'}</span>
        <span class="muted">First join: ${fmtTime(p.firstJoin)} &middot; Playtime: ${fmtDuration(p.playtimeSeconds)}</span>
      </div>
      <div><strong>Name History:</strong> ${(p.nameHistory || []).map(n => esc(n.name)).join(', ') || '-'}</div>
      <div><strong>Punishments (${(p.punishments || []).length}):</strong>
        <ul>${(p.punishments || []).slice(0, 6).map(x => `<li><span class="pill pill-info">${esc(x.type)}</span> ${esc(x.reason)} (${fmtTime(x.createdAt)})</li>`).join('') || '<li class="muted">Clean record</li>'}</ul>
      </div>
      <div><strong>Staff Notes:</strong>
        <div id="notes-list" class="stack" style="margin:6px 0"></div>
        <div class="row"><input id="new-note" placeholder="Add staff note..."><button id="add-note-btn" class="btn btn-primary btn-sm">Add</button></div>
      </div>`;

    const notesList = wrap.querySelector('#notes-list');
    (p.notes || []).forEach((n) => {
      const row = document.createElement('div');
      row.className = 'row';
      row.innerHTML = `<span class="muted">${esc(n.authorName)}:</span> <span>${esc(n.body)}</span>`;
      row.appendChild(makeBtn('Remove', 'btn-sm btn-danger', async () => {
        await api(`/api/players/${encodeURIComponent(uuid)}/notes/${n.id}`, { method: 'DELETE' });
        openPlayerProfile(uuid);
      }));
      notesList.appendChild(row);
    });
    wrap.querySelector('#add-note-btn').addEventListener('click', async () => {
      const body = wrap.querySelector('#new-note').value.trim();
      if (!body) return;
      await api(`/api/players/${encodeURIComponent(uuid)}/notes`, { method: 'POST', json: { body } });
      openPlayerProfile(uuid);
    });
    openModal(`Player: ${p.name}`, wrap, [makeBtn('Close', 'btn-ghost', closeModal)]);
  }

  async function renderPunishments(root) {
    const data = await api('/api/punishments?limit=80');
    root.innerHTML = `
      <div class="card">
        <div class="card-header">
          <h3 class="card-title">Issue Punishment</h3>
        </div>
        <div class="grid grid-4">
          <label class="field">Player / UUID<input id="pun-target" placeholder="Username or UUID"></label>
          <label class="field">Type
            <select id="pun-type">
              <option value="WARN">Warn</option>
              <option value="MUTE">Mute</option>
              <option value="KICK">Kick</option>
              <option value="BAN">Ban (use duration &gt; 0 for temp)</option>
            </select>
          </label>
          <label class="field">Duration (minutes, 0 = perm)<input id="pun-dur" type="number" value="60"></label>
          <label class="field">Reason Preset / Custom<input id="pun-reason" placeholder="Griefing / Harassment / Cheating"></label>
        </div>
        <div class="row" style="margin-top:10px">
          <label class="row" style="gap:6px"><input id="pun-shadow" type="checkbox" style="width:auto"> Shadow mute</label>
          <button id="pun-submit" class="btn btn-danger btn-sm">Apply Punishment</button>
        </div>
      </div>

      <div class="card" style="margin-top:14px">
        <div class="card-header"><h3 class="card-title">Punishment History</h3></div>
        <div class="table-wrap"><table>
          <thead><tr><th>Player</th><th>Type</th><th>Reason</th><th>By</th><th>Status</th><th></th></tr></thead>
          <tbody id="pun-body"></tbody>
        </table></div>
      </div>`;

    $('pun-submit').addEventListener('click', async () => {
      try {
        await api('/api/punishments', {
          method: 'POST',
          json: {
            target: $('pun-target').value.trim(),
            type: $('pun-type').value,
            durationMinutes: Number($('pun-dur').value || 0),
            reason: $('pun-reason').value.trim(),
            shadow: $('pun-shadow').checked
          }
        });
        toast('Punishment applied', 'ok');
        renderView();
      } catch (e) { toast(e.message, 'err'); }
    });

    const tbody = $('pun-body');
    (data.items || []).forEach((p) => {
      const tr = document.createElement('tr');
      tr.innerHTML = `<td>${esc(p.targetName || '-')}</td>
        <td><span class="pill pill-info">${esc(p.type)}</span>${p.shadow ? ' <span class="pill pill-purple">Shadow</span>' : ''}</td>
        <td>${esc(p.reason)}</td>
        <td>${esc(p.actorName)}</td>
        <td><span class="pill ${p.active ? 'pill-danger' : 'pill-ok'}">${p.active ? 'Active' : 'Inactive'}</span></td>
        <td></td>`;
      if (p.active) {
        tr.lastElementChild.appendChild(makeBtn('Revoke', 'btn-sm', () => {
          const reason = prompt(`Revoke punishment #${p.id} for ${p.targetName}? Reason:`, 'Appealed');
          if (reason === null) return;
          autoConfirmAndRun('punishment.revoke', async (auth) => {
            await api(`/api/punishments/${p.id}/revoke`, { method: 'POST', json: { reason: reason || 'Revoked by staff', ...auth } });
            toast('Punishment revoked', 'ok'); renderView();
          });
        }));
      }
      tbody.appendChild(tr);
    });
  }

  async function renderReports(root) {
    const data = await api('/api/reports?limit=80');
    root.innerHTML = `
      <div class="card">
        <div class="card-header"><h3 class="card-title">Player Reports</h3></div>
        <div class="table-wrap"><table>
          <thead><tr><th>ID</th><th>Target</th><th>Reporter</th><th>Reason</th><th>Status</th><th>Claimed By</th><th></th></tr></thead>
          <tbody id="rep-body"></tbody>
        </table></div>
      </div>`;
    const tbody = $('rep-body');
    (data.items || []).forEach((r) => {
      const tr = document.createElement('tr');
      tr.innerHTML = `<td class="mono">#${r.id}</td><td>${esc(r.targetName)}</td><td>${esc(r.reporterName)}</td>
        <td>${esc(r.reason)}</td>
        <td><span class="pill ${r.status === 'OPEN' ? 'pill-danger' : r.status === 'CLAIMED' ? 'pill-warn' : 'pill-ok'}">${esc(r.status)}</span></td>
        <td>${esc(r.claimedByName || '-')}</td><td></td>`;
      tr.lastElementChild.appendChild(makeBtn('Inspect', 'btn-sm', () => openReport(r.id)));
      tbody.appendChild(tr);
    });
  }

  async function openReport(id) {
    const r = await api(`/api/reports/${id}`);
    const wrap = document.createElement('div');
    wrap.className = 'stack';
    wrap.innerHTML = `
      <div class="row">
        <span class="pill ${r.status === 'OPEN' ? 'pill-danger' : r.status === 'CLAIMED' ? 'pill-warn' : 'pill-ok'}">${esc(r.status)}</span>
        <span>Target: <strong>${esc(r.targetName)}</strong> &middot; Reporter: ${esc(r.reporterName)}</span>
      </div>
      <div><strong>Reason:</strong> ${esc(r.reason)}</div>
      <div class="mono muted">Location: ${esc(r.world)} (${Math.round(r.x)}, ${Math.round(r.y)}, ${Math.round(r.z)})</div>
      <div><strong>Internal Comments:</strong>
        <div class="stack" style="margin:6px 0">${(r.comments || []).map(c => `<div><strong>${esc(c.authorName)}:</strong> ${esc(c.body)}</div>`).join('') || '<span class="muted">None</span>'}</div>
        <div class="row"><input id="rep-comment" placeholder="Add internal comment..."><button id="rep-comment-btn" class="btn btn-sm">Comment</button></div>
      </div>
      <div><strong>Attachments:</strong>
        <div class="stack" style="margin:6px 0">${(r.attachments || []).map(a => `<a href="${esc(a.url)}" target="_blank">${esc(a.label || a.url)}</a>`).join('') || '<span class="muted">None</span>'}</div>
        <div class="row"><input id="rep-att-url" placeholder="https://... screenshot link"><button id="rep-att-btn" class="btn btn-sm">Attach</button></div>
      </div>`;

    wrap.querySelector('#rep-comment-btn').addEventListener('click', async () => {
      const body = wrap.querySelector('#rep-comment').value.trim();
      if (!body) return;
      await api(`/api/reports/${id}/comments`, { method: 'POST', json: { body } });
      openReport(id);
    });
    wrap.querySelector('#rep-att-btn').addEventListener('click', async () => {
      const url = wrap.querySelector('#rep-att-url').value.trim();
      if (!url) return;
      await api(`/api/reports/${id}/attachments`, { method: 'POST', json: { url } });
      openReport(id);
    });

    const btns = [];
    if (r.status === 'OPEN') {
      btns.push(makeBtn('Claim', 'btn-primary', async () => {
        await api(`/api/reports/${id}/claim`, { method: 'POST', json: {} });
        closeModal(); renderView();
      }));
    }
    if (r.status !== 'CLOSED') {
      btns.push(makeBtn('Close Report', 'btn-ok', async () => {
        const reason = prompt('Close resolution:', 'Handled') || 'Handled';
        await api(`/api/reports/${id}/close`, { method: 'POST', json: { reason } });
        closeModal(); renderView();
      }));
    }
    btns.push(makeBtn('Close Modal', 'btn-ghost', closeModal));
    openModal(`Report #${id}`, wrap, btns);
  }

  async function renderLogs(root) {
    root.innerHTML = `
      <div class="tabs">
        <button class="tab ${state.logsTab === 'chat' ? 'active' : ''}" data-lt="chat">Chat</button>
        <button class="tab ${state.logsTab === 'commands' ? 'active' : ''}" data-lt="commands">Commands</button>
        <button class="tab ${state.logsTab === 'blocks' ? 'active' : ''}" data-lt="blocks">Blocks</button>
        <button class="tab ${state.logsTab === 'logins' ? 'active' : ''}" data-lt="logins">Logins</button>
      </div>
      <div class="card">
        <div class="card-header">
          <div class="row">
            <input id="log-q" placeholder="Search..." style="width:220px">
            <input id="log-player" placeholder="Player..." style="width:160px">
            <button id="log-go" class="btn btn-primary btn-sm">Filter</button>
          </div>
        </div>
        <div id="log-table" class="table-wrap"></div>
      </div>`;

    root.querySelectorAll('.tab').forEach((t) => t.addEventListener('click', () => {
      state.logsTab = t.dataset.lt; renderLogs(root);
    }));

    async function load() {
      const q = $('log-q').value.trim();
      const player = $('log-player').value.trim();
      const data = await api(`/api/logs/${state.logsTab}?q=${encodeURIComponent(q)}&player=${encodeURIComponent(player)}&limit=100`);
      const items = data.items || [];
      const box = $('log-table');
      if (state.logsTab === 'chat') {
        box.innerHTML = `<table><thead><tr><th>Time</th><th>Player</th><th>Message</th><th></th></tr></thead><tbody>${
          items.map(i => `<tr><td class="muted">${fmtTime(i.createdAt)}</td><td>${esc(i.playerName)}</td><td>${esc(i.message)}</td><td><button class="btn btn-sm ctx-btn" data-id="${i.id}">Context</button></td></tr>`).join('')
        }</tbody></table>`;
        box.querySelectorAll('.ctx-btn').forEach((b) => b.addEventListener('click', async () => {
          const ctx = await api(`/api/logs/chat/${b.dataset.id}/context?radius=10`);
          openModal('Chat Context', `<div class="log-box">${(ctx.items || []).map(m => `<div class="log-line">[${fmtTime(m.createdAt)}] &lt;${esc(m.playerName)}&gt; ${esc(m.message)}</div>`).join('')}</div>`, [makeBtn('Close', 'btn-ghost', closeModal)]);
        }));
      } else if (state.logsTab === 'commands') {
        box.innerHTML = `<table><thead><tr><th>Time</th><th>Player</th><th>Command</th></tr></thead><tbody>${
          items.map(i => `<tr><td class="muted">${fmtTime(i.createdAt)}</td><td>${esc(i.playerName)}</td><td class="mono">${esc(i.command)}</td></tr>`).join('')
        }</tbody></table>`;
      } else if (state.logsTab === 'blocks') {
        box.innerHTML = `<table><thead><tr><th>Time</th><th>Player</th><th>Action</th><th>Block</th><th>Location</th></tr></thead><tbody>${
          items.map(i => `<tr><td class="muted">${fmtTime(i.createdAt)}</td><td>${esc(i.playerName)}</td><td>${esc(i.action)}</td><td class="mono">${esc(i.block)}</td><td class="mono">${esc(i.world)} ${i.x},${i.y},${i.z}</td></tr>`).join('')
        }</tbody></table>`;
      } else {
        box.innerHTML = `<table><thead><tr><th>Time</th><th>Player</th><th>Event</th><th>Detail</th></tr></thead><tbody>${
          items.map(i => `<tr><td class="muted">${fmtTime(i.createdAt)}</td><td>${esc(i.playerName)}</td><td>${esc(i.action || '-')}</td><td class="mono">${esc(i.detail || '-')}</td></tr>`).join('')
        }</tbody></table>`;
      }
    }
    $('log-go').addEventListener('click', load);
    await load();
  }


  window.Portal.views.players = renderPlayers;
  window.Portal.views.punishments = renderPunishments;
  window.Portal.views.reports = renderReports;
  window.Portal.views.logs = renderLogs;
})();
