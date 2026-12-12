import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeServer, ok } from '../../test/fakeServer'
import { PracticePage } from './PracticePage'
import type { AnswerAttempt, Feedback, Practice } from './practiceApi'

const question = {
  id: 10,
  orderNo: 1,
  content: '최근 프로젝트에서 본인이 맡은 기능 하나를 설명해 주세요.',
  sourceKind: 'EXPERIENCE_PRESET' as const,
  sourceQuote: null,
  skipped: false,
  current: true,
  attempts: [] as AnswerAttempt[],
}

function practiceWith(attempts: AnswerAttempt[]): Practice {
  return {
    id: 1,
    startMode: 'EXPERIENCE',
    csTopic: null,
    status: 'IN_PROGRESS',
    createdAt: '2026-11-19T10:00:00Z',
    completedAt: null,
    canProceed: true,
    readOnlyReason: null,
    resume: null,
    questions: [{ ...question, attempts }],
    followUpRequest: null,
  }
}

function attempt(overrides: Partial<AnswerAttempt> = {}): AnswerAttempt {
  return {
    id: 100,
    questionId: 10,
    attemptNo: 1,
    inputMode: 'TEXT',
    currentRevision: { id: 1000, revisionNo: 1, content: '예약 기능을 맡았습니다.' },
    feedback: null,
    feedbackRequest: { id: 500, status: 'PENDING' },
    recording: null,
    transcriptionRequest: null,
    ...overrides,
  }
}

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/practices/1']}>
      <Routes>
        <Route path="/practices/:practiceId" element={<PracticePage />} />
      </Routes>
    </MemoryRouter>,
  )
}

