import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useNavigate } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeServer, ok } from '../../test/fakeServer'
import { ToastProvider } from '../../shared/ui/ToastProvider'
import type { PracticeSummary } from '../practice/practiceApi'
import { HistoryPage } from './HistoryPage'

function summary(id: number, createdAt: Date, answerCount: number, lastAnsweredAt?: Date): PracticeSummary {
  return {
    lastAnsweredAt: answerCount > 0 ? (lastAnsweredAt ?? createdAt).toISOString() : null,
    id,
    startMode: 'EXPERIENCE',
    csTopic: null,
    status: 'COMPLETED',
    createdAt: createdAt.toISOString(),
    completedAt: null,
    questionCount: 2,
    answerCount,
    canProceed: false,
  }
}

beforeEach(() => {
  // 오늘을 2026년 11월 19일로 고정한다. 타이머는 실제로 흐르게 둔다(화면 갱신이 막히지 않게).
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date(2026, 10, 19, 9, 0))
})

afterEach(() => {
  window.sessionStorage.clear()
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

function PracticeDetail() {
  const navigate = useNavigate()
  return <button onClick={() => navigate(-1)}>뒤로</button>
}

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/practices']}>
      <ToastProvider>
        <Routes>
          <Route path="/practices" element={<HistoryPage />} />
          <Route path="/practices/:practiceId" element={<PracticeDetail />} />
        </Routes>
      </ToastProvider>
    </MemoryRouter>,
  )
}

