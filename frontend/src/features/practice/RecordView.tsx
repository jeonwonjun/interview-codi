import { useEffect } from 'react'
import { Link } from 'react-router'
import { ChevronRight, MessageSquare, Repeat2 } from 'lucide-react'
import { Badge } from '../../shared/ui/Badge'
import { Card } from '../../shared/ui/Card'
import { Pending } from '../../shared/ui/Pending'
import { FeedbackView } from './FeedbackView'
import { formatDateTime, practiceModeLabel } from './labels'
import { currentFeedback, hasRevision, isActive, type AiRequest, type AnswerAttempt, type Practice, type Question } from './practiceApi'
import { SourceQuote } from './SourceQuote'
import { RecordingPlayer } from './voice/RecordingPlayer'
import styles from './Practice.module.css'
import record from './RecordView.module.css'

type Props = { practice: Practice; reload: () => Promise<void>; embedded: boolean }

export function RecordView({ practice, reload, embedded }: Props) {
  const answered = practice.questions.filter((question) => question.attempts.length > 0)
  const repeated = answered.filter((question) => question.attempts.length > 1)
  const pending = answered.some((question) => question.attempts.some((attempt) =>
    isActive(attempt.transcriptionRequest) || isActive(attempt.feedbackRequest),
  ))
  const resumeDeleted = practice.resume?.deleted === true || practice.readOnlyReason === 'RESUME_DELETED'
  // 종료 전에 접수된 요청만 확인한다. 여러 질문이 대기 중이어도 상세 조회 한 번으로 갱신한다.
  useEffect(() => {
    if (!pending || resumeDeleted) return
    const timer = setTimeout(() => void reload(), 2500)
    return () => clearTimeout(timer)
  }, [pending, practice, reload, resumeDeleted])

  return (
    <div className={embedded ? record.embedded : styles.page}>
      <header>
        {!embedded && <h1 className={styles.title}>연습 기록</h1>}
        <p className={styles.caption}>
          {formatDateTime(practice.createdAt)} 시작
          {practice.completedAt && ` · ${formatDateTime(practice.completedAt)} 마침`}
          {practice.startMode === 'CS' && ` · ${practiceModeLabel(practice)}`}
          {practice.resume && ` · ${practice.resume.title} · ${practice.resume.experienceName}`}
        </p>
      </header>
      {practice.readOnlyReason === 'RESUME_DELETED' && (
        <Card tone="soft" role="status">
          <p>이력서를 지워서 이 연습은 기록만 볼 수 있어요. 녹음 듣기와 연습 삭제는 할 수 있어요.</p>
        </Card>
      )}
      <Recap answered={answered} repeated={repeated} />
      {practice.questions.map((question) => (
        <QuestionRecord key={question.id} question={question} resumeDeleted={resumeDeleted} />
      ))}
      {!embedded && (
        <div className={record.links}>
          <Link to="/practices">기록 목록</Link>
          <Link to="/">새 연습 시작하기</Link>
        </div>
      )}
    </div>
  )
}

function Recap({ answered, repeated }: { answered: Question[]; repeated: Question[] }) {
  const latest = answered.map((question) => ({
    order: question.orderNo,
    feedback: currentFeedback(question.attempts.at(-1)),
  }))
  const highlight = latest.findLast((item) => item.feedback?.previousReview)
    ?? latest.findLast((item) => item.feedback?.suggestion)
  const review = highlight?.feedback?.previousReview
  return (
    <section className={record.recap} aria-label="이번 연습 요약">
      {answered.length === 0 ? (
        <p>제출한 답변이 없어요. 아래에서 확인한 질문을 다시 볼 수 있어요.</p>
      ) : (
        <div className={record.totals}>
          <span><MessageSquare size={18} aria-hidden="true" />답한 질문 <strong>{answered.length}개</strong></span>
          <span><Repeat2 size={18} aria-hidden="true" />다시 답한 질문 <strong>{repeated.length}개</strong></span>
        </div>
      )}
      {highlight && (
        <div className={record.highlight}>
          <strong>질문 {highlight.order} · {review ? '다시 답한 뒤' : '다음에 바꿔 볼 한 가지'}</strong>
          <p>{review ?? highlight.feedback?.suggestion}</p>
        </div>
      )}
    </section>
  )
}

