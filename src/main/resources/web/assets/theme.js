(() => {
  'use strict';
  const KEY = 'portalweb.theme';
  let theme = 'dark';
  try {
    const saved = localStorage.getItem(KEY);
    if (saved === 'light' || saved === 'dark') theme = saved;
  } catch {
    /* storage blocked: keep the default palette */
  }
  document.documentElement.setAttribute('data-theme', theme);
  const meta = document.querySelector('meta[name="theme-color"]');
  if (meta) meta.setAttribute('content', theme === 'light' ? '#f4f0fb' : '#0a0612');
})();