afterEach(() => {
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('연습 화면', () => {
  it('답변을 제출하면 피드백을 만드는 중임을 보여 준다', async () => {
    const server = fakeServer({
      'GET /api/practices/1': [ok(practiceWith([])), ok(practiceWith([attempt()]))],
      'POST /api/questions/10/answers': () => ({ status: 201, body: attempt() }),
      'GET /api/ai-requests/500': ok({ id: 500, status: 'PENDING' }),
    })
    renderPage()

    await userEvent.type(await screen.findByLabelText('내 답변'), '예약 기능을 맡았습니다.')
    await userEvent.click(screen.getByRole('button', { name: '답변 제출' }))

    expect(await screen.findByText('피드백을 만들고 있어요.')).toBeTruthy()
    const submit = server.calls.find((call) => call.key === 'POST /api/questions/10/answers')!
    expect(submit.body).toMatchObject({ content: '예약 기능을 맡았습니다.' })
    expect((submit.body as { clientRequestId: string }).clientRequestId).toMatch(/^[0-9a-f-]{36}$/)
  })

  it('제출이 네트워크 오류로 실패하면 입력을 지우지 않고, 다시 보낼 때 같은 clientRequestId를 쓴다', async () => {
    const server = fakeServer({
      'GET /api/practices/1': [ok(practiceWith([])), ok(practiceWith([attempt()]))],
      'POST /api/questions/10/answers': [
        () => Promise.reject(new TypeError('Failed to fetch')),
        () => ({ status: 201, body: attempt() }),
      ],
      'GET /api/ai-requests/500': ok({ id: 500, status: 'PENDING' }),
    })
    renderPage()

    const textarea = await screen.findByLabelText('내 답변')
    await userEvent.type(textarea, '예약 기능을 맡았습니다.')
    await userEvent.click(screen.getByRole('button', { name: '답변 제출' }))

    expect(await screen.findByRole('alert')).toBeTruthy()
    expect((screen.getByLabelText('내 답변') as HTMLTextAreaElement).value).toBe('예약 기능을 맡았습니다.')

    await userEvent.click(screen.getByRole('button', { name: '답변 제출' }))
    await screen.findByText('피드백을 만들고 있어요.')
    const ids = server.calls
      .filter((call) => call.key === 'POST /api/questions/10/answers')
      .map((call) => (call.body as { clientRequestId: string }).clientRequestId)
    expect(ids).toHaveLength(2)
    expect(ids[0]).toBe(ids[1])
  })

  it('피드백이 나오면 바꿔 볼 한 가지와 다음 행동을 보여 준다', async () => {
    const done = attempt({
      feedback: {
        id: 1,
        answerRevisionId: 1000,
        observation: '핵심 답이 앞에 있어요.',
        suggestion: '직접 한 일을 하나 덧붙여 보세요.',
        suggestionFocus: 'EVIDENCE',
        previousReview: null,
      },
      feedbackRequest: { id: 500, status: 'SUCCEEDED' },
    })
    fakeServer({ 'GET /api/practices/1': ok(practiceWith([done])) })
    renderPage()

    expect(await screen.findByText('직접 한 일을 하나 덧붙여 보세요.')).toBeTruthy()
    expect(screen.getByText(/다음에 바꿔 볼 한 가지 · 근거/)).toBeTruthy()
    expect(screen.getByRole('button', { name: '이어서 질문 받기' })).toBeTruthy()
    expect(screen.getByRole('button', { name: '다시 답하기' })).toBeTruthy()
  })

  it('처리 중인 피드백은 폴링하다가 끝나면 상세를 다시 읽는다', async () => {
    const server = fakeServer({
      'GET /api/practices/1': [
        ok(practiceWith([attempt()])),
        ok(
          practiceWith([
            attempt({
              feedback: {
                id: 1,
                answerRevisionId: 1000,
                observation: '잘 들었어요.',
                suggestion: null,
                suggestionFocus: null,
                previousReview: null,
              },
              feedbackRequest: { id: 500, status: 'SUCCEEDED' },
            }),
          ]),
        ),
      ],
      'GET /api/ai-requests/500': [ok({ id: 500, status: 'RUNNING' }), ok({ id: 500, status: 'SUCCEEDED' })],
    })
    renderPage()

    expect(await screen.findByText('잘 들었어요.', {}, { timeout: 5_000 })).toBeTruthy()
    expect(server.calls.filter((call) => call.key === 'GET /api/ai-requests/500')).toHaveLength(2)
  })

  it('다른 곳에서 먼저 고친 답변이면 충돌을 알리고 최신 내용을 다시 읽는다', async () => {
    const done = attempt({ feedbackRequest: { id: 500, status: 'FAILED' } })
    const server = fakeServer({
      'GET /api/practices/1': ok(practiceWith([done])),
      'POST /api/answers/100/revisions': () => ({
        status: 409,
        body: { status: 409, code: 'REVISION_CONFLICT', detail: '충돌' },
      }),
    })
    renderPage()

    await userEvent.click(await screen.findByRole('button', { name: '답변 고치기' }))
    const textarea = screen.getByLabelText('내 답변')
    await userEvent.clear(textarea)
    await userEvent.type(textarea, '고친 답변')
    await userEvent.click(screen.getByRole('button', { name: '고친 답변으로 피드백 받기' }))

    expect(await screen.findByText(/다른 곳에서 먼저 수정된 답변이에요/)).toBeTruthy()
    await waitFor(() =>
      expect(server.calls.filter((call) => call.key === 'GET /api/practices/1').length).toBeGreaterThanOrEqual(2),
    )
    expect(server.calls.find((call) => call.key === 'POST /api/answers/100/revisions')!.body).toEqual({
      baseRevisionNo: 1,
      content: '고친 답변',
    })
  })
})

function voiceAttempt(overrides: Partial<AnswerAttempt> = {}): AnswerAttempt {
  return attempt({
    inputMode: 'VOICE',
    currentRevision: null,
    feedbackRequest: null,
    recording: { id: 900, durationMs: 62_000 },
    transcriptionRequest: { id: 700, status: 'PENDING' },
    ...overrides,
  })
}

describe('음성 답변', () => {
  it('녹음을 글로 옮기는 동안 기다림을 보여 주고, 끝나면 옮긴 문구와 고치기를 보여 준다', async () => {
    const transcribed = voiceAttempt({
      currentRevision: { id: 1000, revisionNo: 1, content: '레디스로 캐시를 붙였습니다.' },
      feedbackRequest: { id: 500, status: 'PENDING' },
      transcriptionRequest: { id: 700, status: 'SUCCEEDED' },
    })
    const server = fakeServer({
      'GET /api/practices/1': [ok(practiceWith([voiceAttempt()])), ok(practiceWith([transcribed]))],
      'GET /api/ai-requests/700': [ok({ id: 700, status: 'RUNNING' }), ok({ id: 700, status: 'SUCCEEDED' })],
      'GET /api/ai-requests/500': ok({ id: 500, status: 'PENDING' }),
    })
    renderPage()

    expect(await screen.findByText('녹음을 글로 옮기고 있어요.')).toBeTruthy()
    expect(screen.getByLabelText('내 녹음').getAttribute('src')).toBe('/api/answers/100/recording')

    expect(await screen.findByText('레디스로 캐시를 붙였습니다.', {}, { timeout: 5_000 })).toBeTruthy()
    expect(screen.getByRole('button', { name: '글로 옮긴 문구 고치기' })).toBeTruthy()
    expect(server.calls.filter((call) => call.key === 'GET /api/ai-requests/700')).toHaveLength(2)
  })

  it('글로 옮기지 못했으면 녹음을 지우지 않고 다시 옮기거나 글로 답하게 한다', async () => {
    const failed = voiceAttempt({ transcriptionRequest: { id: 700, status: 'FAILED' } })
    const server = fakeServer({
      'GET /api/practices/1': ok(practiceWith([failed])),
      'POST /api/recordings/900/transcriptions': () => ({ status: 201, body: { id: 701, status: 'PENDING' } }),
    })
    renderPage()

    expect(await screen.findByText(/녹음을 글로 옮기지 못했어요/)).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: '다시 글로 옮기기' }))
    await waitFor(() =>
      expect(server.calls.some((call) => call.key === 'POST /api/recordings/900/transcriptions')).toBe(true),
    )

    await userEvent.click(screen.getByRole('button', { name: '글로 답하기' }))
    expect(screen.getByLabelText('내 답변')).toBeTruthy()
  })

  it('마이크를 거부하면 같은 질문에서 글로 답하고 다음 질문에서도 글쓰기를 유지한다', async () => {
    vi.stubGlobal('MediaRecorder', class {})
    vi.stubGlobal('navigator', {
      ...navigator,
      mediaDevices: {
        getUserMedia: () => Promise.reject(new DOMException('denied', 'NotAllowedError')),
      },
    })
    const next = { ...question, id: 11, orderNo: 2, content: '가장 어려웠던 문제를 설명해 주세요.' }
    const skipped = { ...question, skipped: true, current: false }
    fakeServer({
      'GET /api/practices/1': [ok(practiceWith([])), ok({ ...practiceWith([]), questions: [skipped, next] })],
      'POST /api/questions/10/skip': ok(next),
    })
    renderPage()

    await userEvent.click(await screen.findByRole('button', { name: '녹음 시작' }))

    expect(await screen.findByText(/마이크 사용이 허락되지 않아 글로 답하도록 바꿨어요/)).toBeTruthy()
    expect(screen.getByLabelText('내 답변')).toBeTruthy()
    expect(screen.getByRole('heading', { name: '최근 프로젝트에서 본인이 맡은 기능 하나를 설명해 주세요.' })).toBeTruthy()
    expect(screen.getByRole('button', { name: '말로 답하기' })).toBeTruthy()

    await userEvent.type(screen.getByLabelText('내 답변'), '이전 질문의 초안')
    await userEvent.click(screen.getByRole('button', { name: '질문 넘기기' }))
    expect(await screen.findByRole('heading', { name: next.content })).toBeTruthy()
    expect((screen.getByLabelText('내 답변') as HTMLTextAreaElement).value).toBe('')
  })
})

