import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'
import { AppShell } from './AppShell'

function renderAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppShell onLogout={() => {}}>
        <p>본문</p>
      </AppShell>
    </MemoryRouter>,
  )
}

describe('AppShell', () => {
  it('진행 중인 연습이 첫 화면을 차지해도 메뉴에서 이력서로 갈 수 있다', () => {
    renderAt('/')

    const links = screen.getAllByRole('link', { name: '이력서' })
    // 왼쪽 메뉴·위쪽 탭·아래쪽 탭 중 폭에 맞는 하나만 보인다.
    expect(links).toHaveLength(3)
    links.forEach((link) => expect(link.getAttribute('href')).toBe('/resumes'))
  })

  it('이력서 상세에서도 왼쪽 메뉴와 아래쪽 탭은 이력서를 선택된 곳으로 알린다', () => {
    renderAt('/resumes/3')

    const current = screen.getAllByRole('link', { current: 'page' })
    expect(current.map((link) => link.textContent)).toEqual(['이력서', '이력서'])
  })
})
