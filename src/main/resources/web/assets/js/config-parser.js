(() => {
  'use strict';
  const { $, esc, icon } = window.Portal;

  //config parsing JSON / TOML / YAML
  const CONFIG_FORMAT_LABELS = { json: 'JSON', json5: 'JSON5', toml: 'TOML', yaml: 'YAML', text: 'TEXT' };

  function isPlainObject(value) {
    return value !== null && typeof value === 'object' && !Array.isArray(value);
  }

  function isConfigScalar(value) {
    return value === null || typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean';
  }

  function isArrayOfObjects(value) {
    return Array.isArray(value) && value.length > 0 && value.every(isPlainObject);
  }

  function configFormat(path) {
    const lower = String(path || '').toLowerCase();
    if (lower.endsWith('.json')) return 'json';
    if (lower.endsWith('.json5')) return 'json5';
    if (lower.endsWith('.toml')) return 'toml';
    if (lower.endsWith('.yml') || lower.endsWith('.yaml')) return 'yaml';
    return 'text';
  }

  function parseConfig(format, text) {
    let data;
    if (format === 'json') {
      data = JSON.parse(text);
    } else if (format === 'toml') {
      data = parseToml(text);
    } else if (format === 'yaml') {
      data = parseYaml(text);
    } else {
      throw new Error('This file type has no structured editor');
    }
    if (!isPlainObject(data) && !Array.isArray(data)) {
      throw new Error('The file does not contain an object or array');
    }
    return data;
  }

  function serializeConfig(format, data) {
    if (format === 'json') return JSON.stringify(data, null, 2) + '\n';
    if (format === 'toml') return serializeToml(data);
    if (format === 'yaml') return serializeYaml(data);
    throw new Error('This file type has no structured serializer');
  }

  function stripConfigComment(line, hashOnly) {
    let quote = null;
    let escaped = false;
    for (let i = 0; i < line.length; i++) {
      const ch = line[i];
      if (quote) {
        if (quote === '"' && escaped) { escaped = false; continue; }
        if (quote === '"' && ch === '\\') { escaped = true; continue; }
        if (ch === quote) quote = null;
        continue;
      }
      if (ch === '"' || ch === "'") { quote = ch; continue; }
      if (ch === '#') {
        if (!hashOnly || i === 0 || /\s/.test(line[i - 1])) return line.slice(0, i);
      }
    }
    return line;
  }

  function splitTopLevel(text, separator) {
    const parts = [];
    let start = 0;
    let quote = null;
    let escaped = false;
    let depth = 0;
    for (let i = 0; i < text.length; i++) {
      const ch = text[i];
      if (quote) {
        if (quote === '"' && escaped) { escaped = false; continue; }
        if (quote === '"' && ch === '\\') { escaped = true; continue; }
        if (ch === quote) quote = null;
        continue;
      }
      if (ch === '"' || ch === "'") { quote = ch; continue; }
      if (ch === '[' || ch === '{' || ch === '(') depth++;
      else if (ch === ']' || ch === '}' || ch === ')') depth--;
      else if (ch === separator && depth === 0) {
        parts.push(text.slice(start, i));
        start = i + 1;
      }
    }
    parts.push(text.slice(start));
    return parts;
  }

  function splitOutsideQuotes(text, needle) {
    let quote = null;
    let escaped = false;
    for (let i = 0; i < text.length; i++) {
      const ch = text[i];
      if (quote) {
        if (quote === '"' && escaped) { escaped = false; continue; }
        if (quote === '"' && ch === '\\') { escaped = true; continue; }
        if (ch === quote) quote = null;
        continue;
      }
      if (ch === '"' || ch === "'") { quote = ch; continue; }
      if (ch === needle) return i;
    }
    return -1;
  }

  function unquoteTomlKey(part) {
    const trimmed = part.trim();
    if (trimmed.startsWith('"') && trimmed.endsWith('"')) {
      try { return JSON.parse(trimmed); } catch { return trimmed.slice(1, -1); }
    }
    if (trimmed.startsWith("'") && trimmed.endsWith("'")) return trimmed.slice(1, -1);
    return trimmed;
  }

  function parseTomlString(literal) {
    if (literal.startsWith("'")) return literal.slice(1, -1);
    try {
      return JSON.parse(literal);
    } catch {
      return literal.slice(1, -1).replace(/\\(["\\bfnrt])/g, (_, ch) => ({
        '"': '"', '\\': '\\', b: '\b', f: '\f', n: '\n', r: '\r', t: '\t'
      }[ch]));
    }
  }

  function parseTomlValue(text) {
    const value = text.trim();
    if (!value) throw new Error('Empty TOML value');
    if (value.startsWith('"""') || value.startsWith("'''")) {
      throw new Error('Multi-line TOML strings are not supported in the form editor');
    }
    if (value.startsWith('"')) {
      if (!value.endsWith('"') || value.length < 2) throw new Error('Unterminated TOML string');
      return parseTomlString(value);
    }
    if (value.startsWith("'")) {
      if (!value.endsWith("'") || value.length < 2) throw new Error('Unterminated TOML string');
      return value.slice(1, -1);
    }
    if (value === 'true') return true;
    if (value === 'false') return false;
    if (value.startsWith('[')) {
      if (!value.endsWith(']')) throw new Error('Unterminated TOML array');
      const inner = value.slice(1, -1).trim();
      if (!inner) return [];
      return splitTopLevel(inner, ',').map((part) => part.trim()).filter(Boolean).map(parseTomlValue);
    }
    if (value.startsWith('{')) {
      if (!value.endsWith('}')) throw new Error('Unterminated TOML inline table');
      const inner = value.slice(1, -1).trim();
      const table = {};
      if (!inner) return table;
      splitTopLevel(inner, ',').map((part) => part.trim()).filter(Boolean).forEach((entry) => {
        const at = splitOutsideQuotes(entry, '=');
        if (at < 0) throw new Error('Invalid TOML inline table entry');
        const path = splitTopLevel(entry.slice(0, at), '.').map(unquoteTomlKey);
        setTomlPath(table, path, parseTomlValue(entry.slice(at + 1)));
      });
      return table;
    }
    const cleaned = value.replace(/_/g, '');
    if (/^[+-]?0x[0-9a-f]+$/i.test(cleaned)) return parseInt(cleaned, 16);
    if (/^[+-]?0o[0-7]+$/i.test(cleaned)) return parseInt(cleaned.replace(/^([+-]?)0o/i, '$1'), 8);
    if (/^[+-]?0b[01]+$/i.test(cleaned)) return parseInt(cleaned.replace(/^([+-]?)0b/i, '$1'), 2);
    if (/^[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?$/.test(cleaned)) return Number(cleaned);
    if (/^[+-]?(inf|nan)$/i.test(cleaned)) return cleaned;
    if (/^\d{4}-\d{2}-\d{2}/.test(cleaned) || /^\d{2}:\d{2}/.test(cleaned)) return cleaned;
    throw new Error('Unsupported TOML value: ' + value.slice(0, 60));
  }

  function tomlBalance(text) {
    let quote = null;
    let escaped = false;
    let depth = 0;
    for (let i = 0; i < text.length; i++) {
      const ch = text[i];
      if (quote) {
        if (quote === '"' && escaped) { escaped = false; continue; }
        if (quote === '"' && ch === '\\') { escaped = true; continue; }
        if (ch === quote) quote = null;
        continue;
      }
      if (ch === '"' || ch === "'") quote = ch;
      else if (ch === '[' || ch === '{') depth++;
      else if (ch === ']' || ch === '}') depth--;
    }
    return { depth, quote };
  }

  function setTomlPath(root, path, value) {
    let node = root;
    for (let i = 0; i < path.length - 1; i++) {
      const key = path[i];
      if (!isPlainObject(node[key])) node[key] = {};
      node = node[key];
    }
    node[path[path.length - 1]] = value;
  }

  function tomlTable(root, path, arrayOfTables) {
    let node = root;
    for (let i = 0; i < path.length; i++) {
      const key = path[i];
      const last = i === path.length - 1;
      if (last && arrayOfTables) {
        if (!Array.isArray(node[key])) node[key] = [];
        const table = {};
        node[key].push(table);
        return table;
      }
      if (last) {
        if (!isPlainObject(node[key])) node[key] = {};
        return node[key];
      }
      if (Array.isArray(node[key])) {
        if (!node[key].length) node[key].push({});
        node = node[key][node[key].length - 1];
      } else {
        if (!isPlainObject(node[key])) node[key] = {};
        node = node[key];
      }
    }
    return node;
  }

  function parseToml(text) {
    const root = {};
    let table = root;
    const lines = String(text).split(/\r?\n/);
    for (let i = 0; i < lines.length; i++) {
      const trimmed = stripConfigComment(lines[i], false).trim();
      if (!trimmed) continue;
      if (trimmed.startsWith('[[') && trimmed.endsWith(']]')) {
        const path = splitTopLevel(trimmed.slice(2, -2), '.').map(unquoteTomlKey);
        table = tomlTable(root, path, true);
        continue;
      }
      if (trimmed.startsWith('[') && trimmed.endsWith(']')) {
        const path = splitTopLevel(trimmed.slice(1, -1), '.').map(unquoteTomlKey);
        table = tomlTable(root, path, false);
        continue;
      }
      const at = splitOutsideQuotes(trimmed, '=');
      if (at < 0) throw new Error(`Invalid TOML on line ${i + 1}`);
      const path = splitTopLevel(trimmed.slice(0, at), '.').map(unquoteTomlKey);
      let valueText = trimmed.slice(at + 1).trim();
      let balance = tomlBalance(valueText);
      while (balance.depth > 0 || balance.quote) {
        i++;
        if (i >= lines.length) throw new Error('Unterminated TOML value');
        valueText += ' ' + stripConfigComment(lines[i], false).trim();
        balance = tomlBalance(valueText);
      }
      setTomlPath(table, path, parseTomlValue(valueText));
    }
    return root;
  }

  function tomlKeyName(key) {
    return /^[A-Za-z0-9_-]+$/.test(key) ? key : JSON.stringify(key);
  }

  function tomlInline(value) {
    if (Array.isArray(value)) return '[' + value.map(tomlInline).join(', ') + ']';
    if (isPlainObject(value)) {
      const pairs = Object.entries(value).map(([key, item]) => `${tomlKeyName(key)} = ${tomlInline(item)}`);
      return '{ ' + pairs.join(', ') + ' }';
    }
    if (typeof value === 'string') return JSON.stringify(value);
    if (typeof value === 'number') return Number.isFinite(value) ? String(value) : '0.0';
    if (typeof value === 'boolean') return value ? 'true' : 'false';
    if (value === null) return '""';
    return JSON.stringify(String(value));
  }

  function serializeToml(data) {
    if (!isPlainObject(data)) throw new Error('TOML root must be a table');
    const lines = [];
    const write = (table, path, arrayHeader) => {
      const scalars = [];
      const tables = [];
      const arrayTables = [];
      Object.entries(table).forEach(([key, value]) => {
        if (isPlainObject(value)) tables.push([key, value]);
        else if (isArrayOfObjects(value)) arrayTables.push([key, value]);
        else scalars.push([key, value]);
      });
      if (path.length) {
        if (lines.length) lines.push('');
        const header = path.map(tomlKeyName).join('.');
        lines.push(arrayHeader ? `[[${header}]]` : `[${header}]`);
      }
      scalars.forEach(([key, value]) => lines.push(`${tomlKeyName(key)} = ${tomlInline(value)}`));
      tables.forEach(([key, value]) => write(value, path.concat(key), false));
      arrayTables.forEach(([key, list]) => list.forEach((item) => write(item, path.concat(key), true)));
    };
    write(data, [], false);
    return lines.join('\n') + '\n';
  }

  function splitYamlPair(text, requireSpace) {
    let quote = null;
    let escaped = false;
    for (let i = 0; i < text.length; i++) {
      const ch = text[i];
      if (quote) {
        if (quote === '"' && escaped) { escaped = false; continue; }
        if (quote === '"' && ch === '\\') { escaped = true; continue; }
        if (ch === quote) quote = null;
        continue;
      }
      if (ch === '"' || ch === "'") { quote = ch; continue; }
      if (ch === ':' && (!requireSpace || i === text.length - 1 || /\s/.test(text[i + 1]))) {
        const key = text.slice(0, i).trim();
        if (!key) return null;
        return { key: unquoteTomlKey(key), value: text.slice(i + 1).trim() };
      }
    }
    return null;
  }

  function parseYamlScalar(text) {
    const value = text.trim();
    if (!value) return null;
    if (value.startsWith('"')) { try { return JSON.parse(value); } catch { throw new Error('Invalid quoted YAML string'); } }
    if (value.startsWith("'") && value.endsWith("'")) return value.slice(1, -1).replace(/''/g, "'");
    if (value === 'null' || value === 'Null' || value === 'NULL' || value === '~') return null;
    if (value === 'true' || value === 'True' || value === 'TRUE') return true;
    if (value === 'false' || value === 'False' || value === 'FALSE') return false;
    if (value === '[]') return [];
    if (value === '{}') return {};
    if (value.startsWith('[') || value.startsWith('{')) {
      if (value.startsWith('[') && value.endsWith(']')) {
        const inner = value.slice(1, -1).trim();
        if (!inner) return [];
        return splitTopLevel(inner, ',').map((part) => parseYamlScalar(part));
      }
      if (value.startsWith('{') && value.endsWith('}')) {
        const inner = value.slice(1, -1).trim();
        const result = {};
        if (!inner) return result;
        splitTopLevel(inner, ',').forEach((entry) => {
          const pair = splitYamlPair(entry.trim(), false);
          if (!pair) throw new Error('Invalid YAML inline map');
          result[pair.key] = parseYamlScalar(pair.value);
        });
        return result;
      }
      throw new Error('Unterminated YAML flow value');
    }
    if (value.startsWith('|') || value.startsWith('>')) throw new Error('Multi-line YAML blocks are not supported in the form editor');
    if (value.startsWith('&') || value.startsWith('*') || value.startsWith('!')) throw new Error('YAML anchors and tags are not supported in the form editor');
    const cleaned = value.replace(/_/g, '');
    if (/^[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?$/.test(cleaned)) return Number(cleaned);
    return value;
  }

  function parseYaml(text) {
    const rawLines = String(text).split(/\r?\n/);
    const lines = [];
    rawLines.forEach((raw) => {
      if (!raw.trim()) return;
      const withoutComment = stripConfigComment(raw, true);
      if (!withoutComment.trim()) return;
      if (/^\s*(---|\.\.\.)\s*$/.test(withoutComment)) return;
      const leading = withoutComment.match(/^[ \t]*/)[0];
      if (leading.includes('\t')) throw new Error('Tab indentation is not supported in YAML');
      const content = withoutComment.trim();
      if (/(?:^|:\s*)[|>][+-]?\s*$/.test(content)) throw new Error('Multi-line YAML blocks are not supported in the form editor');
      lines.push({ indent: leading.length, content });
    });
    if (!lines.length) return {};

    let index = 0;
    const parseBlock = (indent) => {
      const sequence = lines[index].content.startsWith('-');
      const result = sequence ? [] : {};
      while (index < lines.length && lines[index].indent === indent) {
        const line = lines[index];
        if (sequence) {
          if (!line.content.startsWith('-')) throw new Error('Invalid YAML list indentation');
          const rest = line.content.slice(1).trim();
          index++;
          if (!rest) {
            if (index < lines.length && lines[index].indent > indent) result.push(parseBlock(lines[index].indent));
            else result.push(null);
            continue;
          }
          if (rest.startsWith('- ')) throw new Error('Nested inline YAML lists are not supported in the form editor');
          const pair = splitYamlPair(rest, true);
          if (pair) {
            const item = {};
            if (pair.value === '') {
              if (index < lines.length && lines[index].indent > indent) item[pair.key] = parseBlock(lines[index].indent);
              else item[pair.key] = null;
            } else {
              item[pair.key] = parseYamlScalar(pair.value);
            }
            if (index < lines.length && lines[index].indent > indent) {
              const extra = parseBlock(lines[index].indent);
              if (!isPlainObject(extra)) throw new Error('Invalid YAML list item');
              Object.assign(item, extra);
            }
            result.push(item);
          } else {
            result.push(parseYamlScalar(rest));
          }
        } else {
          if (line.content.startsWith('-')) throw new Error('Invalid YAML list placement');
          const pair = splitYamlPair(line.content, true);
          if (!pair) throw new Error('Invalid YAML mapping entry');
          index++;
          if (pair.value === '') {
            if (index < lines.length && lines[index].indent > indent) result[pair.key] = parseBlock(lines[index].indent);
            else result[pair.key] = null;
          } else {
            result[pair.key] = parseYamlScalar(pair.value);
          }
        }
      }
      return result;
    };

    const root = parseBlock(lines[0].indent);
    if (index !== lines.length) throw new Error('Invalid YAML structure');
    return root;
  }

  function yamlKeyName(key) {
    return /^[A-Za-z0-9_.-]+$/.test(key) ? key : JSON.stringify(key);
  }

  function yamlScalar(value) {
    if (value === null) return 'null';
    if (typeof value === 'boolean') return value ? 'true' : 'false';
    if (typeof value === 'number') return Number.isFinite(value) ? String(value) : '0';
    return JSON.stringify(String(value));
  }

  function serializeYaml(data) {
    const lines = [];
    const writeMap = (object, indent) => {
      const pad = '  '.repeat(indent);
      Object.entries(object).forEach(([key, value]) => {
        if (isPlainObject(value)) {
          if (!Object.keys(value).length) lines.push(`${pad}${yamlKeyName(key)}: {}`);
          else { lines.push(`${pad}${yamlKeyName(key)}:`); writeMap(value, indent + 1); }
        } else if (Array.isArray(value)) {
          if (!value.length) lines.push(`${pad}${yamlKeyName(key)}: []`);
          else { lines.push(`${pad}${yamlKeyName(key)}:`); writeList(value, indent + 1); }
        } else {
          lines.push(`${pad}${yamlKeyName(key)}: ${yamlScalar(value)}`);
        }
      });
    };
    const writeList = (array, indent) => {
      const pad = '  '.repeat(indent);
      array.forEach((value) => {
        if (isPlainObject(value)) {
          if (!Object.keys(value).length) lines.push(`${pad}- {}`);
          else { lines.push(`${pad}-`); writeMap(value, indent + 1); }
        } else if (Array.isArray(value)) {
          if (!value.length) lines.push(`${pad}- []`);
          else { lines.push(`${pad}-`); writeList(value, indent + 1); }
        } else {
          lines.push(`${pad}- ${yamlScalar(value)}`);
        }
      });
    };
    if (isPlainObject(data)) writeMap(data, 0);
    else if (Array.isArray(data)) writeList(data, 0);
    else throw new Error('YAML root must be a mapping or list');
    return lines.join('\n') + '\n';
  }
  /* CONFIG_PARSER_END */

  function encodeConfigPath(path) {
    return encodeURIComponent(JSON.stringify(path));
  }

  function decodeConfigPath(encoded) {
    return JSON.parse(decodeURIComponent(encoded));
  }

  function getConfigPath(root, path) {
    return path.reduce((node, key) => (node == null ? undefined : node[key]), root);
  }

  function setConfigPath(root, path, value) {
    let node = root;
    for (let i = 0; i < path.length - 1; i++) {
      const key = path[i];
      if (node[key] == null || typeof node[key] !== 'object') {
        node[key] = typeof path[i + 1] === 'number' ? [] : {};
      }
      node = node[key];
    }
    node[path[path.length - 1]] = value;
  }

  function configScalarControl(value, path) {
    const encoded = encodeConfigPath(path);
    if (typeof value === 'boolean') {
      return `<input type="checkbox" data-path="${encoded}" data-kind="bool"${value ? ' checked' : ''}>`;
    }
    if (typeof value === 'number') {
      return `<input type="number" step="any" data-path="${encoded}" data-kind="number" value="${esc(value)}">`;
    }
    return `<input type="text" data-path="${encoded}" data-kind="string" value="${esc(value ?? '')}">`;
  }

  function configScalarHtml(value, path, key) {
    const boolean = typeof value === 'boolean';
    return `<label class="config-field${boolean ? ' config-bool' : ''}">
      <span class="config-key">${esc(key)}</span>
      ${configScalarControl(value, path)}
    </label>`;
  }

  function configArrayHtml(array, path, key, depth) {
    const encoded = encodeConfigPath(path);
    const heading = `<div class="config-array-head">
      <span class="config-key">${esc(key)}</span>
      <button type="button" class="icon-btn icon-btn-quiet" data-add-array="${encoded}" title="Add item">${icon('plus')}</button>
    </div>`;
    if (!array.length) {
      return `<div class="config-array">${heading}<div class="config-array-empty muted">No items</div></div>`;
    }
    if (array.every(isConfigScalar)) {
      const rows = array.map((value, i) => `<div class="config-array-row">
        ${configScalarControl(value, path.concat(i))}
        <button type="button" class="icon-btn icon-btn-quiet config-remove" data-remove-array="${encoded}" data-index="${i}" title="Remove item">${icon('x')}</button>
      </div>`).join('');
      return `<div class="config-array">${heading}<div class="config-array-items">${rows}</div></div>`;
    }
    const rows = array.map((value, i) => `<div class="config-array-item">
      ${configFieldHtml(value, path.concat(i), `${key}[${i}]`, depth + 1)}
      <button type="button" class="btn btn-sm btn-danger config-remove" data-remove-array="${encoded}" data-index="${i}">${icon('trash-2')} Remove</button>
    </div>`).join('');
    return `<div class="config-array">${heading}<div class="config-array-items">${rows}</div></div>`;
  }

  function configFieldHtml(value, path, key, depth) {
    if (isPlainObject(value)) {
      const entries = Object.entries(value);
      return `<fieldset class="config-section">
        <legend>${esc(key)}</legend>
        ${entries.length
          ? `<div class="config-fields">${entries.map(([childKey, childValue]) => configFieldHtml(childValue, path.concat(childKey), childKey, depth + 1)).join('')}</div>`
          : '<div class="config-array-empty muted">Empty section</div>'}
      </fieldset>`;
    }
    if (Array.isArray(value)) return configArrayHtml(value, path, key, depth);
    return configScalarHtml(value, path, key);
  }

  function configFormFields(data, path, depth) {
    if (isPlainObject(data)) {
      const entries = Object.entries(data);
      if (!entries.length) return '<div class="config-array-empty muted">This file has no editable values.</div>';
      return `<div class="config-fields">${entries.map(([key, value]) => configFieldHtml(value, path.concat(key), key, depth)).join('')}</div>`;
    }
    if (Array.isArray(data)) return configArrayHtml(data, path, 'items', depth);
    return configScalarHtml(data, path, 'value');
  }

  function countConfigFields(value) {
    if (Array.isArray(value)) return value.reduce((total, item) => total + countConfigFields(item), 0);
    if (isPlainObject(value)) return Object.values(value).reduce((total, item) => total + countConfigFields(item), 0);
    return 1;
  }

  function defaultConfigArrayItem(array) {
    if (!array.length) return '';
    const sample = array[0];
    if (typeof sample === 'boolean') return false;
    if (typeof sample === 'number') return 0;
    if (isPlainObject(sample)) return {};
    if (Array.isArray(sample)) return [];
    return '';
  }


  window.Portal.config = {
    CONFIG_FORMAT_LABELS,
    configFormat,
    parseConfig,
    serializeConfig,
    configFormFields,
    countConfigFields,
    defaultConfigArrayItem,
    getConfigPath,
    setConfigPath,
    decodeConfigPath,
  };
})();