describe('이력서 연습', () => {
  const QUOTE = '같은 좌석에 예약이 동시에 들어오면 두 건이 모두 저장되는 문제가 있었습니다.'

  function resumePractice(overrides: Partial<Practice> = {}): Practice {
    const base = practiceWith([])
    return {
      ...base,
      startMode: 'RESUME',
      resume: { id: 7, title: '백엔드 이력서', experienceName: '좌석 예약 서비스', deleted: false },
      questions: [{ ...base.questions[0], sourceKind: 'RESUME', sourceQuote: QUOTE }],
      ...overrides,
    }
  }

  it('질문의 근거 문장과 고른 경험을 함께 보여 준다', async () => {
    fakeServer({ 'GET /api/practices/1': ok(resumePractice()) })
    renderPage()

    const card = await screen.findByLabelText('현재 질문')
    expect(card.textContent).toContain('이력서에서 가져온 문장')
    expect(card.textContent).toContain(QUOTE)
    expect(card.textContent).toContain('좌석 예약 서비스')
  })

  it('긴 근거는 접어서 질문과 녹음 버튼을 먼저 보여 준다', async () => {
    const practice = resumePractice()
    practice.questions[0].sourceQuote = QUOTE.repeat(4)
    fakeServer({ 'GET /api/practices/1': ok(practice) })
    renderPage()
    const summary = await screen.findByText('이력서에서 가져온 문장')
    expect(summary.closest('details')?.open).toBe(false)
    await userEvent.click(summary)
    expect(summary.closest('details')?.open).toBe(true)
  })

  it('이력서를 지운 연습은 근거 문장을 남긴 채 기록만 보여 준다', async () => {
    fakeServer({
      'GET /api/practices/1': ok(
        resumePractice({
          canProceed: false,
          readOnlyReason: 'RESUME_DELETED',
          resume: { id: 7, title: '백엔드 이력서', experienceName: '좌석 예약 서비스', deleted: true },
        }),
      ),
    })
    renderPage()

    expect(await screen.findByText(/이력서를 지워서 이 연습은 기록만 볼 수 있어요/)).toBeTruthy()
    expect(screen.getByText(QUOTE)).toBeTruthy()
    expect(screen.queryByLabelText('내 답변')).toBeNull()
  })

  it('이력서를 지워서 중단되는 요청은 대기 중으로 표시하지 않는다', async () => {
    const practice = resumePractice({ canProceed: false, readOnlyReason: 'RESUME_DELETED' })
    practice.questions[0].attempts = [attempt(), voiceAttempt({ id: 102, attemptNo: 2 })]
    fakeServer({ 'GET /api/practices/1': ok(practice) })
    renderPage()
    expect(await screen.findByText(/피드백을 더 이상 생성하지 않아요/)).toBeTruthy()
    expect(screen.getByText(/녹음을 글로 옮기지 않아요/)).toBeTruthy()
    expect(screen.queryByText('피드백을 만들고 있어요.')).toBeNull()
  })

  it('진행 중에 이력서가 지워지면 안내와 함께 기록 보기로 바뀐다', async () => {
    const deleted = resumePractice({
      canProceed: false,
      readOnlyReason: 'RESUME_DELETED',
      resume: { id: 7, title: '백엔드 이력서', experienceName: '좌석 예약 서비스', deleted: true },
    })
    fakeServer({
      'GET /api/practices/1': [ok(resumePractice()), ok(deleted)],
      'POST /api/questions/10/skip': () => ({
        status: 409,
        body: { code: 'RESUME_DELETED', detail: '이력서를 지워서 이 연습은 기록만 볼 수 있어요.' },
      }),
    })
    renderPage()

    await userEvent.click(await screen.findByRole('button', { name: '질문 넘기기' }))

    expect(await screen.findByText(/녹음 듣기와 연습 삭제는 할 수 있어요/)).toBeTruthy()
    expect(screen.queryByRole('button', { name: '질문 넘기기' })).toBeNull()
  })
})

