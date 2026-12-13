(() => {
  'use strict';
  const {
    state, $, esc, icon, fmtTime, fmtBytes, copyText, toast,
    openModal, closeModal, makeBtn, api, autoConfirmAndRun, confirmAndRun
  } = window.Portal;
  const {
    CONFIG_FORMAT_LABELS, configFormat, parseConfig,
    serializeConfig, configFormFields, countConfigFields,
    defaultConfigArrayItem, getConfigPath, setConfigPath, decodeConfigPath
  } = window.Portal.config;

  /* 7. MODS & CONFIGS */
  function packPickRow(m) {
    const label = document.createElement('label');
    label.className = 'pack-pick';
    label.innerHTML = `<input type="checkbox" value="${esc(m.file)}"${m.enabled ? ' checked' : ''}>
      <span class="pack-pick-copy">
        <strong>${esc(m.displayName || m.modId || m.file)}</strong>
        <span class="mono">${esc(m.file)}${m.version ? ' · ' + esc(m.version) : ''}</span>
      </span>
      <span class="pill ${m.enabled ? 'pill-ok' : 'pill-off'}">${m.enabled ? 'Enabled' : 'Disabled'}</span>`;
    return label;
  }

  function openPackBuilder(mods, root) {
    const wrap = document.createElement('div');
    wrap.className = 'stack';
    wrap.innerHTML = `<p class="muted">Choose the client-side mods to bundle. The pack is published as a public
      <code>.mrpack</code> at <strong>/modpack</strong> for launchers to import by URL.</p>
      <div class="row">
        <button type="button" class="btn btn-sm" id="pack-all">Select all</button>
        <button type="button" class="btn btn-sm" id="pack-none">Clear</button>
        <span class="spacer"></span>
        <span class="muted" id="pack-count"></span>
      </div>
      <div class="pack-pick-list"></div>`;
    const list = wrap.querySelector('.pack-pick-list');
    mods.forEach((m) => list.appendChild(packPickRow(m)));
    const boxes = () => [...list.querySelectorAll('input[type="checkbox"]')];
    const refresh = () => {
      wrap.querySelector('#pack-count').textContent = `${boxes().filter((b) => b.checked).length} of ${boxes().length} selected`;
    };
    list.addEventListener('change', refresh);
    wrap.querySelector('#pack-all').addEventListener('click', () => {
      boxes().forEach((b) => { b.checked = true; }); refresh();
    });
    wrap.querySelector('#pack-none').addEventListener('click', () => {
      boxes().forEach((b) => { b.checked = false; }); refresh();
    });
    refresh();

    openModal('Build client modpack', wrap, [
      makeBtn('Cancel', 'btn-ghost', closeModal),
      makeBtn('Build Modpack', 'btn-primary', async () => {
        const files = boxes().filter((b) => b.checked).map((b) => b.value);
        if (!files.length) { toast('Select at least one mod', 'err'); return; }
        closeModal();
        try {
          const res = await api('/api/mods/modpack', { method: 'POST', json: { files } });
          toast('Client modpack published at /modpack', 'ok');
          renderMods(root);
          showPackResult(res.modpack);
        } catch (e) {
          toast(e.message, 'err');
        }
      }, 'package')
    ]);
  }

  function showPackResult(info) {
    if (!info) return;
    const wrap = document.createElement('div');
    wrap.className = 'stack';
    wrap.innerHTML = `<p>The pack is live at the public link below. Add it in your launcher as a Modrinth
      (<code>.mrpack</code>) pack imported from URL.</p>
      <div class="copy-row">
        <input id="pack-url" readonly value="${esc(info.url)}">
        <button type="button" class="btn btn-sm" id="pack-copy">Copy</button>
      </div>
      <p class="muted">${info.count} mods · ${fmtBytes(info.size)} · MC ${esc(info.minecraft)} · NeoForge ${esc(info.neoforge)}</p>`;
    const copy = wrap.querySelector('#pack-copy');
    copy.addEventListener('click', async () => {
      const ok = await copyText(info.url);
      toast(ok ? 'Link copied' : 'Could not copy the link', ok ? 'ok' : 'err');
    });
    openModal('Modpack ready', wrap, [
      makeBtn('Download', 'btn-ghost', () => { window.location.href = '/modpack'; }, 'download'),
      makeBtn('Close', 'btn-primary', closeModal)
    ]);
  }

  async function renderMods(root) {
    const isOwner = !!(state.me && state.me.owner);
    if (!isOwner && state.modsTab === 'configs') state.modsTab = 'mods';
    root.innerHTML = `
      <div class="tabs">
        <button class="tab ${state.modsTab === 'mods' ? 'active' : ''}" data-mt="mods">Installed Mods</button>
        ${isOwner ? `<button class="tab ${state.modsTab === 'configs' ? 'active' : ''}" data-mt="configs">Config Editor</button>` : ''}
      </div>
      <div id="mods-panel"></div>`;
    root.querySelectorAll('.tab').forEach((t) => t.addEventListener('click', () => {
      state.modsTab = t.dataset.mt; renderMods(root);
    }));

    if (state.modsTab === 'mods') {
      const data = await api('/api/mods');
      let pack = null;
      try { pack = (await api('/api/mods/modpack')).modpack; } catch { pack = null; }
      const panel = $('mods-panel');
      panel.innerHTML = `
        <div class="card">
          <div class="card-header">
            <div><h3 class="card-title">Mods (MC ${esc(data.mcVersion)} &middot; NeoForge ${esc(data.neoVersion)})</h3></div>
            <div class="row">
              <button id="build-modpack-btn" class="btn btn-sm">${icon('package')} Build modpack</button>
              <button id="upload-mod-btn" class="btn btn-primary btn-sm">Upload .jar</button>
            </div>
          </div>
          <div id="modpack-bar" class="modpack-bar"></div>
          <div class="table-wrap"><table>
            <thead><tr><th>Mod</th><th>Version</th><th>Status</th><th>Actions</th></tr></thead>
            <tbody id="mods-body"></tbody>
          </table></div>
        </div>`;

      const packBar = $('modpack-bar');
      if (pack) {
        packBar.innerHTML = `${icon('package')}
          <strong>Client pack</strong>
          <code>${esc(pack.url)}</code>
          <span class="muted">${pack.count} mods &middot; ${fmtBytes(pack.size)} &middot; built ${esc(fmtTime(pack.builtAt))}</span>
          <span class="spacer"></span>
          <a class="btn btn-sm btn-ghost" href="/modpack">${icon('download')} Download</a>
          <button id="copy-pack-btn" class="btn btn-sm">${icon('copy')} Copy link</button>`;
        $('copy-pack-btn').addEventListener('click', async () => {
          const ok = await copyText(pack.url);
          toast(ok ? 'Modpack link copied' : 'Could not copy the link', ok ? 'ok' : 'err');
        });
      } else {
        packBar.innerHTML = `${icon('package')} <span class="muted">No client modpack built yet. Build one to publish a launcher link at /modpack.</span>`;
      }

      const tbody = $('mods-body');
      (data.mods || []).forEach((m) => {
        const tr = document.createElement('tr');
        tr.innerHTML = `<td><strong>${esc(m.displayName || m.modId)}</strong><div class="mono muted">${esc(m.file)}</div></td>
          <td class="mono">${esc(m.version || '-')}</td>
          <td><span class="pill ${m.enabled ? 'pill-ok' : 'pill-off'}">${m.enabled ? 'Enabled' : 'Disabled'}</span>
              ${m.compatible === false ? '<span class="pill pill-danger">Incompatible</span>' : ''}</td>
          <td class="row"></td>`;
        tr.lastElementChild.appendChild(makeBtn(m.enabled ? 'Disable' : 'Enable', 'btn-sm', () => {
          autoConfirmAndRun('mod.toggle', async (auth) => {
            await api('/api/mods/toggle', { method: 'POST', json: { fileName: m.file, enabled: !m.enabled, ...auth } });
            toast(`${m.enabled ? 'Disabled' : 'Enabled'} ${m.file} (restart required)`, 'ok');
            renderMods(root);
          });
        }));
        tr.lastElementChild.appendChild(makeBtn('Remove', 'btn-sm btn-danger', () => {
          confirmAndRun('mod.remove', `Remove ${m.file}? A mods backup will be created first.`, async (auth) => {
            await api('/api/mods/remove', { method: 'POST', json: { fileName: m.file, ...auth } });
            toast(`Removed ${m.file} (restart required)`, 'ok');
            renderMods(root);
          });
        }));
        tbody.appendChild(tr);
      });

      $('build-modpack-btn').addEventListener('click', () => {
        const mods = data.mods || [];
        if (!mods.length) { toast('No mods installed', 'warn'); return; }
        openPackBuilder(mods, root);
      });

      $('upload-mod-btn').addEventListener('click', () => {
        const wrap = document.createElement('div');
        wrap.className = 'stack';
        wrap.innerHTML = `<label class="field">Select .jar file<input id="mod-file" type="file" accept=".jar"></label>
          <label class="field">Expected SHA-256 (optional)<input id="mod-sha" placeholder="Optional checksum"></label>`;
        openModal('Upload Mod Jar', wrap, [
          makeBtn('Cancel', 'btn-ghost', closeModal),
          makeBtn('Upload', 'btn-primary', () => {
            const file = wrap.querySelector('#mod-file').files[0];
            if (!file) return toast('Select a .jar file', 'err');
            const sha = wrap.querySelector('#mod-sha').value.trim();
            closeModal();
            confirmAndRun('mod.upload', `Upload ${file.name}? A mods backup will be created first.`, async (auth) => {
              const headers = { 'X-File-Name': file.name, 'X-Confirm-Token': auth.confirmToken };
              if (auth.approvalId) headers['X-Approval-Id'] = auth.approvalId;
              if (sha) headers['X-Expected-Sha256'] = sha;
              await api('/api/mods/upload', { method: 'POST', headers, body: file });
              toast('Mod uploaded (restart required)', 'ok'); renderMods(root);
            });
          })
        ]);
      });
    } else {
      const cfg = await api('/api/mods/configs');
      const panel = $('mods-panel');
      panel.innerHTML = `
        <div class="config-layout">
          <aside class="card config-files-card">
            <div class="card-header">
              <h3 class="card-title">${icon('folder')} Config Files</h3>
              <span class="config-count">${(cfg.files || []).length} files</span>
            </div>
            <div id="cfg-list" class="config-file-list"></div>
          </aside>
          <section class="card config-editor-card">
            <div class="editor-head">
              <div class="editor-title">
                <span class="page-kicker">Config editor</span>
                <h3 id="cfg-title">Select a config file</h3>
                <div id="cfg-subtitle" class="muted">Choose a TOML, JSON or YAML file from the list.</div>
              </div>
              <div class="editor-actions">
                <span id="cfg-format" class="pill pill-info hidden">TEXT</span>
                <div id="cfg-mode-switch" class="segmented hidden">
                  <button type="button" data-mode="form">Form</button>
                  <button type="button" data-mode="raw">Raw</button>
                </div>
                <button id="cfg-save-btn" class="btn btn-primary btn-sm" disabled>Review Diff &amp; Save</button>
              </div>
            </div>
            <div id="cfg-editor-body" class="editor-body">
              <div class="empty">${icon('file-text')} Select a config file to start editing.</div>
            </div>
            <div class="editor-foot">
              <span id="cfg-status">No file selected</span>
              <span id="cfg-hint"></span>
            </div>
          </section>
        </div>`;

      let cfgState = {
        path: null,
        format: 'text',
        originalText: '',
        text: '',
        data: null,
        mode: 'raw',
        dirty: false,
        parseError: null,
      };

      const list = $('cfg-list');
      (cfg.files || []).forEach((file) => {
        const parts = file.path.split('/');
        const name = parts.pop();
        const dir = parts.join('/') || 'config';
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'config-file';
        button.dataset.path = file.path;
        button.innerHTML = `${icon('file-text')}
          <span class="config-file-copy">
            <span class="config-file-name">${esc(name)}</span>
            <span class="config-file-dir">${esc(dir)}</span>
          </span>
          <span class="config-file-size">${fmtBytes(file.size)}</span>`;
        button.addEventListener('click', () => selectConfig(file.path));
        list.appendChild(button);
      });
      if (!(cfg.files || []).length) list.innerHTML = '<div class="empty">No config files found</div>';

      function formatLabel() {
        return CONFIG_FORMAT_LABELS[cfgState.format] || 'TEXT';
      }

      function updateConfigHeader() {
        $('cfg-mode-switch').classList.toggle('hidden', !cfgState.data);
        $('cfg-format').classList.toggle('hidden', !cfgState.path);
        $('cfg-save-btn').disabled = !cfgState.path;
        if (cfgState.path) {
          $('cfg-format').textContent = cfgState.mode === 'form' ? formatLabel() : `${formatLabel()} · raw`;
          const tone = cfgState.format === 'json' ? 'pill-info'
            : cfgState.format === 'toml' ? 'pill-gold'
              : cfgState.format === 'yaml' ? 'pill-purple' : 'pill-warn';
          $('cfg-format').className = `pill ${tone}`;
        }
        document.querySelectorAll('#cfg-mode-switch [data-mode]').forEach((button) => {
          button.classList.toggle('active', button.dataset.mode === cfgState.mode);
        });
      }

      function updateConfigFooter() {
        const status = $('cfg-status');
        const hint = $('cfg-hint');
        if (!cfgState.path) {
          status.textContent = 'No file selected';
          hint.textContent = '';
          return;
        }
        if (cfgState.mode === 'raw') {
          const textarea = $('cfg-textarea');
          const text = textarea ? textarea.value : cfgState.text;
          status.textContent = `Raw text · ${text.split('\n').length} lines · ${text.length.toLocaleString()} chars`;
          hint.textContent = cfgState.parseError
            ? `Form parsing failed: ${cfgState.parseError}`
            : `${formatLabel()} file · saved as-is`;
        } else {
          status.textContent = `Form mode · ${countConfigFields(cfgState.data)} editable fields`;
          hint.textContent = 'Structured save rewrites formatting and drops comments. Use Raw to preserve them.';
        }
      }

      function renderConfigForm() {
        const body = $('cfg-editor-body');
        body.innerHTML = '';
        const form = document.createElement('div');
        form.className = 'config-form-scroll';
        form.innerHTML = configFormFields(cfgState.data, [], 0);
        form.addEventListener('input', onConfigValueChange);
        form.addEventListener('change', onConfigValueChange);
        form.addEventListener('click', onConfigFormClick);
        body.appendChild(form);
      }

      function onConfigValueChange(event) {
        const input = event.target.closest('[data-path]');
        if (!input) return;
        const path = decodeConfigPath(input.dataset.path);
        let value;
        if (input.dataset.kind === 'bool') {
          value = input.checked;
        } else if (input.dataset.kind === 'number') {
          const number = Number(input.value);
          value = Number.isFinite(number) ? number : 0;
        } else {
          value = input.value;
        }
        setConfigPath(cfgState.data, path, value);
        cfgState.dirty = true;
        updateConfigFooter();
      }

      function onConfigFormClick(event) {
        const add = event.target.closest('[data-add-array]');
        if (add) {
          const path = decodeConfigPath(add.dataset.addArray);
          const array = getConfigPath(cfgState.data, path);
          if (Array.isArray(array)) {
            array.push(defaultConfigArrayItem(array));
            cfgState.dirty = true;
            renderConfigForm();
            updateConfigFooter();
          }
          return;
        }
        const remove = event.target.closest('[data-remove-array]');
        if (remove) {
          const path = decodeConfigPath(remove.dataset.removeArray);
          const array = getConfigPath(cfgState.data, path);
          const index = Number(remove.dataset.index);
          if (Array.isArray(array) && index >= 0 && index < array.length) {
            array.splice(index, 1);
            cfgState.dirty = true;
            renderConfigForm();
            updateConfigFooter();
          }
        }
      }

      function renderConfigMode() {
        const body = $('cfg-editor-body');
        if (!cfgState.path) {
          body.innerHTML = `<div class="empty">${icon('file-text')} Select a config file to start editing.</div>`;
          updateConfigHeader();
          updateConfigFooter();
          return;
        }
        if (cfgState.mode === 'form' && cfgState.data) {
          renderConfigForm();
        } else {
          cfgState.mode = 'raw';
          body.innerHTML = '';
          const textarea = document.createElement('textarea');
          textarea.id = 'cfg-textarea';
          textarea.className = 'config-textarea';
          textarea.rows = 24;
          textarea.spellcheck = false;
          textarea.value = cfgState.text;
          textarea.addEventListener('input', () => {
            cfgState.text = textarea.value;
            cfgState.dirty = textarea.value !== cfgState.originalText;
            updateConfigFooter();
          });
          body.appendChild(textarea);
        }
        updateConfigHeader();
        updateConfigFooter();
      }

      async function selectConfig(path) {
        document.querySelectorAll('.config-file').forEach((button) => {
          button.classList.toggle('active', button.dataset.path === path);
        });
        $('cfg-title').textContent = 'Loading...';
        $('cfg-subtitle').textContent = path;
        try {
          const res = await api(`/api/mods/config?path=${encodeURIComponent(path)}`);
          const actualPath = res.path || path;
          cfgState = {
            path: actualPath,
            format: configFormat(actualPath),
            originalText: res.content || '',
            text: res.content || '',
            data: null,
            mode: 'raw',
            dirty: false,
            parseError: null,
          };
          if (cfgState.format !== 'text') {
            try {
              cfgState.data = parseConfig(cfgState.format, cfgState.text);
              cfgState.mode = 'form';
            } catch (e) {
              cfgState.parseError = e.message;
            }
          }
          $('cfg-title').textContent = actualPath;
          $('cfg-subtitle').textContent = `${formatLabel()} · ${cfgState.originalText.length.toLocaleString()} chars`;
          renderConfigMode();
        } catch (e) {
          toast(e.message, 'err');
          $('cfg-title').textContent = 'Select a config file';
        }
      }

      function currentConfigText() {
        if (cfgState.mode === 'form' && cfgState.data) {
          return serializeConfig(cfgState.format, cfgState.data);
        }
        const textarea = $('cfg-textarea');
        return textarea ? textarea.value : cfgState.text;
      }

      $('cfg-mode-switch').addEventListener('click', (event) => {
        const button = event.target.closest('[data-mode]');
        if (!button) return;
        const mode = button.dataset.mode;
        if (mode === cfgState.mode) return;
        if (mode === 'raw') {
          cfgState.text = (cfgState.dirty && cfgState.data)
            ? serializeConfig(cfgState.format, cfgState.data)
            : cfgState.originalText;
          cfgState.mode = 'raw';
        } else {
          const textarea = $('cfg-textarea');
          const text = textarea ? textarea.value : cfgState.text;
          try {
            cfgState.data = parseConfig(cfgState.format, text);
            cfgState.text = text;
            cfgState.dirty = text !== cfgState.originalText;
            cfgState.parseError = null;
            cfgState.mode = 'form';
          } catch (e) {
            toast(`Cannot build a form: ${e.message}`, 'err');
            return;
          }
        }
        renderConfigMode();
      });

      $('cfg-save-btn').addEventListener('click', () => {
        if (!cfgState.path) return;
        let nextText;
        try {
          nextText = currentConfigText();
        } catch (e) {
          toast(e.message, 'err');
          return;
        }
        const savePath = cfgState.path;
        const oldLines = cfgState.originalText.split('\n');
        const newLines = nextText.split('\n');
        const diffHtml = [];
        const max = Math.max(oldLines.length, newLines.length);
        for (let i = 0; i < max; i++) {
          if (oldLines[i] === newLines[i]) {
            if (oldLines[i] !== undefined) diffHtml.push(`<span class="diff-ctx">  ${esc(oldLines[i])}</span>`);
          } else {
            if (oldLines[i] !== undefined) diffHtml.push(`<span class="diff-del">- ${esc(oldLines[i])}</span>`);
            if (newLines[i] !== undefined) diffHtml.push(`<span class="diff-add">+ ${esc(newLines[i])}</span>`);
          }
        }
        openModal(`Diff: ${savePath}`, `<div class="diff-box">${diffHtml.join('')}</div>`, [
          makeBtn('Cancel', 'btn-ghost', closeModal),
          makeBtn('Save Changes', 'btn-primary', async () => {
            closeModal();
            await autoConfirmAndRun('config.write', async (auth) => {
              await api('/api/mods/config', { method: 'POST', json: { path: savePath, content: nextText, ...auth } });
              cfgState.originalText = nextText;
              cfgState.text = nextText;
              cfgState.dirty = false;
              toast('Config saved', 'ok');
              updateConfigFooter();
            });
          })
        ]);
      });
    }
  }


  window.Portal.views.mods = renderMods;
})();
