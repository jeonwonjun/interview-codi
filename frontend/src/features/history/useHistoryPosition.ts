import { useLayoutEffect, useState } from 'react'
import { useLocation } from 'react-router'

const STORAGE_KEY = 'interview-codi.history-position'

type Position = { entry: string; day: string; scrollY: number }

function readPosition(entry: string): Position | null {
  try {
    const saved = JSON.parse(window.sessionStorage.getItem(STORAGE_KEY) ?? 'null')
    if (saved?.entry === entry && /^\d{4}-\d{2}-\d{2}$/.test(saved.day) && Number.isFinite(saved.scrollY)) {
      return saved
    }
  } catch {
    // 브라우저 저장소를 차단했어도 기록은 열 수 있다.
  }
  return null
}

/** 상세로 이동한 바로 그 목록으로 돌아올 때만 위치를 복원한다. 목록을 불러온 뒤에 스크롤해야 한다. */
export function useHistoryPosition(loaded: boolean) {
  const { key } = useLocation()
  const [position] = useState(() => readPosition(key))

  useLayoutEffect(() => {
    if (!loaded || !position) return
    window.scrollTo(0, position.scrollY)
  }, [loaded, position])

  const remember = (day: string) => {
    try {
      window.sessionStorage.setItem(STORAGE_KEY, JSON.stringify({ entry: key, day, scrollY: window.scrollY }))
    } catch {
      // 저장소를 쓸 수 없으면 기본 날짜로 돌아온다.
    }
  }

  return { savedDay: position?.day, remember }
}