describe('같은 질문에 다시 답하기', () => {
  const feedback = {
    id: 1, answerRevisionId: 1000, observation: '예약 기능을 설명했어요.',
    suggestion: '맡은 API를 구체적으로 설명해 보세요.', suggestionFocus: 'EVIDENCE' as const, previousReview: null,
  }
  const first = attempt({ feedback, feedbackRequest: null })

  it('직전 개선점을 입력 중에도 남기고, 새 피드백의 비교 결과와 연결한다', async () => {
    const second = attempt({
      id: 101, attemptNo: 2, feedbackRequest: null,
      currentRevision: { id: 1001, revisionNo: 1, content: '예약 취소 API를 구현했어요.' },
      feedback: { ...feedback, id: 2, answerRevisionId: 1001, suggestion: null, previousReview: '맡은 API가 드러나요.' },
    })
    fakeServer({
      'GET /api/practices/1': [ok(practiceWith([first])), ok(practiceWith([first, second]))],
      'POST /api/questions/10/answers': ok(second),
    })
    renderPage()
    const again = await screen.findByRole('button', { name: '다시 답하기' })
    expect(again.classList.contains('primary')).toBe(true)
    await userEvent.click(again)
    expect(screen.getByText(feedback.suggestion)).toBeTruthy()
    await userEvent.click(screen.getByText('직전 답변 보기'))
    expect(screen.getByText('예약 기능을 맡았습니다.')).toBeTruthy()
    await userEvent.type(screen.getByLabelText('내 답변'), second.currentRevision!.content)
    await userEvent.click(screen.getByRole('button', { name: '다시 답하기' }))
    expect(await screen.findByText('맡은 API가 드러나요.')).toBeTruthy()
    expect(screen.getByText(feedback.suggestion)).toBeTruthy()
    expect(screen.getByRole('button', { name: '이어서 질문 받기' }).classList.contains('primary')).toBe(true)
  })

  it('교정 중 네트워크가 끊겨도 수정한 문장을 유지한다', async () => {
    fakeServer({
      'GET /api/practices/1': ok(practiceWith([first])),
      'POST /api/answers/100/revisions': () => Promise.reject(new TypeError('offline')),
    })
    renderPage()
    await userEvent.click(await screen.findByRole('button', { name: '답변 고치기' }))
    const editor = screen.getByRole('textbox') as HTMLTextAreaElement
    await userEvent.clear(editor)
    await userEvent.type(editor, '수정한 문장')
    await userEvent.click(screen.getByRole('button', { name: '고친 답변으로 피드백 받기' }))
    await screen.findByRole('alert')
    expect(screen.getByRole('textbox')).toBe(editor)
    expect(editor.value).toBe('수정한 문장')
  })
})

