import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeServer, ok } from '../../test/fakeServer'
import { ToastProvider } from '../../shared/ui/ToastProvider'
import type { Resume, ResumeExperience } from './resumeApi'
import { ResumeDetailPage } from './ResumeDetailPage'
import { ResumeFormPage } from './ResumeFormPage'
import { ResumeListPage } from './ResumeListPage'

const CONTENT = '동네 도서관 좌석 예약 서비스\n- 같은 좌석 중복 예약을 유니크 제약으로 막았습니다.'

function resume(overrides: Partial<Resume> = {}): Resume {
  return {
    id: 7,
    title: '백엔드 이력서',
    content: CONTENT,
    createdAt: '2026-12-02T10:00:00Z',
    analysis: { id: 70, status: 'SUCCEEDED' },
    experiences: [],
    ...overrides,
  }
}

function experience(id: number, name: string): ResumeExperience {
  return { id, orderNo: id, name, summary: `${name} 한 줄 설명` }
}

function renderAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <ToastProvider>
        <Routes>
          <Route path="/" element={<p>첫 화면</p>} />
          <Route path="/resumes" element={<ResumeListPage />} />
          <Route path="/resumes/new" element={<ResumeFormPage />} />
          <Route path="/resumes/:resumeId" element={<ResumeDetailPage />} />
          <Route path="/practices/:practiceId" element={<p>연습 화면</p>} />
        </Routes>
      </ToastProvider>
    </MemoryRouter>,
  )
}

afterEach(() => {
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('이력서 목록', () => {
  it('이력서가 없으면 넣는 방법을 안내한다', async () => {
    fakeServer({ 'GET /api/resumes': ok({ items: [] }) })
    renderAt('/resumes')

    expect(await screen.findByText('아직 넣은 이력서가 없어요')).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: '이력서 넣기' }))
    expect(await screen.findByRole('heading', { name: '이력서 넣기' })).toBeTruthy()
  })

  it('분석 상태를 찾는 중·경험 수·찾지 못함·실패로 나눠 보여 준다', async () => {
    fakeServer({
      'GET /api/resumes': ok({
        items: [
          { id: 4, title: '분석 중', createdAt: '2026-12-02T10:00:00Z', analysisStatus: 'RUNNING', experienceCount: 0 },
          { id: 3, title: '경험 있음', createdAt: '2026-12-01T10:00:00Z', analysisStatus: 'SUCCEEDED', experienceCount: 2 },
          { id: 2, title: '경험 없음', createdAt: '2026-11-30T10:00:00Z', analysisStatus: 'SUCCEEDED', experienceCount: 0 },
          { id: 1, title: '실패', createdAt: '2026-11-29T10:00:00Z', analysisStatus: 'FAILED', experienceCount: 0 },
        ],
      }),
    })
    renderAt('/resumes')

    expect(await screen.findByText('경험을 찾는 중')).toBeTruthy()
    expect(screen.getByText('경험 2개')).toBeTruthy()
    expect(screen.getByText('경험을 찾지 못함')).toBeTruthy()
    expect(screen.getByText('찾지 못함 · 다시 찾기 필요')).toBeTruthy()
    expect(screen.getByRole('link', { name: /경험 있음/ }).getAttribute('href')).toBe('/resumes/3')
  })
})

