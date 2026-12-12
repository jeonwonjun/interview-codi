import { api } from '../../shared/api/client'

export type AiRequestStatus = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'DISCARDED'

export type AiRequest = {
  id: number
  status: AiRequestStatus
}

export type AiRequestDetail = AiRequest & {
  kind: 'FEEDBACK' | 'FOLLOW_UP_QUESTION' | 'TRANSCRIBE'
  discardReason: string | null
  /** TRANSCRIBE는 null(버전은 인식이 끝나야 생긴다). */
  answerRevisionId: number | null
  /** TRANSCRIBE의 입력 녹음. 다른 종류는 null. */
  recordingId: number | null
  feedbackId: number | null
  questionId: number | null
}

export type Feedback = {
  id: number
  answerRevisionId: number
  observation: string
  suggestion: string | null
  suggestionFocus: 'ACCURACY' | 'ANSWER' | 'EVIDENCE' | 'ORDER' | null
  previousReview: string | null
  /** 해당 답변 버전에서 권하는 진행 방식. 이전 응답에는 없을 수 있다. */
  nextStep?: 'PROBE' | 'CLARIFY_CHANGE' | 'NEXT_TOPIC'
}

export type AnswerRevision = { id: number; revisionNo: number; content: string }

export type AnswerAttempt = {
  id: number
  questionId: number
  attemptNo: number
  inputMode: 'TEXT' | 'VOICE'
  /** 인식이 끝나지 않은(또는 실패한) 음성 시도는 null. */
  currentRevision: AnswerRevision | null
  feedback: Feedback | null
  feedbackRequest: AiRequest | null
  /** 음성 시도의 녹음. 파일은 recordingUrl(시도 ID)로 받는다. */
  recording: { id: number; durationMs: number } | null
  /** 녹음의 가장 최근 인식 요청. 텍스트 시도는 null. */
  transcriptionRequest: AiRequest | null
}

/** 글로 옮겨진 시도(텍스트 시도는 항상). 버전이 있어야 고치기·피드백·꼬리질문을 할 수 있다. */
export type TranscribedAttempt = AnswerAttempt & { currentRevision: AnswerRevision }

export function hasRevision(attempt: AnswerAttempt | undefined): attempt is TranscribedAttempt {
  return attempt?.currentRevision != null
}

export function currentFeedback(attempt: AnswerAttempt | undefined): Feedback | null {
  if (!attempt?.feedback || attempt.feedback.answerRevisionId !== attempt.currentRevision?.id) return null
  return attempt.feedback
}

export type Question = {
  id: number
  orderNo: number
  content: string
  sourceKind: 'EXPERIENCE_PRESET' | 'CS_PRESET' | 'FOLLOW_UP' | 'RESUME'
  /** 이력서 질문의 근거 문장(이력서 원문 그대로). 이력서를 지워도 남는다. 다른 질문은 null. */
  sourceQuote: string | null
  skipped: boolean
  current: boolean
  attempts: AnswerAttempt[]
}

export const CS_TOPICS = [
  'DATABASE',
  'NETWORK',
  'DATA_STRUCTURE',
  'ALGORITHM',
  'OS',
  'COMPUTER_ARCHITECTURE',
  'SOFTWARE_ENGINEERING',
] as const
export type CsTopic = (typeof CS_TOPICS)[number]

export type Practice = {
  id: number
  startMode: 'EXPERIENCE' | 'RESUME' | 'CS'
  csTopic: CsTopic | null
  status: 'IN_PROGRESS' | 'COMPLETED'
  createdAt: string
  completedAt: string | null
  canProceed: boolean
  readOnlyReason: 'COMPLETED' | 'RESUME_DELETED' | null
  /** 이력서 연습이 고른 이력서와 경험. 자료 없는 연습은 null. */
  resume: PracticeResume | null
  questions: Question[]
  followUpRequest: AiRequest | null
  /** 기본 질문이 모두 나왔어도 답변에 대한 꼬리질문은 받을 수 있다. */
  hasNextTopic?: boolean
}

