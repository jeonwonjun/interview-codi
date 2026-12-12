import { useCallback, useLayoutEffect, useRef, useState } from 'react'
import {
  ArrowRight,
  ChevronRight,
  CornerDownRight,
  Cpu,
  FileText,
  Flag,
  Keyboard,
  Lightbulb,
  MessageCirclePlus,
  Mic,
  Pencil,
  RotateCcw,
  SkipForward,
  Volume2,
  VolumeX,
} from 'lucide-react'
import { Link, useNavigate, useParams } from 'react-router'
import { ApiError } from '../../shared/api/client'
import { PageColumns } from '../../shared/ui/AppShell'
import { Badge } from '../../shared/ui/Badge'
import { Button } from '../../shared/ui/Button'
import { Card } from '../../shared/ui/Card'
import { ErrorBanner } from '../../shared/ui/ErrorBanner'
import { IconButton } from '../../shared/ui/IconButton'
import { Pending } from '../../shared/ui/Pending'
import { AnswerForm } from './AnswerForm'
import { FeedbackView } from './FeedbackView'
import { practiceModeLabel } from './labels'
import { RecordView } from './RecordView'
import { SourceQuote } from './SourceQuote'
import { PracticeAside } from './PracticeAside'
import {
  type AnswerAttempt,
  currentFeedback,
  type Feedback,
  hasRevision,
  isActive,
  type Practice,
  practiceApi,
  type Question,
  type TranscribedAttempt,
} from './practiceApi'
import styles from './Practice.module.css'
import { useAiRequestPolling } from './useAiRequestPolling'
import { usePractice } from './usePractice'
import { isRecordingSupported } from './voice/recording'
import { RecordingPlayer } from './voice/RecordingPlayer'
import { useQuestionSpeech } from './voice/useQuestionSpeech'
import type { RecordedAudio } from './voice/useRecorder'
import { VoiceAnswer } from './voice/VoiceAnswer'

type PracticeNavigation = { onPracticingChange?: (active: boolean) => void }

export function PracticePage({ onPracticingChange }: PracticeNavigation) {
  const { practiceId } = useParams()
  return <PracticeScreen key={practiceId} practiceId={Number(practiceId)} onPracticingChange={onPracticingChange} />
}

/** 연습 하나의 화면. 진행 중이면 답하는 화면, 마쳤으면 기록 화면이다. */
export function PracticeScreen({
  practiceId,
  embedded = false,
  onPracticingChange,
}: PracticeNavigation & { practiceId: number; embedded?: boolean }) {
  const { state, reload } = usePractice(practiceId)
  // 질문을 넘겨도 입력 방식은 유지하고 이전 질문의 초안과 녹음만 초기화한다.
  const [inputMode, setInputMode] = useState<InputMode>(() => (isRecordingSupported() ? 'voice' : 'text'))

  const active = state.status === 'loaded' && state.practice.canProceed
  useLayoutEffect(() => {
    if (!active) return
    onPracticingChange?.(true)
    return () => onPracticingChange?.(false)
  }, [active, onPracticingChange])

  if (state.status === 'loading') {
    return <Pending>질문과 답변을 불러오고 있어요.</Pending>
  }
  if (state.status === 'not-found') {
    return (
      <div className={styles.page}>
        <ErrorBanner>연습을 찾을 수 없어요. 삭제됐거나 다른 계정의 연습일 수 있어요.</ErrorBanner>
        <Link to="/">처음으로</Link>
      </div>
    )
  }
  if (state.status === 'error') {
    return (
      <div className={styles.page}>
        <ErrorBanner>{state.message}</ErrorBanner>
        <Button variant="secondary" onClick={() => void reload()}>다시 불러오기</Button>
      </div>
    )
  }
  const { practice } = state
  if (!practice.canProceed) {
    const record = <RecordView practice={practice} reload={reload} embedded={embedded} />
    return embedded ? record : <PageColumns>{record}</PageColumns>
  }
  return (
    <PageColumns aside={<PracticeAside practice={practice} />}>
      <InProgressView
        key={practice.questions.find((question) => question.current)?.id}
        practice={practice}
        reload={reload}
        inputMode={inputMode}
        setInputMode={setInputMode}
      />
    </PageColumns>
  )
}

