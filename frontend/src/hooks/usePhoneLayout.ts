import { useSyncExternalStore } from 'react'

// The same width as the phone rules in the style sheets.
const query = '(max-width: 720px)'

function subscribe(onChange: () => void) {
  const media = window.matchMedia(query)
  media.addEventListener('change', onChange)
  return () => media.removeEventListener('change', onChange)
}

/** Phones show a short page and keep the specialist data behind a menu. */
export function usePhoneLayout() {
  return useSyncExternalStore(subscribe, () => window.matchMedia(query).matches)
}