describe('답변에 따른 면접 진행', () => {
  function reviewed(nextStep: Feedback['nextStep']): AnswerAttempt {
    return attempt({
      feedbackRequest: null,
      feedback: {
        id: 1, answerRevisionId: 1000, observation: '예약 구현 방법을 설명했어요.',
        suggestion: null, suggestionFocus: null, previousReview: null, nextStep,
      },
    })
  }

  it('두 답변의 조건을 확인할 때는 교정한 최신 답변으로만 꼬리질문을 요청한다', async () => {
    const latest = reviewed('CLARIFY_CHANGE')
    latest.currentRevision = { id: 1001, revisionNo: 2, content: '두 번째 요청은 거절했어요.' }
    latest.feedback = {
      ...latest.feedback!, answerRevisionId: 1001,
      suggestion: '어느 요청을 거절했는지 설명해 보세요.', suggestionFocus: 'EVIDENCE',
    }
    const older = attempt({
      attemptNo: 2, currentRevision: { id: 900, revisionNo: 2, content: '예약 실패 시 재시도했어요.' },
    })
    const practice: Practice = {
      ...practiceWith([]), hasNextTopic: true,
      questions: [
        { ...question, id: 8, current: false, attempts: [attempt({ currentRevision: { id: 800, revisionNo: 1, content: '다른 주제 답변' } })] },
        { ...question, id: 9, current: false, orderNo: 2, attempts: [attempt(), older] },
        { ...question, orderNo: 3, sourceKind: 'FOLLOW_UP', attempts: [latest] },
      ],
    }
    const pending = { id: 501, status: 'PENDING' }
    const server = fakeServer({
      'GET /api/practices/1': [ok(practice), ok({ ...practice, followUpRequest: pending })],
      'POST /api/practices/1/follow-up-requests': ok(pending),
      'GET /api/ai-requests/501': ok(pending),
    })
    renderPage()

    expect(await screen.findByText(/조건이 달랐는지 이어서 확인/)).toBeTruthy()
    const earlier = screen.getByText('앞선 답변 보기')
    expect(earlier.closest('details')?.open).toBe(false)
    await userEvent.click(earlier)
    expect(screen.getByText('예약 실패 시 재시도했어요.')).toBeTruthy()
    expect(screen.queryByText('예약 기능을 맡았습니다.')).toBeNull()
    expect(screen.queryByText('다른 주제 답변')).toBeNull()
    const follow = screen.getByRole('button', { name: '이어서 질문 받기' })
    expect(follow.classList.contains('primary')).toBe(true)
    expect(screen.getByRole('button', { name: '다시 답하기' }).classList.contains('primary')).toBe(false)
    expect(screen.getByRole('button', { name: '다음 주제로' })).toBeTruthy()
    await userEvent.click(follow)
    await screen.findByText(/답변을 바탕으로 다음 질문을 만들고 있어요/)
    expect(server.calls.filter((call) => call.key.startsWith('POST'))).toEqual([
      { key: 'POST /api/practices/1/follow-up-requests', body: { answerRevisionId: 1001 } },
    ])
    expect(screen.queryByRole('button', { name: '다음 주제로' })).toBeNull()
    expect(screen.queryByText(/조건이 달랐는지 이어서 확인/)).toBeNull()
  })

  it('앞선 답변의 마지막 시도에 본문이 없으면 이전 시도를 대신 보여 주지 않는다', async () => {
    const practice: Practice = {
      ...practiceWith([]), hasNextTopic: true,
      questions: [
        { ...question, id: 9, current: false, attempts: [attempt(), voiceAttempt({ attemptNo: 2 })] },
        { ...question, orderNo: 2, sourceKind: 'FOLLOW_UP', attempts: [reviewed('CLARIFY_CHANGE')] },
      ],
    }
    fakeServer({ 'GET /api/practices/1': ok(practice) })
    renderPage()
    await screen.findByText(/조건이 달랐는지 이어서 확인/)
    expect(screen.queryByText('앞선 답변 보기')).toBeNull()
  })

  it('CS에서 다른 개념으로 넘어가기로 선택해야 같은 분야의 새 기본 질문을 연다', async () => {
    const practice: Practice = {
      ...practiceWith([reviewed('NEXT_TOPIC')]), startMode: 'CS', csTopic: 'DATABASE', hasNextTopic: true,
    }
    const next = { ...question, id: 11, orderNo: 2, sourceKind: 'CS_PRESET', content: '격리 수준이란 무엇인가요?' }
    const previous = { ...practice.questions[0], current: false }
    const server = fakeServer({
      'GET /api/practices/1': [ok(practice), ok({ ...practice, questions: [previous, next] })],
      'POST /api/questions/10/skip': ok(next),
    })
    renderPage()

    await screen.findByText(/같은 분야의 다른 개념/)
    const nextButton = screen.getByRole('button', { name: '다른 개념으로' })
    expect(nextButton.classList.contains('primary')).toBe(true)
    expect(screen.getByRole('button', { name: '꼬리질문 받기' })).toBeTruthy()
    expect(screen.getByRole('button', { name: '다시 답하기' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: '질문 넘기기' })).toBeNull()
    expect(server.calls.every((call) => call.key.startsWith('GET'))).toBe(true)
    await userEvent.click(nextButton)

    await screen.findByRole('heading', { name: next.content })
    expect(screen.getByLabelText('현재 질문').textContent).toContain('CS · 데이터베이스')
    expect(screen.getByRole('button', { name: '질문 넘기기' })).toBeTruthy()
    expect(screen.queryByText(/같은 분야의 다른 개념/)).toBeNull()
    expect(server.calls.filter((call) => call.key.startsWith('POST')).map((call) => call.key))
      .toEqual(['POST /api/questions/10/skip'])
  })

  it('새 기본 질문이 없으면 다음 주제를 권하지 않고 꼬리질문과 재답변, 마치기를 남긴다', async () => {
    const practice = { ...practiceWith([reviewed('NEXT_TOPIC')]), hasNextTopic: false }
    fakeServer({ 'GET /api/practices/1': ok(practice) })
    renderPage()
    await screen.findByText(/기본 질문을 모두 봤어요. 꼬리질문을 받거나/)
    expect(screen.queryByRole('button', { name: '다음 주제로' })).toBeNull()
    expect(screen.queryByRole('button', { name: '질문 넘기기' })).toBeNull()
    expect(screen.getByRole('button', { name: '이어서 질문 받기' }).classList.contains('primary')).toBe(true)
    expect(screen.getByRole('button', { name: '연습 마치기' })).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: '다시 답하기' }))
    expect(screen.getByRole('textbox')).toBeTruthy()
    expect(screen.queryByRole('button', { name: '질문 넘기기' })).toBeNull()
  })

  it('마지막 기본 질문에 답하기 전에도 넘기기를 제안하지 않는다', async () => {
    fakeServer({ 'GET /api/practices/1': ok({ ...practiceWith([]), hasNextTopic: false }) })
    renderPage()
    await screen.findByText(/기본 질문을 모두 봤어요. 이 질문에 답하거나/)
    expect(screen.queryByRole('button', { name: '질문 넘기기' })).toBeNull()
    expect(screen.getByRole('button', { name: '답변 제출' })).toBeTruthy()
  })

  it('교정 전 피드백에서 추천한 다음 행동은 최신 답변에 표시하지 않는다', async () => {
    const latest = reviewed('NEXT_TOPIC')
    latest.currentRevision = { id: 1001, revisionNo: 2, content: '고친 답변' }
    latest.feedbackRequest = { id: 500, status: 'PENDING' }
    fakeServer({
      'GET /api/practices/1': ok(practiceWith([latest])),
      'GET /api/ai-requests/500': ok(latest.feedbackRequest),
    })
    renderPage()

    await screen.findByText('피드백을 만들고 있어요.')
    expect(screen.queryByText(latest.feedback!.observation)).toBeNull()
    expect(screen.queryByText(/이 주제는 충분히 설명/)).toBeNull()
    expect(screen.queryByRole('button', { name: '꼬리질문 받기' })).toBeNull()
  })

  it('마친 기록에는 다음 행동을 권하는 문구와 버튼이 없다', async () => {
    const practice = { ...practiceWith([reviewed('CLARIFY_CHANGE')]), canProceed: false, status: 'COMPLETED' }
    fakeServer({ 'GET /api/practices/1': ok(practice) })
    renderPage()
    await userEvent.click(await screen.findByText('피드백 보기'))
    expect(screen.getByText('예약 구현 방법을 설명했어요.')).toBeTruthy()
    expect(screen.queryByText(/조건이 달랐는지/)).toBeNull()
    expect(screen.queryByRole('button', { name: '이어서 질문 받기' })).toBeNull()
  })
})

