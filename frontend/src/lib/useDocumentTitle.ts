import { useEffect, useLayoutEffect } from 'react'

const APP = 'Көркем'
/** The current page's tab title ("Клиенттер — Көркем"); a document title gives way back to it. */
let base = APP

/**
 * Names the browser tab after the page ("Клиенттер — Көркем"), so several open tabs and the history
 * can be told apart. A layout effect: it runs before the pages' own {@link useDocumentTitle}.
 */
export function usePageTitle(name: string | null) {
  useLayoutEffect(() => {
    base = name ? `${name} — ${APP}` : APP
    document.title = base
  }, [name])
}

/**
 * Sets the browser tab's title while the page is open. "Print → Save as PDF" proposes it as the
 * file name, so a printed document should carry its own name ("Жүкқұжат № 7286, 09.11.2026").
 * Characters a file name cannot hold are replaced; the page's title comes back on leaving.
 */
export function useDocumentTitle(title: string | null) {
  useEffect(() => {
    if (!title) return
    document.title = title.replace(/[\\/:*?"<>|]/g, '-').replace(/\s+/g, ' ').trim()
    return () => {
      document.title = base
    }
  }, [title])
}