describe('달력 기록', () => {
  it('답한 날에만 연습 표시를 하고, 날짜를 누르면 그날 연습을 보여 준다', async () => {
    fakeServer({
      'GET /api/practices': ok({
        items: [
          summary(3, new Date(2026, 10, 18, 22, 47), 2),
          summary(2, new Date(2026, 10, 17, 8, 0), 0),
          summary(1, new Date(2026, 10, 16, 21, 0), 1),
        ],
      }),
    })
    renderPage()

    expect(await screen.findByRole('button', { name: '11월 18일, 연습 1번' })).toBeTruthy()
    // 시작만 한 날은 표시하지 않는다.
    expect(screen.getByRole('button', { name: '11월 17일, 연습 없음' })).toBeTruthy()
    // 오늘 기록이 없으면 가장 최근 연습한 날을 먼저 보여 준다.
    expect(screen.getByRole('heading', { name: '11월 18일 수요일' })).toBeTruthy()
    expect(screen.getByText('질문 2개 · 답변 2번')).toBeTruthy()

    await userEvent.click(screen.getByRole('button', { name: '11월 17일, 연습 없음' }))

    expect(screen.getByRole('heading', { name: '11월 17일 화요일' })).toBeTruthy()
    expect(screen.getByText('질문 2개 · 아직 답하지 않음')).toBeTruthy()
  })

  it('며칠에 걸쳐 이어 한 연습은 마지막으로 답한 날에 표시한다', async () => {
    fakeServer({
      'GET /api/practices': ok({
        items: [summary(5, new Date(2026, 10, 16, 9, 0), 3, new Date(2026, 10, 19, 8, 30))],
      }),
    })
    renderPage()

    expect(await screen.findByRole('button', { name: '11월 19일, 연습 1번' })).toBeTruthy()
    expect(screen.getByRole('button', { name: '11월 16일, 연습 없음' })).toBeTruthy()
    expect(screen.getByRole('heading', { name: '11월 19일 목요일' })).toBeTruthy()
  })

  it('기록이 하나도 없으면 시작 안내를 보여 준다', async () => {
    fakeServer({ 'GET /api/practices': ok({ items: [] }) })
    renderPage()

    expect(await screen.findByText('아직 연습 기록이 없어요.')).toBeTruthy()
  })

  it('불러오는 중과 실패를 구분하고 다시 요청하면 첫 질문과 열람 제한을 함께 보여 준다', async () => {
    const item = {
      ...summary(3, new Date(2026, 10, 18), 1),
      startMode: 'RESUME',
      readOnlyReason: 'RESUME_DELETED',
      firstQuestion: '예약 기능에서 맡았던 역할은 무엇인가요?',
    }
    fakeServer({ 'GET /api/practices': [() => ({ status: 500 }), ok({ items: [item] })] })
    renderPage()
    expect(screen.getByRole('status').textContent).toContain('불러오고 있어요')
    expect(await screen.findByRole('alert')).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: '다시 불러오기' }))
    const link = await screen.findByRole('link', { name: /예약 기능/ })
    expect(link.textContent).toContain('이력서 맞춤')
    expect(link.textContent).toContain('이력서 삭제 · 열람만')
    expect(link.getAttribute('href')).toBe('/practices/3')
  })

  it('상세에서 뒤로 가면 날짜와 스크롤 위치를 복원한다', async () => {
    const scrollTo = vi.fn()
    vi.stubGlobal('scrollTo', scrollTo)
    vi.stubGlobal('scrollY', 420)
    fakeServer({
      'GET /api/practices': ok({
        items: [summary(3, new Date(2026, 10, 19), 1), summary(2, new Date(2026, 10, 16), 1)],
      }),
    })
    renderPage()

    await userEvent.click(await screen.findByRole('button', { name: '11월 16일, 연습 1번' }))
    await userEvent.click(screen.getByRole('link', { name: /프로젝트 경험/ }))
    await userEvent.click(await screen.findByRole('button', { name: '뒤로' }))
    expect(await screen.findByRole('heading', { name: '11월 16일 월요일' })).toBeTruthy()
    expect(scrollTo).toHaveBeenCalledWith(0, 420)
  })

  it('넓은 화면에서는 선택한 완료 기록만 펼치고 진행 중인 연습은 별도 화면에서 이어간다', async () => {
    vi.stubGlobal('matchMedia', () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }))
    const completed = { ...summary(3, new Date(2026, 9, 18), 0), firstQuestion: '직접 만든 기능은 무엇인가요?' }
    const ongoing = { ...summary(2, new Date(2026, 9, 18), 1), status: 'IN_PROGRESS', canProceed: true }
    const server = fakeServer({
      'GET /api/practices': ok({ items: [completed, ongoing] }),
      'GET /api/practices/3': ok({
        ...completed,
        questions: [{ id: 10, orderNo: 1, content: completed.firstQuestion, attempts: [], skipped: true }],
      }),
    })
    renderPage()

    const toggle = await screen.findByRole('button', { name: /직접 만든 기능/ })
    expect(screen.getByRole('heading', { name: '2026년 10월' })).toBeTruthy()
    expect(screen.getByRole('link', { name: /이어하기/ }).getAttribute('href')).toBe('/practices/2')
    expect(server.calls.map((call) => call.key)).toEqual(['GET /api/practices'])
    await userEvent.click(toggle)
    expect(await screen.findByRole('heading', { name: completed.firstQuestion })).toBeTruthy()
    expect(toggle.getAttribute('aria-expanded')).toBe('true')
    expect(server.calls.map((call) => call.key)).toEqual(['GET /api/practices', 'GET /api/practices/3'])
    await userEvent.click(toggle)
    expect(screen.queryByRole('heading', { name: completed.firstQuestion })).toBeNull()
  })

  it('CS 연습은 첫 질문 옆에 한글 주제를 표시한다', async () => {
    const item: PracticeSummary = {
      ...summary(3, new Date(2026, 10, 18), 1),
      startMode: 'CS',
      csTopic: 'DATA_STRUCTURE',
      firstQuestion: '스택과 큐의 차이가 무엇인가요?',
    }
    fakeServer({ 'GET /api/practices': ok({ items: [item] }) })
    renderPage()
    const link = await screen.findByRole('link', { name: /스택과 큐/ })
    expect(link.textContent).toContain('CS · 자료구조')
    expect(link.textContent).not.toContain('프로젝트 경험')
  })
})
