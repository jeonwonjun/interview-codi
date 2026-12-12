import { ChevronRight, Lightbulb, MessageSquare, RotateCcw } from 'lucide-react'
import { Button } from '../../shared/ui/Button'
import { Card } from '../../shared/ui/Card'
import { Pending } from '../../shared/ui/Pending'
import { Reveal, RevealText } from '../../shared/ui/Reveal'
import { revealTextDuration } from '../../shared/ui/revealText'
import { FOCUS_LABEL } from './labels'
import { type AnswerAttempt, currentFeedback, isActive, type Question } from './practiceApi'
import styles from './Practice.module.css'

const STAGGER_MS = 80

type Props = {
  attempt: AnswerAttempt
  previousSuggestion?: string | null
  /** 지금 할 수 있는 행동만 안내한다. 기록과 꼬리질문 대기 중에는 생략한다. */
  nextHint?: string
  previousQuestions?: Question[]
  slow?: boolean
  onRetry?: () => void
  busy?: boolean
  /** 피드백이 방금 도착했을 때처럼 순서대로 나타나게 할지. 기록 화면에서는 끈다. */
  animate?: boolean
}

/**
 * 답변 시도의 현재 버전에 대한 피드백 영역. 교정 전 버전의 피드백은 서버가 넣지 않으므로 여기서도 보이지 않는다.
 * 피드백에는 빨간색·점수를 쓰지 않고, 바꿔 볼 한 가지만 노란 카드로 보여 준다(DESIGN.md).
 */
export function FeedbackView({
  attempt,
  previousSuggestion,
  nextHint,
  previousQuestions,
  slow = false,
  onRetry,
  busy = false,
  animate = false,
}: Props) {
  const { feedbackRequest } = attempt
  const feedback = currentFeedback(attempt)
  if (feedback) {
    // 긴 문장과 비교 결과는 처음부터 읽을 수 있게 한다.
    const reveal = animate && !feedback.previousReview && feedback.observation.length <= 60
    const observationAt = 100
    const tipAt = observationAt + revealTextDuration(feedback.observation) + STAGGER_MS
    return (
      <Card reveal={animate} aria-label="피드백">
        <FeedbackLabel done pop={animate} />
        <p className={styles.observation}>
          {reveal ? <RevealText text={feedback.observation} delay={observationAt} /> : feedback.observation}
        </p>
        {feedback.previousReview && (
          <div className={styles.comparison}>
            {previousSuggestion && (
              <>
                <strong className={styles.label}>직전 개선점</strong>
                <p>{previousSuggestion}</p>
              </>
            )}
            <strong className={styles.label}>다시 답한 뒤</strong>
            <p>{feedback.previousReview}</p>
          </div>
        )}
        {feedback.suggestion && (
          <Step animate={reveal} delay={tipAt}>
            <div
              className={[styles.tip, animate && styles.tipArrive].filter(Boolean).join(' ')}
              style={reveal ? { animationDelay: `${tipAt}ms` } : undefined}
            >
              <span className={styles.tipLabel}>
                <Lightbulb size={14} aria-hidden="true" />
                다음에 바꿔 볼 한 가지
                {feedback.suggestionFocus && ` · ${FOCUS_LABEL[feedback.suggestionFocus]}`}
              </span>
              <span>{feedback.suggestion}</span>
            </div>
          </Step>
        )}
        {nextHint && (
          <Step animate={reveal} delay={tipAt}>
            <p className={styles.caption}>{nextHint}</p>
          </Step>
        )}
        {previousQuestions && <EarlierAnswers questions={previousQuestions} />}
      </Card>
    )
  }
  if (isActive(feedbackRequest)) {
    return (
      <Card>
        <FeedbackLabel done={false} />
        <Pending>{slow ? '피드백이 오래 걸리고 있어요. 조금만 더 기다려 주세요.' : '피드백을 만들고 있어요.'}</Pending>
      </Card>
    )
  }
  return (
    <Card role="status">
      <FeedbackLabel done={false} />
      <p className={styles.observation}>피드백을 만들지 못했어요. 답변은 그대로 저장되어 있어요.</p>
      {onRetry && (
        <div>
          <Button variant="secondary" icon={RotateCcw} onClick={onRetry} loading={busy}>
            피드백 다시 요청
          </Button>
        </div>
      )}
    </Card>
  )
}

/** 같은 기본 질문에서 이어진 최근 문답만 보여 준다. 이전 시도나 교정 전 내용으로 대체하지 않는다. */
function EarlierAnswers({ questions }: { questions: Question[] }) {
  const start = questions.findLastIndex((question) => question.sourceKind !== 'FOLLOW_UP')
  if (start < 0) return null
  const answers = questions.slice(start).flatMap((question) => {
    const revision = question.attempts.at(-1)?.currentRevision
    return !question.skipped && revision ? [{ order: question.orderNo, content: revision.content }] : []
  }).slice(-4)
  if (!answers.length) return null
  return (
    <details className={styles.earlierAnswers}>
      <summary className={`${styles.label} ${styles.summary}`}>
        <ChevronRight className={styles.chevron} size={16} aria-hidden="true" />
        앞선 답변 보기
      </summary>
      {answers.map(({ order, content }) => (
        <p key={order}>
          <strong className={styles.label}>질문 {order}에 한 답변</strong>
          {content}
        </p>
      ))}
    </details>
  )
}

/** 피드백이 도착하면 말풍선이 채워진다. 기다리거나 실패한 동안은 빈 선으로 둔다(DESIGN.md Icons). */
function FeedbackLabel({ done, pop = false }: { done: boolean; pop?: boolean }) {
  const iconClass = [done && styles.feedbackIconDone, done && pop && styles.feedbackIconPop].filter(Boolean).join(' ')
  return (
    <span className={styles.feedbackLabel}>
      <MessageSquare
        className={iconClass || undefined}
        size={14}
        fill={done ? 'currentColor' : 'none'}
        aria-hidden="true"
      />
      피드백
    </span>
  )
}

function Step({ animate, delay, children }: { animate: boolean; delay: number; children: React.ReactNode }) {
  return animate ? <Reveal delay={delay}>{children}</Reveal> : <>{children}</>
}