type Mode = 'view' | 'reanswer' | 'edit'
type InputMode = 'voice' | 'text'

function nextHint(practice: Practice, feedback: Feedback): string | undefined {
  const clarify = feedback.nextStep === 'CLARIFY_CHANGE'
  if (practice.hasNextTopic === false) {
    return clarify
      ? '기본 질문을 모두 봤어요. 두 답변의 조건이 달랐는지 확인하거나 연습을 마칠 수 있어요.'
      : '기본 질문을 모두 봤어요. 꼬리질문을 받거나 연습을 마칠 수 있어요.'
  }
  if (clarify) return '앞선 답변과 이번 답변의 조건이 달랐는지 이어서 확인해 보세요.'
  if (feedback.nextStep === 'NEXT_TOPIC') {
    return practice.startMode === 'CS'
      ? '이 개념은 충분히 설명했어요. 같은 분야의 다른 개념으로 넘어가 보세요.'
      : '이 주제는 충분히 설명했어요. 다음 주제로 넘어가 보세요.'
  }
  if (!feedback.suggestion) return '이번 답변은 지금처럼 말해도 충분해요. 이어서 질문을 받아 보세요.'
}

/** 오류 코드별 안내. 그 밖의 오류는 서버가 준 문구를 쓴다. */
function messageOf(error: unknown): string {
  if (!(error instanceof ApiError)) {
    return '서버에 연결하지 못했어요. 답변은 그대로 있어요. 잠시 후 다시 시도해 주세요.'
  }
  switch (error.code) {
    case 'REVISION_CONFLICT':
      return '다른 곳에서 먼저 수정된 답변이에요. 최신 내용으로 다시 불러왔어요.'
    case 'NO_MORE_QUESTIONS':
      return '준비한 질문을 모두 연습했어요. 연습을 마치거나 지금 질문에 다시 답해 보세요.'
    case 'RESUME_DELETED':
      return '이력서를 지워서 이 연습은 기록만 볼 수 있어요.'
    default:
      return error.message
  }
}

const UNAVAILABLE_MESSAGE = {
  denied: '마이크 사용이 허락되지 않아 글로 답하도록 바꿨어요. 브라우저 설정에서 허락하면 다시 말로 답할 수 있어요.',
  'no-device': '마이크를 찾지 못해 글로 답하도록 바꿨어요.',
  unsupported: '이 브라우저에서는 녹음할 수 없어 글로 답하도록 바꿨어요.',
} as const

type InProgressProps = {
  practice: Practice
  reload: () => Promise<void>
  inputMode: InputMode
  setInputMode: (mode: InputMode) => void
}

