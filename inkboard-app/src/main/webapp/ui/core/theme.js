// Theme preference at runtime ('system' | 'light' | 'dark'), the counterpart of ui/theme-init.js.

export const THEME_KEY = 'inkboard.theme';

/** The stored preference. */
export function themePreference() {
  return document.documentElement.getAttribute('data-theme-pref') || 'system';
}

/** Stores and applies a preference; 'system' follows prefers-color-scheme (theme-init.js listens for changes). */
export function setThemePreference(pref) {
  const p = pref === 'light' || pref === 'dark' ? pref : 'system';
  try {
    localStorage.setItem(THEME_KEY, p);
  } catch {
    /* private mode */
  }
  document.documentElement.setAttribute('data-theme-pref', p);
  const dark = p === 'dark' || (p === 'system' && matchMedia('(prefers-color-scheme: dark)').matches);
  document.documentElement.setAttribute('data-bs-theme', dark ? 'dark' : 'light');
}