describe('마친 연습', () => {
  function completed(attempts: AnswerAttempt[]): Practice {
    return { ...practiceWith(attempts), status: 'COMPLETED', canProceed: false, readOnlyReason: 'COMPLETED' }
  }

  it('모두 넘겼을 때 평가를 만들지 않는다', async () => {
    const practice = completed([])
    practice.questions[0].skipped = true
    fakeServer({ 'GET /api/practices/1': ok(practice) })
    renderPage()
    expect(await screen.findByText(/제출한 답변이 없어요/)).toBeTruthy()
    expect(screen.getByText('넘긴 질문')).toBeTruthy()
    expect(screen.queryByText('피드백')).toBeNull()
  })

  it('처음과 마지막 시도를 비교하고 중간 시도와 녹음을 보존한다', async () => {
    const attempts = [1, 2, 3].map((n) => attempt({
      id: n, attemptNo: n, feedbackRequest: null,
      currentRevision: { id: n, revisionNo: n, content: '답변 본문 ' + n },
      feedback: {
        id: n, answerRevisionId: n, previousReview: n === 3 ? '내 역할을 짚었어요.' : null,
        suggestion: '제안 ' + n, observation: '관찰 ' + n, suggestionFocus: 'EVIDENCE',
      },
    }))
    attempts[1].recording = { id: 200, durationMs: 6000 }
    attempts[1].inputMode = 'VOICE'
    fakeServer({ 'GET /api/practices/1': ok(completed(attempts)) })
    renderPage()
    const summary = await screen.findByLabelText('이번 연습 요약')
    expect(summary.textContent).toContain('다시 답한 질문 1개')
    expect(summary.textContent).toContain('내 역할을 짚었어요.')
    expect(screen.getByLabelText('첫 답변').textContent).toContain('답변 본문 1')
    expect(screen.getByLabelText('마지막 답변').textContent).toContain('답변 본문 3')
    await userEvent.click(screen.getByText('중간 답변 1개 보기'))
    expect(screen.getByLabelText('내 녹음').getAttribute('src')).toBe('/api/answers/2/recording')
    expect(screen.queryByRole('button', { name: '다시 답하기' })).toBeNull()
  })

  it('먼저 마쳐도 접수된 피드백을 새 요청 없이 반영한다', async () => {
    const done = attempt({
      feedbackRequest: { id: 500, status: 'SUCCEEDED' },
      feedback: {
        id: 1, answerRevisionId: 1000, observation: '직접 답했어요.',
        suggestion: '선택 이유를 덧붙여 보세요.', suggestionFocus: 'EVIDENCE', previousReview: null,
      },
    })
    const server = fakeServer({ 'GET /api/practices/1': [ok(completed([attempt()])), ok(completed([done]))] })
    renderPage()
    expect(await screen.findByText('피드백을 만들고 있어요.')).toBeTruthy()
    await waitFor(() => expect(screen.getByLabelText('이번 연습 요약').textContent).toContain('선택 이유'), { timeout: 4000 })
    expect(server.calls.every((call) => call.key.startsWith('GET'))).toBe(true)
    expect(screen.queryByRole('button', { name: '다시 답하기' })).toBeNull()
  })
})

