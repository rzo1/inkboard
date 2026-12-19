// Light/dark from the system before the first paint (no flash). A separate file: the CSP allows no inline scripts.
(function () {
  var m = window.matchMedia('(prefers-color-scheme: dark)');
  var set = function () { document.documentElement.setAttribute('data-bs-theme', m.matches ? 'dark' : 'light'); };
  set();
  if (m.addEventListener) m.addEventListener('change', set);
})();