describe('이력서 넣기', () => {
  it('PDF에서 불러온 글을 확인한 뒤 저장하면 상세 화면으로 간다', async () => {
    const server = fakeServer({
      'POST /api/resumes/pdf-text': ok({ text: CONTENT }),
      'POST /api/resumes': () => ({ status: 201, body: resume({ analysis: { id: 70, status: 'PENDING' } }) }),
      'GET /api/resumes/7': ok(resume({ analysis: { id: 70, status: 'PENDING' } })),
    })
    renderAt('/resumes/new')

    const file = new File(['%PDF-1.7'], '김가람_이력서.pdf', { type: 'application/pdf' })
    await userEvent.upload(await screen.findByLabelText('PDF 파일 고르기'), file)

    expect(await screen.findByText(/PDF에서 글을 불러왔어요/)).toBeTruthy()
    expect((screen.getByLabelText('이력서 내용') as HTMLTextAreaElement).value).toBe(CONTENT)
    expect((screen.getByLabelText('이력서 이름') as HTMLInputElement).value).toBe('김가람_이력서')
    const upload = server.calls.find((call) => call.key === 'POST /api/resumes/pdf-text')!
    expect((upload.body as Blob).type).toBe('application/pdf')

    await userEvent.click(screen.getByRole('button', { name: '저장하고 경험 찾기' }))

    expect(await screen.findByText('이력서에서 연습할 경험을 찾고 있어요.')).toBeTruthy()
    const save = server.calls.find((call) => call.key === 'POST /api/resumes')!
    expect(save.body).toMatchObject({ title: '김가람_이력서', content: CONTENT })
  })

  it('PDF에서 글을 뽑지 못하면 서버 안내를 보여 주고 입력은 그대로 둔다', async () => {
    fakeServer({
      'POST /api/resumes/pdf-text': () => ({
        status: 400,
        body: { code: 'PDF_NO_TEXT', detail: '글을 읽을 수 없는 PDF예요. 내용을 붙여넣어 주세요.' },
      }),
    })
    renderAt('/resumes/new')

    await userEvent.type(await screen.findByLabelText('이력서 내용'), '직접 쓴 내용')
    await userEvent.upload(screen.getByLabelText('PDF 파일 고르기'), new File(['x'], 'scan.pdf', { type: 'application/pdf' }))

    expect((await screen.findByRole('alert')).textContent).toContain('글을 읽을 수 없는 PDF예요.')
    expect((screen.getByLabelText('이력서 내용') as HTMLTextAreaElement).value).toBe('직접 쓴 내용')
  })

  it('5MB를 넘는 PDF는 보내지 않는다', async () => {
    const server = fakeServer({})
    renderAt('/resumes/new')

    const big = new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'big.pdf', { type: 'application/pdf' })
    await userEvent.upload(await screen.findByLabelText('PDF 파일 고르기'), big)

    expect((await screen.findByRole('alert')).textContent).toContain('5MB, 10쪽까지')
    expect(server.calls).toHaveLength(0)
  })

  it('1만 자를 넘으면 줄이라고 안내하고 저장하지 않는다', async () => {
    fakeServer({})
    renderAt('/resumes/new')

    fireEvent.change(await screen.findByLabelText('이력서 이름'), { target: { value: '긴 이력서' } })
    fireEvent.change(screen.getByLabelText('이력서 내용'), { target: { value: '가'.repeat(10_001) } })

    expect(screen.getByText(/10,001자예요/)).toBeTruthy()
    expect((screen.getByRole('button', { name: '저장하고 경험 찾기' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('저장이 네트워크 오류로 실패하면 다시 저장할 때 같은 clientRequestId를 쓴다', async () => {
    const server = fakeServer({
      'POST /api/resumes': [
        () => Promise.reject(new TypeError('Failed to fetch')),
        () => ({ status: 201, body: resume() }),
      ],
      'GET /api/resumes/7': ok(resume()),
    })
    renderAt('/resumes/new')

    fireEvent.change(await screen.findByLabelText('이력서 이름'), { target: { value: '백엔드 이력서' } })
    fireEvent.change(screen.getByLabelText('이력서 내용'), { target: { value: CONTENT } })
    await userEvent.click(screen.getByRole('button', { name: '저장하고 경험 찾기' }))
    expect(await screen.findByRole('alert')).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: '저장하고 경험 찾기' }))

    expect(await screen.findByRole('heading', { name: '백엔드 이력서' })).toBeTruthy()
    const ids = server.calls
      .filter((call) => call.key === 'POST /api/resumes')
      .map((call) => (call.body as { clientRequestId: string }).clientRequestId)
    expect(ids).toHaveLength(2)
    expect(ids[0]).toBe(ids[1])
  })

  it('기존 이력서를 불러와 고치면 새 이력서로 저장한다', async () => {
    const server = fakeServer({
      'GET /api/resumes/7': ok(resume()),
      'POST /api/resumes': () => ({ status: 201, body: resume({ id: 8 }) }),
      'GET /api/resumes/8': ok(resume({ id: 8 })),
    })
    renderAt('/resumes/new?from=7')

    expect(await screen.findByRole('heading', { name: '이력서 고쳐서 저장' })).toBeTruthy()
    expect((screen.getByLabelText('이력서 내용') as HTMLTextAreaElement).value).toBe(CONTENT)
    await userEvent.type(screen.getByLabelText('이력서 내용'), '\n- 통합 테스트로 확인했습니다.')
    await userEvent.click(screen.getByRole('button', { name: '저장하고 경험 찾기' }))

    await waitFor(() => expect(server.calls.some((call) => call.key === 'GET /api/resumes/8')).toBe(true))
    const save = server.calls.find((call) => call.key === 'POST /api/resumes')!
    expect((save.body as { content: string }).content).toContain('통합 테스트로 확인했습니다.')
  })
})

describe('이력서 상세', () => {
  it('경험을 찾는 동안 기다렸다가, 찾으면 경험을 골라 연습을 시작한다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const server = fakeServer({
      'GET /api/resumes/7': [
        ok(resume({ analysis: { id: 70, status: 'RUNNING' } })),
        ok(resume({ experiences: [experience(1, '좌석 예약 서비스'), experience(2, '출석 체크 봇')] })),
      ],
      'POST /api/practices': () => ({ status: 201, body: { id: 30 } }),
    })
    renderAt('/resumes/7')

    expect(await screen.findByText('이력서에서 연습할 경험을 찾고 있어요.')).toBeTruthy()
    await act(() => vi.advanceTimersByTimeAsync(2_100))

    expect(await screen.findByText('좌석 예약 서비스')).toBeTruthy()
    const startButton = screen.getByRole('button', { name: '이 경험으로 연습 시작' }) as HTMLButtonElement
    expect(startButton.disabled).toBe(true)

    await userEvent.click(screen.getByRole('radio', { name: /출석 체크 봇/ }))
    await userEvent.click(startButton)

    expect(await screen.findByText('연습 화면')).toBeTruthy()
    const create = server.calls.find((call) => call.key === 'POST /api/practices')!
    expect(create.body).toEqual({ startMode: 'RESUME', resumeId: 7, experienceId: 2 })
  })

  it('경험이 하나면 미리 골라 둔다', async () => {
    fakeServer({ 'GET /api/resumes/7': ok(resume({ experiences: [experience(1, '좌석 예약 서비스')] })) })
    renderAt('/resumes/7')

    expect(((await screen.findByRole('radio', { name: /좌석 예약 서비스/ })) as HTMLInputElement).checked).toBe(true)
    expect((screen.getByRole('button', { name: '이 경험으로 연습 시작' }) as HTMLButtonElement).disabled).toBe(false)
  })

  it('경험을 찾지 못하면 고쳐서 다시 저장하거나 자료 없이 연습하도록 안내한다', async () => {
    fakeServer({ 'GET /api/resumes/7': ok(resume()) })
    renderAt('/resumes/7')

    expect(await screen.findByText('프로젝트 경험을 찾지 못했어요')).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: '자료 없이 연습하기' }))
    expect(await screen.findByText('첫 화면')).toBeTruthy()
  })

  it('분석이 실패하면 다시 찾기를 요청한다', async () => {
    const server = fakeServer({
      'GET /api/resumes/7': ok(resume({ analysis: { id: 70, status: 'FAILED' } })),
      'POST /api/resumes/7/analysis-requests': () => ({
        status: 201,
        body: resume({ analysis: { id: 71, status: 'PENDING' } }),
      }),
    })
    renderAt('/resumes/7')

    await userEvent.click(await screen.findByRole('button', { name: '다시 찾기' }))

    expect(await screen.findByText('이력서에서 연습할 경험을 찾고 있어요.')).toBeTruthy()
    expect(server.calls.some((call) => call.key === 'POST /api/resumes/7/analysis-requests')).toBe(true)
  })

  it('확인을 받은 뒤 이력서를 지우고 목록으로 간다', async () => {
    const server = fakeServer({
      'GET /api/resumes/7': ok(resume({ experiences: [experience(1, '좌석 예약 서비스')] })),
      'DELETE /api/resumes/7': () => ({ status: 204 }),
      'GET /api/resumes': ok({ items: [] }),
    })
    renderAt('/resumes/7')

    await userEvent.click(await screen.findByRole('button', { name: '이력서 지우기' }))
    expect(screen.getByText(/이 이력서로 한 연습의 질문·답변·피드백은 기록으로 남고/)).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: '지우기' }))

    expect(await screen.findByText('아직 넣은 이력서가 없어요')).toBeTruthy()
    expect(server.calls.some((call) => call.key === 'DELETE /api/resumes/7')).toBe(true)
  })

  it('지웠거나 남의 이력서면 찾을 수 없다고 알린다', async () => {
    fakeServer({ 'GET /api/resumes/7': () => ({ status: 404, body: { code: 'RESUME_NOT_FOUND' } }) })
    renderAt('/resumes/7')

    expect((await screen.findByRole('alert')).textContent).toContain('이력서를 찾을 수 없어요.')
  })
})