describe('CS 기본 면접', () => {
  const cs: Practice = {
    ...practiceWith([]),
    startMode: 'CS',
    csTopic: 'DATABASE',
    questions: [{ ...question, sourceKind: 'CS_PRESET', content: '인덱스란 무엇인가요?' }],
  }

  it('이어진 질문에도 선택한 CS 주제를 표시한다', async () => {
    const followUp = {
      ...cs.questions[0],
      id: 11,
      orderNo: 2,
      sourceKind: 'FOLLOW_UP',
      content: '인덱스가 쓰기에 미치는 영향은 무엇인가요?',
    }
    fakeServer({
      'GET /api/practices/1': ok({ ...cs, questions: [followUp] }),
    })
    renderPage()
    const card = await screen.findByLabelText('현재 질문')
    expect(card.textContent).toContain('CS · 데이터베이스')
    expect(card.textContent).toContain('이어진 질문')
    expect(card.textContent).not.toContain('이력서에서 가져온 문장')
  })

  it('CS 질문에 글로 답할 수 있고 마친 기록에도 같은 주제가 남는다', async () => {
    const completed: Practice = { ...cs, status: 'COMPLETED', readOnlyReason: 'COMPLETED', canProceed: false }
    fakeServer({
      'GET /api/practices/1': [ok(cs), ok(completed)],
      'POST /api/practices/1/complete': ok(completed),
    })
    renderPage()
    expect((await screen.findByLabelText('현재 질문')).textContent).toContain('CS · 데이터베이스')
    expect(screen.getByRole('textbox', { name: '내 답변' })).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: '연습 마치기' }))
    expect(await screen.findByRole('heading', { name: '연습 기록' })).toBeTruthy()
    expect(screen.getByText(/CS · 데이터베이스/)).toBeTruthy()
    expect(screen.queryByRole('textbox')).toBeNull()
  })
})
