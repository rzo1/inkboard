// Light/dark before the first paint (no flash). Classic script, a separate file because the CSP allows no inline
// scripts. Preference: '?theme=light|dark' (screenshots), else localStorage 'inkboard.theme' ('system' | 'light' |
// 'dark', set on the Konto page), else the system setting. core/theme.js does the same at runtime.
(function () {
  var pref = 'system';
  try {
    var q = new URLSearchParams(location.search).get('theme');
    pref = q === 'light' || q === 'dark' ? q : (localStorage.getItem('inkboard.theme') || 'system');
  } catch (e) {
    pref = 'system';
  }
  var m = window.matchMedia('(prefers-color-scheme: dark)');
  var apply = function () {
    var p = document.documentElement.getAttribute('data-theme-pref') || pref;
    var dark = p === 'dark' || (p !== 'light' && m.matches);
    document.documentElement.setAttribute('data-bs-theme', dark ? 'dark' : 'light');
  };
  document.documentElement.setAttribute('data-theme-pref', pref);
  apply();
  if (m.addEventListener) m.addEventListener('change', apply);
})();
