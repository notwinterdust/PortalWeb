(() => {
  'use strict';
  const {
    state, $, esc, icon, fmtTime, fmtBytes, toast, makeBtn, api,
    autoConfirmAndRun, confirmAndRun
  } = window.Portal;
  const renderView = () => window.Portal.renderView();

  /* 8. SERVER & BACKUPS */
  async function renderServer(root) {
    const [, bkp] = await Promise.all([
      api('/api/server/status'),
      api('/api/backups'),
      api('/api/server/schedule')
    ]);
    root.innerHTML = `
      <div class="grid grid-2">
        <div class="card">
          <div class="card-header"><h3 class="card-title">Server Power &amp; Schedule</h3></div>
          <div class="row">
            <button id="srv-restart" class="btn btn-danger">Restart Server</button>
            <button id="srv-stop" class="btn btn-danger">Stop Server</button>
          </div>
          <div class="stack" style="margin-top:14px">
            <label class="field">Scheduled Restarts (24h HH:MM, comma-separated)
              <input id="sched-times" placeholder="04:00,16:00">
            </label>
            <label class="field">Countdown Warnings (minutes)
              <input id="sched-warn" value="10,5,1">
            </label>
            <button id="sched-save" class="btn btn-primary btn-sm" style="align-self:flex-start">Save Schedule</button>
          </div>
        </div>
        <div class="card">
          <div class="card-header">
            <h3 class="card-title">Backups (${fmtBytes(bkp.totalBytes)})</h3>
            <div class="row">
              <select id="bkp-type" style="width:auto" ${state.me && state.me.owner ? '' : 'disabled'}>
                <option value="FULL">Full</option>
                <option value="WORLD">World</option>
                <option value="CONFIGS">Configs</option>
                <option value="MODS">Mods</option>
              </select>
              <button id="bkp-create" class="btn btn-primary btn-sm" ${state.me && state.me.owner ? '' : 'disabled'}>Create Backup</button>
            </div>
          </div>
          <div class="table-wrap"><table>
            <thead><tr><th>ID</th><th>Type</th><th>Size</th><th>Note</th><th></th></tr></thead>
            <tbody id="bkp-body"></tbody>
          </table></div>
        </div>
      </div>`;

    $('srv-restart').addEventListener('click', () => {
      confirmAndRun('server.restart', 'Restart the server now? A backup will be created first.', async (auth) => {
        await api('/api/server/restart', { method: 'POST', json: { reason: 'Manual restart', backup: true, ...auth } });
        toast('Restarting server...', 'ok');
      });
    });
    $('srv-stop').addEventListener('click', () => {
      confirmAndRun('server.stop', 'Stop the server now? A backup will be created first.', async (auth) => {
        await api('/api/server/stop', { method: 'POST', json: { reason: 'Manual stop', backup: true, ...auth } });
        toast('Stopping server...', 'ok');
      });
    });
    $('sched-save').addEventListener('click', async () => {
      await api('/api/server/schedule', { method: 'POST', json: { times: $('sched-times').value, warnings: $('sched-warn').value } });
      toast('Schedule updated', 'ok');
    });
    $('bkp-create').addEventListener('click', () => {
      const type = $('bkp-type').value;
      autoConfirmAndRun('backup.create', async (auth) => {
        await api('/api/backups', { method: 'POST', json: { type, note: 'Manual backup', ...auth } });
        toast('Backup created', 'ok'); renderView();
      });
    });

    const tbody = $('bkp-body');
    (bkp.items || []).forEach((b) => {
      const tr = document.createElement('tr');
      tr.innerHTML = `<td class="mono">#${b.id}</td><td><span class="pill pill-info">${esc(b.type)}</span></td>
        <td>${fmtBytes(b.sizeBytes)}</td><td>${esc(b.note || '-')}</td><td class="row"></td>`;
      tr.lastElementChild.appendChild(makeBtn('Restore', 'btn-sm', () => {
        confirmAndRun('backup.restore', `Restore backup #${b.id} (${b.type})?`, async (auth) => {
          await api(`/api/backups/${b.id}/restore`, { method: 'POST', json: auth });
          toast('Restore staged / applied', 'ok'); renderView();
        });
      }));
      tbody.appendChild(tr);
    });
  }

  /* 9. AUDIT, ADMINS & SETTINGS */
  async function renderAdmin(root) {
    const [admins, settings, approvals, audit] = await Promise.all([
      api('/api/admins'),
      api('/api/settings'),
      api('/api/approvals'),
      api('/api/audit?limit=50')
    ]);
    const s = settings.settings || {};
    root.innerHTML = `
      <div class="grid grid-2">
        <div class="card">
          <div class="card-header"><h3 class="card-title">Moderator Allowlist</h3></div>
          <div class="row" style="margin-bottom:10px">
            <input id="adm-id" placeholder="Discord User ID" style="width:180px">
            <label class="row" style="gap:4px"><input id="adm-owner" type="checkbox" style="width:auto"> Owner</label>
            <button id="adm-add" class="btn btn-primary btn-sm">Add</button>
          </div>
          <div class="table-wrap"><table>
            <thead><tr><th>Discord</th><th>MC Account</th><th>Role</th><th></th></tr></thead>
            <tbody id="adm-body"></tbody>
          </table></div>
        </div>
        <div class="card">
          <div class="card-header"><h3 class="card-title">Portal Settings</h3></div>
          <div class="stack">
            <label class="field">Site Name<input id="set-name" value="${esc(s.site_name || 'PortalWeb')}"></label>
            <label class="field">Discord Webhook URL<input id="set-hook" value="${esc(s.discord_webhook_url || '')}"></label>
            <label class="field">Backup Retention Count<input id="set-ret" type="number" value="${esc(s.backup_retention || '10')}"></label>
            <label class="row" style="gap:6px"><input id="set-second" type="checkbox" style="width:auto" ${s.require_second_approval === 'true' ? 'checked' : ''}> Require second admin approval</label>
            <button id="set-save" class="btn btn-primary btn-sm" style="align-self:flex-start">Save Settings</button>
          </div>
        </div>
      </div>

      <div class="card" style="margin-top:14px">
        <div class="card-header"><h3 class="card-title">Pending Second-Admin Approvals (${(approvals.items || []).length})</h3></div>
        <div id="app-list" class="stack"></div>
      </div>

      <div class="card" style="margin-top:14px">
        <div class="card-header"><h3 class="card-title">Audit Log</h3></div>
        <div class="table-wrap"><table>
          <thead><tr><th>Time</th><th>Actor</th><th>Action</th><th>Detail</th><th>Risk</th></tr></thead>
          <tbody>${(audit.items || []).map(a => `
            <tr><td class="muted">${fmtTime(a.createdAt)}</td><td>${esc(a.actorName)}</td>
            <td class="mono">${esc(a.action)}</td><td>${esc(a.detail)}</td>
            <td><span class="pill ${a.risk === 'HIGH' ? 'pill-danger' : 'pill-info'}">${esc(a.risk)}</span></td></tr>
          `).join('')}</tbody>
        </table></div>
      </div>`;

    const admBody = $('adm-body');
    (admins.items || []).forEach((a) => {
      const tr = document.createElement('tr');
      tr.innerHTML = `<td><strong>${esc(a.discordName || a.discordId)}</strong><div class="mono muted">${esc(a.discordId)}</div></td>
        <td>${esc(a.mcName || 'Unlinked')}</td>
        <td><span class="pill ${a.owner ? 'pill-purple' : 'pill-info'}">${a.owner ? 'Owner' : 'Moderator'}</span></td>
        <td class="row"></td>`;
      tr.lastElementChild.appendChild(makeBtn('Link MC', 'btn-sm', async () => {
        const player = prompt('Minecraft username or UUID to link:');
        if (!player) return;
        await api(`/api/admins/${encodeURIComponent(a.discordId)}/link`, { method: 'POST', json: { player } });
        toast('Minecraft account linked', 'ok'); renderView();
      }));
      admBody.appendChild(tr);
    });

    $('adm-add').addEventListener('click', () => {
      const discordId = $('adm-id').value.trim();
      const owner = $('adm-owner').checked;
      confirmAndRun('admin.change', `Add Discord ID ${discordId} to allowlist as ${owner ? 'Owner' : 'Moderator'}?`, async (auth) => {
        await api('/api/admins', { method: 'POST', json: { discordId, owner, ...auth } });
        toast('Moderator added', 'ok'); renderView();
      });
    });

    $('set-save').addEventListener('click', async () => {
      await api('/api/settings', {
        method: 'POST',
        json: {
          site_name: $('set-name').value.trim(),
          discord_webhook_url: $('set-hook').value.trim(),
          backup_retention: $('set-ret').value.trim(),
          require_second_approval: String($('set-second').checked)
        }
      });
      toast('Settings saved', 'ok');
    });

    const appList = $('app-list');
    (approvals.items || []).forEach((ap) => {
      const row = document.createElement('div');
      row.className = 'row';
      row.innerHTML = `<span class="mono">${esc(ap.id)}</span> <strong>${esc(ap.action)}</strong> (${esc(ap.target)}) by ${esc(ap.requestedByName)}`;
      row.appendChild(makeBtn('Approve', 'btn-sm btn-ok', async () => {
        await api(`/api/approvals/${encodeURIComponent(ap.id)}/approve`, { method: 'POST', json: {} });
        toast(`Approved ${ap.id}`, 'ok'); renderView();
      }));
      appList.appendChild(row);
    });
    if (!(approvals.items || []).length) appList.innerHTML = '<div class="muted">No pending approvals</div>';
  }

  window.Portal.views.server = renderServer;
  window.Portal.views.admin = renderAdmin;
})();
