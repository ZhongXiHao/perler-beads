import { onBeforeUnmount, ref, type Ref } from 'vue'

/** 响应式的 matchMedia，例如 useMediaQuery('(max-width: 640px)') */
export function useMediaQuery(query: string): Ref<boolean> {
  const mql = window.matchMedia(query)
  const matches = ref(mql.matches)
  const onChange = (e: MediaQueryListEvent) => (matches.value = e.matches)
  mql.addEventListener('change', onChange)
  onBeforeUnmount(() => mql.removeEventListener('change', onChange))
  return matches
}
