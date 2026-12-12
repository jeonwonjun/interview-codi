import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeServer, ok } from '../../test/fakeServer'
import type { PracticeSummary } from '../practice/practiceApi'
import { HomePage } from './HomePage'

function summary(id: number, overrides: Partial<PracticeSummary> = {}): PracticeSummary {
  return {
    id,
    startMode: 'EXPERIENCE',
    csTopic: null,
    status: 'IN_PROGRESS',
    createdAt: '2026-11-19T10:00:00Z',
    completedAt: null,
    questionCount: 1,
    answerCount: 1,
    lastAnsweredAt: '2026-11-19T10:05:00Z',
    canProceed: true,
    ...overrides,
  }
}

function renderPage() {
  return render(
    <MemoryRouter>
      <Routes>
        <Route path="/" element={<HomePage />} />
        <Route path="/practices/7" element={<p>이어 하던 연습</p>} />
        <Route path="/practices/8" element={<p>새 연습</p>} />
        <Route path="/resumes" element={<p>이력서 목록</p>} />
      </Routes>
    </MemoryRouter>,
  )
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('첫 화면', () => {
  it('기록 조회 중에는 기다림을 알리고 첫 방문이나 새로고침만으로 연습을 만들지 않는다', async () => {
    const server = fakeServer({ 'GET /api/practices': ok({ items: [] }) })
    const page = renderPage()
    expect(screen.getByRole('status').textContent).toContain('불러오고 있어요')
    expect(await screen.findByRole('button', { name: '연습 시작하기' })).toBeTruthy()
    page.unmount()
    renderPage()
    expect(await screen.findByRole('button', { name: '이력서로 시작하기' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: '이어하기' })).toBeNull()
    expect(server.calls.map((call) => call.key)).toEqual(['GET /api/practices', 'GET /api/practices'])
  })

  it('진행 가능한 연습 중 마지막 활동이 가장 최근인 연습으로 이동한다', async () => {
    const items = [
      summary(9, { canProceed: false, lastAnsweredAt: '2026-11-22T10:00:00Z' }),
      summary(8, { createdAt: '2026-11-20T10:00:00Z', lastAnsweredAt: null, answerCount: 0 }),
      summary(7, { startMode: 'RESUME', lastAnsweredAt: '2026-11-21T10:00:00Z' }),
    ]
    const server = fakeServer({ 'GET /api/practices': ok({ items }) })
    renderPage()

    expect(await screen.findByRole('heading', { name: '이력서 맞춤 연습' })).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: '이어하기' }))
    expect(await screen.findByText('이어 하던 연습')).toBeTruthy()
    expect(server.calls.map((call) => call.key)).toEqual(['GET /api/practices'])
  })

  it('진행 중인 연습을 마치지 않고도 새 연습을 한 번 만들고 그 주소로 이동한다', async () => {
    const server = fakeServer({
      'GET /api/practices': ok({ items: [summary(7)] }),
      'POST /api/practices': () => ({ status: 201, body: { id: 8 } }),
    })
    renderPage()
    await userEvent.click(await screen.findByRole('button', { name: '연습 시작하기' }))
    expect(await screen.findByText('새 연습')).toBeTruthy()
    expect(server.calls.map((call) => call.key)).toEqual(['GET /api/practices', 'POST /api/practices'])
    expect(server.calls[1].body).toEqual({ startMode: 'EXPERIENCE' })
  })

  it('진행 중인 연습이 있어도 이력서를 고를 수 있다', async () => {
    const server = fakeServer({ 'GET /api/practices': ok({ items: [summary(7)] }) })
    renderPage()
    await userEvent.click(await screen.findByRole('button', { name: '이력서로 시작하기' }))
    expect(await screen.findByText('이력서 목록')).toBeTruthy()
    expect(server.calls.map((call) => call.key)).toEqual(['GET /api/practices'])
  })

  it('기록 조회가 실패하면 첫 방문과 구분하고 다시 불러온다', async () => {
    fakeServer({ 'GET /api/practices': [() => ({ status: 500 }), ok({ items: [summary(7)] })] })
    renderPage()
    expect((await screen.findByRole('alert')).textContent).toContain('최근 연습을 불러오지 못했어요')
    await userEvent.click(screen.getByRole('button', { name: '다시 불러오기' }))
    expect(await screen.findByRole('button', { name: '이어하기' })).toBeTruthy()
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('완료한 연습은 이어갈 수 없고 새 연습 시작이 실패하면 다시 시도할 수 있다', async () => {
    fakeServer({
      'GET /api/practices': ok({ items: [summary(7, { status: 'COMPLETED', canProceed: false })] }),
      'POST /api/practices': [() => ({ status: 500 }), () => ({ status: 201, body: { id: 8 } })],
    })
    renderPage()
    await userEvent.click(await screen.findByRole('button', { name: '연습 시작하기' }))
    expect(screen.queryByRole('button', { name: '이어하기' })).toBeNull()
    expect((await screen.findByRole('alert')).textContent).toContain('연습을 시작하지 못했어요')
    await userEvent.click(screen.getByRole('button', { name: '연습 시작하기' }))
    expect(await screen.findByText('새 연습')).toBeTruthy()
  })

  it.each([
    ['데이터베이스', 'DATABASE'],
    ['네트워크', 'NETWORK'],
    ['운영체제', 'OS'],
    ['자료구조', 'DATA_STRUCTURE'],
    ['컴퓨터 구조', 'COMPUTER_ARCHITECTURE'],
    ['소프트웨어 공학', 'SOFTWARE_ENGINEERING'],
    ['알고리즘', 'ALGORITHM'],
  ])('CS 주제 선택 시 %s 연습을 한 번만 시작한다', async (label, topic) => {
    const server = fakeServer({
      'GET /api/practices': ok({ items: [] }),
      'POST /api/practices': () => ({ status: 201, body: { id: 8 } }),
    })
    renderPage()

    const toggle = await screen.findByRole('button', { name: 'CS 기본 면접' })
    expect(toggle.getAttribute('aria-expanded')).toBe('false')
    await userEvent.click(toggle)
    expect(toggle.getAttribute('aria-expanded')).toBe('true')
    expect(server.calls.map((call) => call.key)).toEqual(['GET /api/practices'])
    await userEvent.click(screen.getByRole('button', { name: label }))
    expect(await screen.findByText('새 연습')).toBeTruthy()
    expect(server.calls.filter((call) => call.key === 'POST /api/practices')).toEqual([
      { key: 'POST /api/practices', body: { startMode: 'CS', csTopic: topic } },
    ])
  })

  it('CS 연습 시작이 실패해도 주제 선택을 유지하고 같은 주제로 다시 시작한다', async () => {
    fakeServer({
      'GET /api/practices': ok({ items: [summary(7)] }),
      'POST /api/practices': [() => ({ status: 500 }), () => ({ status: 201, body: { id: 8 } })],
    })
    renderPage()
    await userEvent.click(await screen.findByRole('button', { name: 'CS 기본 면접' }))
    const network = screen.getByRole('button', { name: '네트워크' })
    await userEvent.click(network)
    expect((await screen.findByRole('alert')).textContent).toContain('CS 연습을 시작하지 못했어요')
    await userEvent.click(network)
    expect(await screen.findByText('새 연습')).toBeTruthy()
  })

  it('진행 중인 CS 연습은 주제를 보여 주고 선택 없이 기존 질문으로 돌아간다', async () => {
    const cs = summary(7, { startMode: 'CS', csTopic: 'OS', firstQuestion: '프로세스와 스레드의 차이는 무엇인가요?' })
    const server = fakeServer({ 'GET /api/practices': ok({ items: [cs] }) })
    renderPage()
    expect(await screen.findByRole('heading', { name: 'CS · 운영체제 연습' })).toBeTruthy()
    expect(screen.getByText('프로세스와 스레드의 차이는 무엇인가요?')).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: '이어하기' }))
    expect(await screen.findByText('이어 하던 연습')).toBeTruthy()
    expect(server.calls.map((call) => call.key)).toEqual(['GET /api/practices'])
  })
})