function InProgressView({ practice, reload, inputMode, setInputMode }: InProgressProps) {
  const navigate = useNavigate()
  const [recording, setRecording] = useState(false)
  const [mode, setMode] = useState<Mode>('view')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  // 같은 제출을 다시 보낼 때(네트워크 오류 등) 같은 값을 써서 서버가 한 번만 저장하게 한다.
  const clientRequestId = useRef(crypto.randomUUID())

  const current = practice.questions.find((question) => question.current) ?? practice.questions.at(-1)!
  const previous = practice.questions.filter((question) => question.id !== current.id)
  const latest = current.attempts.at(-1)
  const transcribed = hasRevision(latest)
  const transcribing = latest != null && !transcribed && isActive(latest.transcriptionRequest)
  const followUpPending = isActive(practice.followUpRequest)
  const speech = useQuestionSpeech(current.content)
  // 이 화면에서 기다리던 피드백만 도착할 때 순서대로 보여 준다. 새로 열었을 때 이미 있던 피드백은 바로 보여 준다.
  const [awaitedRevisionId, setAwaitedRevisionId] = useState<number | null>(null)
  const pendingRevisionId = transcribed && isActive(latest.feedbackRequest) ? latest.currentRevision.id : null
  if (pendingRevisionId != null && pendingRevisionId !== awaitedRevisionId) {
    setAwaitedRevisionId(pendingRevisionId)
  }

  const onRequestFinished = useCallback(() => void reload(), [reload])
  const feedback = useAiRequestPolling(
    transcribed && isActive(latest.feedbackRequest) ? latest.feedbackRequest.id : null,
    onRequestFinished,
  )
  const transcription = useAiRequestPolling(transcribing ? latest.transcriptionRequest!.id : null, onRequestFinished)
  const onFollowUpFinished = useCallback(
    (detail: { status: string }) => {
      if (detail.status !== 'SUCCEEDED') {
        setError('꼬리질문을 만들지 못했어요. 잠시 후 다시 요청해 주세요.')
      }
      void reload()
    },
    [reload],
  )
  const followUp = useAiRequestPolling(followUpPending ? practice.followUpRequest!.id : null, onFollowUpFinished)

  const onMicUnavailable = useCallback((reason: keyof typeof UNAVAILABLE_MESSAGE) => {
    setInputMode('text')
    setError(UNAVAILABLE_MESSAGE[reason])
  }, [setInputMode])

  /** 요청 하나를 실행하고 상세를 다시 읽는다. 409·404 등은 안내 문구로 바꾼다. */
  const run = async (action: () => Promise<unknown>): Promise<boolean> => {
    setBusy(true)
    setError(null)
    try {
      await action()
      await reload()
      return true
    } catch (caught) {
      setError(messageOf(caught))
      // 연결이 끊겼을 때 상세까지 다시 읽으면 작성 중인 답변과 녹음이 사라진다.
      if (caught instanceof ApiError && (caught.status === 409 || caught.status === 404)) {
        setMode('view')
        await reload()
      }
      return false
    } finally {
      setBusy(false)
    }
  }

  const afterSubmit = (succeeded: boolean) => {
    if (succeeded) {
      clientRequestId.current = crypto.randomUUID()
      setMode('view')
    }
    return succeeded
  }

  const submitText = async (content: string) =>
    afterSubmit(await run(() => practiceApi.submitAnswer(current.id, clientRequestId.current, content)))

  const submitVoice = async (audio: RecordedAudio) =>
    afterSubmit(
      await run(() => practiceApi.submitVoice(current.id, clientRequestId.current, audio.blob, audio.durationMs)),
    )

  const revise = async (attempt: TranscribedAttempt, content: string) => {
    const succeeded = await run(() =>
      practiceApi.revise(attempt.id, attempt.currentRevision.revisionNo, content),
    )
    if (succeeded) setMode('view')
    return succeeded
  }

  const complete = async () => {
    if (await run(() => practiceApi.complete(practice.id))) {
      navigate(`/practices/${practice.id}`, { replace: true })
    }
  }

  const answerAgain = (next: InputMode) => {
    setInputMode(next)
    setMode('reanswer')
  }

  const showForm = !latest || mode === 'reanswer'
  const latestFeedback = currentFeedback(latest)
  const activeFeedback = mode === 'view' && !followUpPending ? latestFeedback : null
  const hasNextTopic = practice.hasNextTopic !== false
  const suggestTopic = hasNextTopic && activeFeedback?.nextStep === 'NEXT_TOPIC'
  const suggestRetry = activeFeedback?.suggestion && activeFeedback.nextStep !== 'CLARIFY_CHANGE' && !suggestTopic
  const topicLabel = practice.startMode === 'CS' ? '다른 개념으로' : '다음 주제로'
  const nextTopic = () => void run(() => practiceApi.skip(current.id))
  const submitLabel = latest ? '다시 답하기' : '답변 제출'
  const cancel = latest ? () => setMode('view') : undefined

  return (
    <div className={styles.page} data-recording={recording || undefined}>
      {previous.length > 0 && <PreviousQuestions questions={previous} />}

      <Card key={current.id} reveal className={styles.questionCard} aria-label="현재 질문">
        <div className={styles.questionHead}>
          <div className={styles.badgeRow}>
            <Badge>질문 {current.orderNo}</Badge>
            {current.sourceKind === 'FOLLOW_UP' && (
              <Badge tone="neutral" icon={CornerDownRight}>
                이어진 질문
              </Badge>
            )}
            {practice.startMode === 'CS' && (
              <Badge tone="neutral" icon={Cpu}>
                {practiceModeLabel(practice)}
              </Badge>
            )}
            {practice.resume && (
              <Badge tone="neutral" icon={FileText}>
                {practice.resume.experienceName}
              </Badge>
            )}
            {latest && (
              <Badge key={latest.attemptNo} tone="neutral" pop>
                {latest.attemptNo}번째 답변
              </Badge>
            )}
          </div>
          {speech.available && !recording && (
            <IconButton
              icon={speech.enabled ? Volume2 : VolumeX}
              label={speech.enabled ? '질문 읽어 주기 끄기' : '질문 읽어 주기 켜기'}
              aria-pressed={speech.enabled}
              onClick={speech.toggle}
            />
          )}
        </div>
        <h1 className={styles.question}>{current.content}</h1>
        {current.sourceQuote && <SourceQuote quote={current.sourceQuote} />}
      </Card>

      {mode === 'reanswer' && transcribed && (
        <div className={styles.reminder}>
          {latestFeedback?.suggestion && (
            <div className={styles.tip}>
              <span className={styles.tipLabel}><Lightbulb size={16} aria-hidden="true" />이번에 바꿔 볼 한 가지</span>
              {latestFeedback.suggestion}
            </div>
          )}
          <details>
            <summary className={`${styles.label} ${styles.summary}`}>
              <ChevronRight className={styles.chevron} size={16} aria-hidden="true" />
              직전 답변 보기
            </summary>
            <p className={styles.answerText}>{latest.currentRevision.content}</p>
          </details>
        </div>
      )}
      {error && <ErrorBanner>{error}</ErrorBanner>}

      {showForm ? (
        inputMode === 'voice' ? (
          <VoiceAnswer
            submitLabel="이 녹음 제출"
            busy={busy}
            onSubmit={submitVoice}
            onUseText={() => setInputMode('text')}
            onUnavailable={onMicUnavailable}
            onRecordingStart={speech.stop}
            onRecordingChange={setRecording}
            onCancel={cancel}
          />
        ) : (
          <AnswerForm
            submitLabel={submitLabel}
            busy={busy}
            onSubmit={submitText}
            onCancel={cancel}
            secondaryAction={
              isRecordingSupported() && (
                <Button variant="ghost" icon={Mic} onClick={() => setInputMode('voice')} disabled={busy}>
                  말로 답하기
                </Button>
              )
            }
          />
        )
      ) : mode === 'edit' && transcribed ? (
        <AnswerForm
          initialValue={latest.currentRevision.content}
          submitLabel="고친 답변으로 피드백 받기"
          busy={busy}
          onSubmit={(content) => revise(latest, content)}
          onCancel={() => setMode('view')}
        />
      ) : transcribed ? (
        <>
          <Card aria-label="내 답변">
            <span className={styles.label}>{latest.inputMode === 'VOICE' ? '내 답변 · 녹음을 글로 옮긴 문구' : '내 답변'}</span>
            {latest.recording && <RecordingPlayer answerId={latest.id} durationMs={latest.recording.durationMs} />}
            <p className={styles.answerText}>{latest.currentRevision.content}</p>
            <div className={styles.secondaryActions}>
              <Button
                variant="ghost"
                size="sm"
                icon={Pencil}
                onClick={() => setMode('edit')}
                disabled={busy || followUpPending}
              >
                {latest.inputMode === 'VOICE' ? '글로 옮긴 문구 고치기' : '답변 고치기'}
              </Button>
            </div>
          </Card>
          <FeedbackView
            attempt={latest}
            nextHint={activeFeedback ? nextHint(practice, activeFeedback) : undefined}
            previousQuestions={
              activeFeedback?.nextStep === 'CLARIFY_CHANGE' && current.sourceKind === 'FOLLOW_UP' ? previous : undefined
            }
            previousSuggestion={currentFeedback(current.attempts.at(-2))?.suggestion}
            slow={feedback.slow}
            busy={busy}
            animate={awaitedRevisionId === latest.currentRevision.id}
            onRetry={() => void run(() => practiceApi.retryFeedback(latest.currentRevision.id))}
          />
        </>
      ) : (
        latest && (
          <TranscriptionStatus
            attempt={latest}
            active={transcribing}
            slow={transcription.slow}
            busy={busy}
            onRetry={() => void run(() => practiceApi.retryTranscription(latest.recording!.id))}
            onAnswerAgain={answerAgain}
          />
        )
      )}

      {followUpPending && (
        <Card>
          <Pending>{followUp.slow ? '다음 질문이 오래 걸리고 있어요.' : '답변을 바탕으로 다음 질문을 만들고 있어요.'}</Pending>
        </Card>
      )}

      {activeFeedback && transcribed && (
        <div className={styles.actions}>
          {suggestTopic ? (
            <Button icon={ArrowRight} onClick={nextTopic} disabled={busy}>
              {topicLabel}
            </Button>
          ) : (
            <Button
              variant={suggestRetry ? 'primary' : 'secondary'}
              icon={RotateCcw}
              onClick={() => setMode('reanswer')}
              disabled={busy}
            >
              다시 답하기
            </Button>
          )}
          <Button
            variant={suggestRetry || suggestTopic ? 'secondary' : 'primary'}
            icon={MessageCirclePlus}
            onClick={() => void run(() => practiceApi.requestFollowUp(practice.id, latest.currentRevision.id))}
            disabled={busy}
          >
            {suggestTopic ? '꼬리질문 받기' : '이어서 질문 받기'}
          </Button>
        </div>
      )}

      {!hasNextTopic && !latest && !recording && (
        <p className={styles.caption}>기본 질문을 모두 봤어요. 이 질문에 답하거나 연습을 마칠 수 있어요.</p>
      )}
      <div className={styles.secondaryActions}>
        {suggestTopic ? (
          <Button variant="ghost" size="sm" icon={RotateCcw} onClick={() => setMode('reanswer')} disabled={busy}>
            다시 답하기
          </Button>
        ) : !followUpPending && hasNextTopic && (
          <Button
            variant="ghost"
            size="sm"
            icon={latest ? ArrowRight : SkipForward}
            onClick={nextTopic}
            disabled={busy}
          >
            {latest ? topicLabel : '질문 넘기기'}
          </Button>
        )}
        <Button variant="ghost" size="sm" icon={Flag} onClick={() => void complete()} disabled={busy}>
          연습 마치기
        </Button>
      </div>
    </div>
  )
}

