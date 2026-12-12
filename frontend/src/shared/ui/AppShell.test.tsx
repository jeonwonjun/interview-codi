import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'
import { AppShell } from './AppShell'

function renderAt(path: string, practicing = false) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppShell practicing={practicing} onLogout={() => {}}>
        <p>본문</p>
      </AppShell>
    </MemoryRouter>,
  )
}

describe('AppShell', () => {
  it('홈의 모든 메뉴에서 이력서로 갈 수 있다', () => {
    renderAt('/')

    const links = screen.getAllByRole('link', { name: '이력서' })
    // 왼쪽 메뉴·위쪽 탭·아래쪽 탭 중 폭에 맞는 하나만 보인다.
    expect(links).toHaveLength(3)
    links.forEach((link) => expect(link.getAttribute('href')).toBe('/resumes'))
  })

  it.each([[true, '연습'], [false, '기록']] as const)('진행 가능 여부 %s에 따라 %s을 표시한다', (active, expected) => {
    renderAt('/practices/1', active)
    const current = screen.getAllByRole('link', { current: 'page' })
    expect(current.map((link) => link.textContent)).toEqual([expected, expected, expected])
  })

  it('이력서 상세에서도 세 가지 메뉴 모두 이력서를 선택된 곳으로 알린다', () => {
    renderAt('/resumes/3')

    const current = screen.getAllByRole('link', { current: 'page' })
    expect(current.map((link) => link.textContent)).toEqual(['이력서', '이력서', '이력서'])
  })
})