export type PracticeResume = {
  id: number
  title: string
  experienceName: string
  deleted: boolean
}

export type PracticeSummary = {
  id: number
  firstQuestion?: string | null
  readOnlyReason?: Practice['readOnlyReason']
  startMode: Practice['startMode']
  csTopic: CsTopic | null
  status: 'IN_PROGRESS' | 'COMPLETED'
  createdAt: string
  completedAt: string | null
  questionCount: number
  /** 답변 시도 수(다시 답하기 포함). 0이면 시작만 한 연습이라 달력에 표시하지 않는다. */
  answerCount: number
  /** 마지막 답변 시각. 달력은 이 날짜로 묶는다(며칠에 걸쳐 이어 한 연습 때문에). 답이 없으면 null. */
  lastAnsweredAt: string | null
  canProceed: boolean
}

export const ACTIVE_STATUSES: AiRequestStatus[] = ['PENDING', 'RUNNING']

export function isActive(request: AiRequest | null | undefined): request is AiRequest & { status: 'PENDING' | 'RUNNING' } {
  return request != null && ACTIVE_STATUSES.includes(request.status)
}

/** 녹음 재생 주소. 서버가 매번 소유자·삭제 상태를 확인한 뒤 흘려보낸다. */
export function recordingUrl(answerId: number): string {
  return `/api/answers/${answerId}/recording`
}

function extensionOf(mimeType: string): string {
  if (mimeType.includes('mp4')) {
    return 'm4a'
  }
  if (mimeType.includes('ogg')) {
    return 'ogg'
  }
  return 'webm'
}

export const practiceApi = {
  create: () => api.post<Practice>('/api/practices', { startMode: 'EXPERIENCE' }),
  createCs: (csTopic: CsTopic) => api.post<Practice>('/api/practices', { startMode: 'CS', csTopic }),
  createFromResume: (resumeId: number, experienceId: number) =>
    api.post<Practice>('/api/practices', { startMode: 'RESUME', resumeId, experienceId }),
  list: () => api.get<{ items: PracticeSummary[] }>('/api/practices').then((response) => response.items),
  get: (practiceId: number) => api.get<Practice>(`/api/practices/${practiceId}`),
  complete: (practiceId: number) => api.post<Practice>(`/api/practices/${practiceId}/complete`),
  remove: (practiceId: number) => api.delete<void>(`/api/practices/${practiceId}`),
  submitAnswer: (questionId: number, clientRequestId: string, content: string) =>
    api.post<AnswerAttempt>(`/api/questions/${questionId}/answers`, { clientRequestId, content }),
  submitVoice: (questionId: number, clientRequestId: string, audio: Blob, durationMs: number) => {
    const form = new FormData()
    form.append('audio', audio, `answer.${extensionOf(audio.type)}`)
    form.append('clientRequestId', clientRequestId)
    form.append('durationMs', String(Math.round(durationMs)))
    return api.post<AnswerAttempt>(`/api/questions/${questionId}/voice-answers`, form)
  },
  retryTranscription: (recordingId: number) => api.post<AiRequest>(`/api/recordings/${recordingId}/transcriptions`),
  revise: (answerId: number, baseRevisionNo: number, content: string) =>
    api.post<AnswerAttempt>(`/api/answers/${answerId}/revisions`, { baseRevisionNo, content }),
  retryFeedback: (revisionId: number) => api.post<AiRequest>(`/api/answer-revisions/${revisionId}/feedback-requests`),
  requestFollowUp: (practiceId: number, answerRevisionId: number) =>
    api.post<AiRequest>(`/api/practices/${practiceId}/follow-up-requests`, { answerRevisionId }),
  skip: (questionId: number) => api.post<Question>(`/api/questions/${questionId}/skip`),
  getAiRequest: (requestId: number) => api.get<AiRequestDetail>(`/api/ai-requests/${requestId}`),
}