function QuestionRecord({ question, resumeDeleted }: { question: Question; resumeDeleted: boolean }) {
  const { attempts } = question
  const middle = attempts.slice(1, -1)
  const endpoints = attempts.length > 1 ? [attempts[0], attempts[attempts.length - 1]] : attempts
  return (
    <Card className={styles.questionCard}>
      <div className={styles.badgeRow}>
        <Badge>질문 {question.orderNo}</Badge>
        {question.skipped && <Badge tone="neutral">넘긴 질문</Badge>}
        {attempts.length > 1 && <Badge tone="neutral">답변 {attempts.length}번</Badge>}
      </div>
      <h2 className={styles.question}>{question.content}</h2>
      {question.sourceQuote && <SourceQuote quote={question.sourceQuote} />}
      {attempts.length > 0 && (
        <div className={record.answers}>
          {endpoints.map((attempt, index) => (
            <SavedAnswer
              key={attempt.id}
              attempt={attempt}
              resumeDeleted={resumeDeleted}
              label={index === 0 ? '첫 답변' : '마지막 답변'}
              previous={index === 0 ? undefined : attempts.at(-2)}
            />
          ))}
        </div>
      )}
      {middle.length > 0 && (
        <details>
          <summary className={styles.summary}>
            <ChevronRight className={styles.chevron} size={16} aria-hidden="true" />
            중간 답변 {middle.length}개 보기
          </summary>
          {middle.map((attempt, i) => (
            <SavedAnswer
              key={attempt.id}
              attempt={attempt}
              resumeDeleted={resumeDeleted}
              label={`${attempt.attemptNo}번째 답변`}
              previous={attempts[i]}
            />
          ))}
        </details>
      )}
    </Card>
  )
}

type SavedAnswerProps = {
  attempt: AnswerAttempt
  label: string
  previous?: AnswerAttempt
  resumeDeleted: boolean
}

function stoppedByDeletion(resumeDeleted: boolean, request: AiRequest | null) {
  return resumeDeleted && (isActive(request) || request?.status === 'DISCARDED')
}

function SavedAnswer({ attempt, label, previous, resumeDeleted }: SavedAnswerProps) {
  return (
    <section className={record.attempt} aria-label={label}>
      <strong className={record.label}>
        {label}
        {attempt.inputMode === 'VOICE' && ' · 음성'}
        {hasRevision(attempt) && attempt.currentRevision.revisionNo > 1 && ' · 고친 답변'}
      </strong>
      {attempt.recording && <RecordingPlayer answerId={attempt.id} durationMs={attempt.recording.durationMs} />}
      {hasRevision(attempt) ? (
        <>
          <p className={styles.answerText}>{attempt.currentRevision.content}</p>
          {currentFeedback(attempt) ? (
            <details className={record.feedback}>
              <summary className={styles.summary}>
                <ChevronRight className={styles.chevron} size={16} aria-hidden="true" />피드백 보기
              </summary>
              <FeedbackView attempt={attempt} previousSuggestion={currentFeedback(previous)?.suggestion} />
            </details>
          ) : stoppedByDeletion(resumeDeleted, attempt.feedbackRequest) ? (
            <p className={styles.caption}>이력서를 삭제해 피드백을 더 이상 생성하지 않아요.</p>
          ) : <FeedbackView attempt={attempt} />}
        </>
      ) : stoppedByDeletion(resumeDeleted, attempt.transcriptionRequest) ? (
        <p className={styles.caption}>이력서를 삭제해 녹음을 글로 옮기지 않아요.</p>
      ) : isActive(attempt.transcriptionRequest) ? (
        <Pending>녹음을 글로 옮기고 있어요.</Pending>
      ) : <p className={styles.caption}>글로 옮기지 못한 녹음이에요.</p>}
    </section>
  )
}