/**
 * 글로 옮기는 중이거나 옮기지 못한 음성 시도. 옮기지 못했어도 녹음은 남아 있어 다시 녹음하라고 요구하지 않는다(기획 7절).
 */
function TranscriptionStatus({
  attempt,
  active,
  slow,
  busy,
  onRetry,
  onAnswerAgain,
}: {
  attempt: AnswerAttempt
  active: boolean
  slow: boolean
  busy: boolean
  onRetry: () => void
  onAnswerAgain: (inputMode: InputMode) => void
}) {
  return (
    <Card aria-label="내 답변">
      <span className={styles.label}>내 답변</span>
      {attempt.recording && <RecordingPlayer answerId={attempt.id} durationMs={attempt.recording.durationMs} />}
      {active ? (
        <Pending>{slow ? '글로 옮기는 데 오래 걸리고 있어요.' : '녹음을 글로 옮기고 있어요.'}</Pending>
      ) : (
        <>
          <p className={styles.observation}>녹음을 글로 옮기지 못했어요. 녹음은 그대로 남아 있어요.</p>
          <div className={styles.actions}>
            {attempt.recording && (
              <Button icon={RotateCcw} onClick={onRetry} loading={busy}>
                다시 글로 옮기기
              </Button>
            )}
            <Button variant="secondary" icon={Mic} onClick={() => onAnswerAgain('voice')} disabled={busy}>
              다시 녹음하기
            </Button>
            <Button variant="ghost" icon={Keyboard} onClick={() => onAnswerAgain('text')} disabled={busy}>
              글로 답하기
            </Button>
          </div>
        </>
      )}
    </Card>
  )
}

function PreviousQuestions({ questions }: { questions: Question[] }) {
  return (
    <details className={styles.previousCard}>
      <summary className={`${styles.label} ${styles.summary}`}>
        <ChevronRight className={styles.chevron} size={16} aria-hidden="true" />
        지난 질문 {questions.length}개
      </summary>
      <ol className={styles.previous}>
        {questions.map((question) => (
          <li key={question.id} className={styles.previousItem}>
            {question.content}
            {question.skipped && <span className={styles.caption}> · 넘김</span>}
          </li>
        ))}
      </ol>
    </details>
  )
}
