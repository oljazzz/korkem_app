export type Theme = 'light' | 'dark'

const KEY = 'korkem_theme_choice'
// Before 1.7 the theme was always saved, light included, so a saved light says nothing about a choice;
// a saved dark was always picked by hand
const OLD_KEY = 'korkem_theme'
const dark = () => window.matchMedia?.('(prefers-color-scheme: dark)')

/** The theme the user picked; null until they pick one, so the phone's or computer's setting decides. */
export function storedTheme(): Theme | null {
  try {
    const v = localStorage.getItem(KEY)
    if (v === 'dark' || v === 'light') return v
    return localStorage.getItem(OLD_KEY) === 'dark' ? 'dark' : null
  } catch {
    return null
  }
}

export const systemTheme = (): Theme => (dark()?.matches ? 'dark' : 'light')

export const currentTheme = (): Theme => storedTheme() ?? systemTheme()

export function applyTheme(theme: Theme) {
  document.documentElement.dataset.theme = theme
}

export function saveTheme(theme: Theme) {
  try {
    localStorage.setItem(KEY, theme)
    localStorage.removeItem(OLD_KEY)
  } catch {
    /* storage may be blocked; the choice then lasts for this visit */
  }
}

/** Follows the system setting while the user has not picked a theme themselves. */
export function onSystemThemeChange(listener: (theme: Theme) => void): () => void {
  const mq = dark()
  if (!mq) return () => undefined
  const handler = () => storedTheme() === null && listener(systemTheme())
  mq.addEventListener('change', handler)
  return () => mq.removeEventListener('change', handler)
}
